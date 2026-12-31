package io.github.sudosz.azarakhsh.wear

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.service.notification.StatusBarNotification
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Verifies real reminder notification posting, one-time 5-minute snooze action via sandbox
 * POST_NOTIFICATIONS, early/replay rejection, follow-up metadata, and revocation tombstone safety
 * across FA/EN/TR.
 */
@RunWith(AndroidJUnit4::class)
class WearNotificationSnoozeQaTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val targetContext: Context
        get() = instrumentation.targetContext

    private val notificationManager: NotificationManager
        get() = targetContext.getSystemService(NotificationManager::class.java)

    private val prefs
        get() = targetContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    @Before
    fun setUp() {
        WearQaEnvironment.grantPostNotifications(instrumentation, targetContext.packageName)
        assertTrue(
            "Sandbox POST_NOTIFICATIONS must enable app notifications for QA",
            WearReminderStore.notificationsEnabled(targetContext),
        )
        notificationManager.cancelAll()
    }

    @After
    fun tearDown() {
        WearReminderStore.setConsent(targetContext, false)
        notificationManager.cancelAll()
    }

    @Test
    fun reminderNotificationSnoozeActionAndReplayChecksPassForAllLocales() {
        for (language in WearLanguage.entries) {
            verifyNotificationAndSnoozeLifecycle(language)
        }
    }

    private fun verifyNotificationAndSnoozeLifecycle(language: WearLanguage) {
        val now = System.currentTimeMillis()
        val plan = WearQaFixtures.dueReminderPlan(language, now)
        val dueReminder = plan.reminders.first()
        val futureReminder = plan.reminders.last()
        val state =
            WearQaFixtures.stateFor(
                context = targetContext,
                scenario = WearQaFixtures.Scenario.NEAR,
                language = language,
                now = now,
                plan = plan,
            )

        WearReminderStore.setConsent(targetContext, true)
        assertTrue(WearReminderStore.applyState(targetContext, state, now, notifyTile = false))

        // 1. Trigger the real reminder receiver for the timely SOON alert.
        val reminderIntent =
            Intent(targetContext, WearReminderReceiver::class.java).apply {
                action = ACTION_REMINDER
                putExtra(WearReminderStore.EXTRA_AT, dueReminder.at)
                putExtra(WearReminderStore.EXTRA_KIND, dueReminder.kind.code)
            }
        WearReminderReceiver().onReceive(targetContext, reminderIntent)

        val posted = waitForActiveNotification("initial notification ($language)")
        assertEquals(
            WearReminderText.title(language, dueReminder.kind, sample = true, snoozed = false),
            posted.notification.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString(),
        )
        assertEquals(
            WearReminderText.body(language, dueReminder.kind, snoozed = false),
            posted.notification.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString(),
        )
        val actions = posted.notification.actions
        assertEquals(1, actions?.size ?: 0)
        val snoozeAction = requireNotNull(actions?.firstOrNull())
        assertEquals(WearReminderText.snoozeAction(language), snoozeAction.title?.toString())
        assertNotNull(snoozeAction.actionIntent)

        // Summaries must never be persisted in SharedPreferences.
        assertFalse(prefs.contains(LEGACY_KEY_SUMMARY))
        val encodedSnoozeBefore = prefs.getString(KEY_SNOOZE, null)
        assertNotNull(encodedSnoozeBefore)
        assertFalse(encodedSnoozeBefore.orEmpty().contains("Sample"))
        assertFalse(encodedSnoozeBefore.orEmpty().contains("داده"))
        assertFalse(encodedSnoozeBefore.orEmpty().contains("Örnek"))

        // 2. State replay check: equal and older payloads cannot resurrect the consumed SOON alert.
        assertFalse(WearReminderStore.applyState(targetContext, state, now + 1_000L, false))
        assertFalse(
            WearReminderStore.applyState(
                targetContext,
                state.copy(timestamp = state.timestamp - 1L),
                now + 1_000L,
                false,
            ),
        )
        assertEquals(
            listOf(futureReminder),
            WearReminderStore.watchState(targetContext).plan.reminders,
        )
        WearReminderReceiver().onReceive(targetContext, reminderIntent)
        val afterReminderReplay = decodeWearSnoozeState(prefs.getString(KEY_SNOOZE, null))
        assertEquals(1, afterReminderReplay.notices.size)
        assertTrue(afterReminderReplay.pending.isEmpty())

        // 3. Fire the real notification PendingIntent to invoke non-exported WearSnoozeReceiver.
        val tapStart = System.currentTimeMillis()
        snoozeAction.actionIntent.send()

        val snoozedState =
            waitUntilValue("pending snooze created ($language)") {
                val decoded = decodeWearSnoozeState(prefs.getString(KEY_SNOOZE, null))
                if (decoded.notices.isEmpty() && decoded.pending.size == 1) decoded else null
            }
        waitForNoActiveNotification("original alert cancelled on snooze ($language)")

        val record = snoozedState.pending.single()
        assertEquals(dueReminder, record.reminder)
        assertEquals(state.timestamp, record.planTimestamp)
        val delayMs = record.dueAt - tapStart
        assertTrue(
            "Expected 5-minute snooze delay, got ${delayMs}ms",
            delayMs in (WEAR_SNOOZE_DELAY_MS - 5_000L)..(WEAR_SNOOZE_DELAY_MS + 10_000L),
        )

        // 4. Snooze action replay check: both cancelled PendingIntent and direct broadcast fail.
        runCatching { snoozeAction.actionIntent.send() }
            .onFailure { error ->
                assertTrue(
                    "Unexpected replay error: $error",
                    error is PendingIntent.CanceledException,
                )
            }
        val directSnoozeIntent =
            Intent(targetContext, WearSnoozeReceiver::class.java).apply {
                action = WearSnoozeReceiver.ACTION_SNOOZE
                putExtra(WearReminderStore.EXTRA_AT, dueReminder.at)
                putExtra(WearReminderStore.EXTRA_KIND, dueReminder.kind.code)
                putExtra(WearSnoozeIntents.EXTRA_PLAN_TIMESTAMP, state.timestamp)
            }
        WearSnoozeReceiver().onReceive(targetContext, directSnoozeIntent)
        assertEquals(
            listOf(record),
            decodeWearSnoozeState(prefs.getString(KEY_SNOOZE, null)).pending,
        )

        // 5. Early delivery broadcast leaves the pending record intact and posts nothing.
        val earlyDeliveryIntent =
            Intent(targetContext, WearSnoozeReceiver::class.java).apply {
                action = WearSnoozeReceiver.ACTION_SNOOZE_DELIVERY
                putExtra(WearReminderStore.EXTRA_AT, record.reminder.at)
                putExtra(WearReminderStore.EXTRA_KIND, record.reminder.kind.code)
                putExtra(WearSnoozeIntents.EXTRA_PLAN_TIMESTAMP, record.planTimestamp)
                putExtra(WearSnoozeIntents.EXTRA_DUE_AT, record.dueAt)
            }
        WearSnoozeReceiver().onReceive(targetContext, earlyDeliveryIntent)
        assertEquals(
            listOf(record),
            decodeWearSnoozeState(prefs.getString(KEY_SNOOZE, null)).pending,
        )
        assertNull(currentReminderNotification())

        // 6. Deliver via real WearReminderStore.deliverSnooze at dueAt; verify no re-snooze action.
        WearReminderStore.deliverSnooze(
            context = targetContext,
            reminder = record.reminder,
            actionPlanTimestamp = record.planTimestamp,
            actionDueAt = record.dueAt,
            now = record.dueAt,
        )
        val followUp = waitForActiveNotification("snoozed follow-up ($language)")
        assertEquals(
            WearReminderText.title(language, dueReminder.kind, sample = true, snoozed = true),
            followUp.notification.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString(),
        )
        assertEquals(
            WearReminderText.body(language, dueReminder.kind, snoozed = true),
            followUp.notification.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString(),
        )
        assertTrue(followUp.notification.extras.getBoolean(Notification.EXTRA_SHOW_WHEN))
        assertEquals(record.dueAt, followUp.notification.`when`)
        assertTrue(
            "Snoozed follow-up must not offer another snooze",
            followUp.notification.actions.isNullOrEmpty(),
        )
        assertFalse(prefs.contains(KEY_SNOOZE))

        // 7. Replay delivery and snooze after follow-up: both must remain ignored.
        WearReminderStore.deliverSnooze(
            context = targetContext,
            reminder = record.reminder,
            actionPlanTimestamp = record.planTimestamp,
            actionDueAt = record.dueAt,
            now = record.dueAt,
        )
        WearReminderStore.snooze(targetContext, record.reminder, record.planTimestamp, record.dueAt)
        assertFalse(prefs.contains(KEY_SNOOZE))

        // 8. Revoking consent cancels active alerts, wipes plan/snooze and keeps tombstone.
        WearReminderStore.setConsent(targetContext, false)
        waitForNoActiveNotification("revocation clears follow-up ($language)")
        assertFalse(prefs.contains(KEY_PLAN))
        assertFalse(prefs.contains(KEY_SNOOZE))
        assertEquals(state.timestamp, prefs.getLong(KEY_TIMESTAMP, 0L))
        assertFalse(WearReminderStore.applyState(targetContext, state, record.dueAt, false))
        assertFalse(WearReminderStore.watchState(targetContext).plan.enabled)
    }

    private fun currentReminderNotification(): StatusBarNotification? =
        notificationManager.activeNotifications.firstOrNull { it.tag == NOTIFICATION_TAG }

    private fun waitForActiveNotification(label: String): StatusBarNotification =
        waitUntilValue(label) { currentReminderNotification() }

    private fun waitForNoActiveNotification(label: String) {
        waitUntilValue(label) { if (currentReminderNotification() == null) Unit else null }
    }

    private fun <T : Any> waitUntilValue(label: String, probe: () -> T?): T {
        val deadline = SystemClock.elapsedRealtime() + 5_000L
        while (SystemClock.elapsedRealtime() < deadline) {
            val value = probe()
            if (value != null) return value
            SystemClock.sleep(50)
        }
        throw AssertionError("Timed out waiting for $label")
    }

    companion object {
        private const val PREFS_NAME = "wear_reminders"
        private const val KEY_TIMESTAMP = "timestamp"
        private const val KEY_PLAN = "plan"
        private const val KEY_SNOOZE = "snooze"
        private const val LEGACY_KEY_SUMMARY = "summary"
        private const val NOTIFICATION_TAG = "azarakhsh.wear.reminder"
        private const val ACTION_REMINDER = "io.github.sudosz.azarakhsh.wear.action.REMINDER"
    }
}
