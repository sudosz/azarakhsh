package io.github.sudosz.azarakhsh

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.os.Build
import androidx.core.app.NotificationManagerCompat
import org.json.JSONArray
import org.json.JSONObject

/**
 * Test-only fixture entry point for the isolated `.acceptance` Android variant. The receiver is
 * declared only in the acceptance manifest and fails closed in every other build type. It seeds a
 * synthetic non-demo household through the existing persisted save/schedule path, so alarm
 * scheduling, cancellation, boot restoration and notification posting all exercise production entry
 * points without a provider account, network access or real user data.
 */
class AcceptanceFixtureReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val appContext = context.applicationContext
        val nonce = intent.getStringExtra(EXTRA_NONCE)
        val command = intent.getStringExtra(EXTRA_COMMAND).orEmpty()
        val status =
            try {
                if (!allowed(appContext)) error("Acceptance fixture is disabled in this build")
                handle(appContext, command, intent)
                status(appContext, command, nonce)
            } catch (error: Exception) {
                JSONObject()
                    .put("ok", false)
                    .put("command", command.take(32))
                    .put("nonce", nonce.orEmpty())
                    .put("error", error.message?.take(160) ?: "Acceptance fixture error")
            }
        writeStatus(appContext, status)
        resultData = status.toString()
    }

    private fun handle(context: Context, command: String, intent: Intent) {
        when (command) {
            "status" -> Unit
            "cancel" -> cancel(context)
            "reset" -> reset(context)
            "seed" -> seed(context, intent)
            "replace" -> replace(context, intent)
            else -> error("Unknown acceptance fixture command")
        }
    }

    private fun cancel(context: Context) {
        NotificationManagerCompat.from(context).cancelAll()
        AndroidPlatform(context).schedule(emptyList())
    }

    private fun reset(context: Context) {
        NotificationManagerCompat.from(context).cancelAll()
        save(
            AndroidPlatform(context),
            Household(language = Language.EN, theme = ThemeMode.DARK),
        )
    }

    private fun seed(context: Context, intent: Intent) {
        val firstSeconds = requiredSeconds(intent, EXTRA_FIRST_IN_SEC)
        val secondSeconds = optionalSeconds(intent, EXTRA_SECOND_IN_SEC)
        val now = System.currentTimeMillis()
        NotificationManagerCompat.from(context).cancelAll()
        save(
            AndroidPlatform(context),
            Household(
                language = Language.EN,
                places =
                    listOf(
                        Place(
                            feed = fixtureFeed(now, firstSeconds, secondSeconds, revision = 1),
                            offsets = setOf(0),
                            account = Account(FIXTURE_TOKEN, FIXTURE_BILL),
                            name = FIXTURE_NAME,
                        ),
                    ),
                demo = false,
                offline = false,
                notify = true,
                watchReminders = false,
            ),
        )
    }

    private fun replace(context: Context, intent: Intent) {
        val current = load(AndroidPlatform(context))
        val place = current.places.singleOrNull() ?: error("Acceptance fixture is not seeded")
        require(
            !current.demo &&
                current.notify &&
                !current.watchReminders &&
                place.name == FIXTURE_NAME &&
                place.account?.token == FIXTURE_TOKEN &&
                place.account?.bill == FIXTURE_BILL &&
                place.issue == null &&
                place.feed.status == SyncStatus.FRESH,
        ) {
            "Acceptance fixture state does not match the disposable seed"
        }
        val firstSeconds = requiredSeconds(intent, EXTRA_FIRST_IN_SEC)
        val secondSeconds = optionalSeconds(intent, EXTRA_SECOND_IN_SEC)
        val now = System.currentTimeMillis()
        val revision = (place.feed.schedule?.revision ?: 0L) + 1
        val updatedPlace =
            place.copy(
                feed = fixtureFeed(now, firstSeconds, secondSeconds, revision),
                offsets = setOf(0),
                issue = null,
                lastBackgroundSync = null,
                quietStart = null,
                quietEnd = null,
                pausedUntil = null,
                reminderStyle = ReminderStyle.NORMAL,
                showCountdown = false,
                showWindowCountdown = false,
                allowSnooze = false,
                remindAtEnd = false,
                eveningBriefing = false,
                detailedChangeNotices = false,
                batteryHint = false,
                historyEnabled = false,
                history = emptyList(),
                chargingLossClue = false,
                taskerEvent = false,
                finalEscalation = false,
            )
        save(
            AndroidPlatform(context),
            current.copy(
                places = listOf(updatedPlace),
                demo = false,
                offline = false,
                notify = true,
                watchReminders = false,
                testAt = null,
            ),
        )
    }

    private fun fixtureFeed(
        now: Long,
        firstSeconds: Long,
        secondSeconds: Long?,
        revision: Long,
    ): Feed {
        val firstStart = now + firstSeconds * 1_000L
        val outages =
            mutableListOf(
                Outage("acceptance-first", firstStart, firstStart + OUTAGE_DURATION_MS),
            )
        if (secondSeconds != null) {
            val secondStart = now + secondSeconds * 1_000L
            outages += Outage("acceptance-second", secondStart, secondStart + OUTAGE_DURATION_MS)
        }
        val schedule =
            Schedule(
                revision = revision,
                checkedAt = now,
                from = now - 60_000L,
                until = now + 3_600_000L,
                outages = outages,
            )
        return Feed(schedule, SyncStatus.FRESH)
    }

    private fun requiredSeconds(intent: Intent, key: String): Long {
        val value = intent.getLongExtra(key, -1L)
        return value.takeIf { it in MIN_SECONDS..MAX_SECONDS }
            ?: error("$key must be between $MIN_SECONDS and $MAX_SECONDS")
    }

    private fun optionalSeconds(intent: Intent, key: String): Long? {
        if (!intent.hasExtra(key)) return null
        val value = intent.getLongExtra(key, 0L)
        if (value == 0L) return null
        return value.takeIf { it in MIN_SECONDS..MAX_SECONDS }
            ?: error("$key must be zero or between $MIN_SECONDS and $MAX_SECONDS")
    }

    private fun status(context: Context, command: String, nonce: String?): JSONObject {
        val now = System.currentTimeMillis()
        val state = runCatching { load(AndroidPlatform(context)) }.getOrNull()
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val exact =
            Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarmManager.canScheduleExactAlarms()
        val notifications = JSONArray()
        context.getSystemService(NotificationManager::class.java)?.activeNotifications?.forEach {
            active ->
            if (active.packageName == context.packageName) {
                val notification = active.notification
                val extras = notification.extras
                val channel =
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        notification.channelId.orEmpty()
                    } else {
                        ""
                    }
                notifications.put(
                    JSONObject()
                        .put("tag", active.tag.orEmpty())
                        .put("id", active.id)
                        .put("channel", channel)
                        .put("postTime", active.postTime)
                        .put(
                            "title",
                            extras
                                .getCharSequence(Notification.EXTRA_TITLE)
                                ?.toString()
                                .orEmpty()
                                .take(120),
                        )
                        .put(
                            "text",
                            extras
                                .getCharSequence(Notification.EXTRA_TEXT)
                                ?.toString()
                                .orEmpty()
                                .take(240),
                        ),
                )
            }
        }
        val queued = JSONArray()
        AlarmStore.load(context).forEach { alert -> queued.put(JSONObject().put("at", alert.at)) }
        val planned = JSONArray()
        if (state != null && state.notify) {
            state.alerts(now).forEach { alert -> planned.put(JSONObject().put("at", alert.at)) }
        }
        return JSONObject()
            .put("ok", true)
            .put("command", command.take(32))
            .put("nonce", nonce.orEmpty())
            .put("now", now)
            .put("buildType", BuildConfig.BUILD_TYPE)
            .put("package", context.packageName)
            .put("sdk", Build.VERSION.SDK_INT)
            .put("providerConnectionEnabled", AndroidPlatform(context).canConnect)
            .put("notificationsEnabled", Notifications.enabled(context))
            .put("canScheduleExactAlarms", exact)
            .put("approximate", !exact)
            .put("notify", state?.notify ?: false)
            .put("demo", state?.demo ?: false)
            .put("watchReminders", state?.watchReminders ?: false)
            .put("places", state?.places?.size ?: 0)
            .put("planned", planned)
            .put("queued", queued)
            .put("notifications", notifications)
    }

    private fun writeStatus(context: Context, status: JSONObject) {
        context.openFileOutput(STATUS_FILE, Context.MODE_PRIVATE).use { output ->
            output.write(status.toString().toByteArray(Charsets.UTF_8))
        }
    }

    private fun allowed(context: Context): Boolean =
        BuildConfig.BUILD_TYPE == "acceptance" &&
            BuildConfig.APPLICATION_ID == ACCEPTANCE_PACKAGE &&
            context.packageName == ACCEPTANCE_PACKAGE &&
            (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0

    private companion object {
        const val ACCEPTANCE_PACKAGE = "io.github.sudosz.azarakhsh.acceptance"
        const val EXTRA_COMMAND = "cmd"
        const val EXTRA_NONCE = "nonce"
        const val EXTRA_FIRST_IN_SEC = "firstInSec"
        const val EXTRA_SECOND_IN_SEC = "secondInSec"
        const val FIXTURE_TOKEN = "acceptance-synthetic-token"
        const val FIXTURE_BILL = "0000000000000"
        const val FIXTURE_NAME = "Acceptance Home"
        const val STATUS_FILE = "acceptance-status.json"
        const val OUTAGE_DURATION_MS = 300_000L
        const val MIN_SECONDS = 5L
        const val MAX_SECONDS = 900L
    }
}
