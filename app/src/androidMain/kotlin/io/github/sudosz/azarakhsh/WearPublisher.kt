package io.github.sudosz.azarakhsh

import android.content.Context
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.Wearable

/**
 * Publishes the localized, privacy-reduced watch summary (generic numbered homes only when multiple
 * homes exist) and, only after explicit phone opt-in, a bounded list of future reminder times and
 * generic kinds on the same Data Layer item. No saved home names, account tokens, bill IDs,
 * provider IDs or other saved household fields are added. The watch keeps the summary in memory
 * only and persists a reminder plan only after its own explicit opt-in.
 *
 * A successful Data Layer Task only means Play Services accepted the write; it is not proof that a
 * paired watch received or scheduled the plan. Mirror suppression therefore falls back to normal
 * phone mirroring whenever the current publish has not completed successfully.
 */
internal object WearPublisher {
    private const val PATH = "/azarakhsh/summary"
    private const val KEY_SUMMARY = "summary"
    private const val KEY_TIMESTAMP = "timestamp"
    private const val KEY_REMINDER_VERSION = "reminderVersion"
    private const val KEY_REMINDER_ENABLED = "reminderEnabled"
    private const val KEY_REMINDER_LANGUAGE = "reminderLanguage"
    private const val KEY_REMINDER_SAMPLE = "reminderSample"
    private const val KEY_REMINDER_TIMES = "reminderTimes"
    private const val KEY_REMINDER_KINDS = "reminderKinds"

    private val lock = Any()
    private val publication = WatchMirrorPublicationGate()

    fun publish(context: Context, platform: Platform) {
        val appContext = context.applicationContext
        // All generation transitions, synchronous invalidation and callback persistence share one
        // lock so late callbacks cannot race a newer publish, opt-out or revocation.
        synchronized(lock) {
            val token = publication.begin()
            // Invalidate the previous suppression plan synchronously before starting a new async
            // Data Layer write, including when this publish is a disable/revocation or will fail.
            runCatching { WatchMirrorPlanStore.save(appContext, null) }
            val state = runCatching { load(platform) }.getOrNull()
            if (state == null) {
                publication.complete(token, success = false)
                return
            }
            val now = System.currentTimeMillis()
            val summary = runCatching { watchSummary(state, now) }.getOrNull()
            if (summary == null) {
                publication.complete(token, success = false)
                return
            }
            val plan =
                if (summary.isNotEmpty() && state.watchReminders && state.notify) {
                    state.watchReminderPlan(now)
                } else {
                    null
                }
            // Only the separate suppression opt-in may persist a local matching plan. The Data
            // Layer payload above still carries the watch plan independently of suppression.
            publication.prepare(token, state.watchMirrorPersistencePlan(plan))
            val task = runCatching {
                val map =
                    PutDataMapRequest.create(PATH)
                        .apply {
                            dataMap.putString(KEY_SUMMARY, summary)
                            dataMap.putLong(KEY_TIMESTAMP, now)
                            if (plan != null && plan.enabled) {
                                dataMap.putInt(KEY_REMINDER_VERSION, WATCH_REMINDER_VERSION)
                                dataMap.putBoolean(KEY_REMINDER_ENABLED, true)
                                dataMap.putString(KEY_REMINDER_LANGUAGE, plan.language.name)
                                dataMap.putBoolean(KEY_REMINDER_SAMPLE, plan.sample)
                                dataMap.putLongArray(
                                    KEY_REMINDER_TIMES,
                                    plan.reminders.map { it.at }.toLongArray(),
                                )
                                dataMap.putIntegerArrayList(
                                    KEY_REMINDER_KINDS,
                                    ArrayList(plan.reminders.map { it.kind.code }),
                                )
                            }
                        }
                        .asPutDataRequest()
                Wearable.getDataClient(appContext).putDataItem(map)
            }
                .getOrNull()
            if (task == null) {
                publication.complete(token, success = false)
                return
            }
            val attached = runCatching {
                task.addOnCompleteListener { completed ->
                    synchronized(lock) {
                        val persist =
                            publication.complete(
                                token,
                                success = completed.isSuccessful,
                            )
                        if (persist != null) {
                            runCatching {
                                WatchMirrorPlanStore.save(appContext, persist)
                            }
                        }
                    }
                }
            }
                .isSuccess
            if (!attached) publication.complete(token, success = false)
        }
    }
}
