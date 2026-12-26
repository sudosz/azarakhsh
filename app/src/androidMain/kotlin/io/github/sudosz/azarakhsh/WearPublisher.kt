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

    fun publish(context: Context, platform: Platform) {
        val state = runCatching { load(platform) }.getOrNull() ?: return
        val appContext = context.applicationContext
        val now = System.currentTimeMillis()
        val summary = runCatching { watchSummary(state, now) }.getOrNull() ?: return
        val plan =
            if (summary.isNotEmpty() && state.watchReminders && state.notify) {
                state.watchReminderPlan(now)
            } else {
                null
            }
        runCatching {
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
            Wearable.getDataClient(appContext).putDataItem(map).addOnFailureListener { _ ->
                /* No Wear OS / Google Play services: phone keeps working. */
            }
        }
    }
}
