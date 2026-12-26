package io.github.sudosz.azarakhsh.wear

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WearSnoozeTest {
    private val at = 10_000L
    private val planTimestamp = 500L
    private val reminder = WearReminder(at, WearReminderKind.START)

    private fun plan(vararg reminders: WearReminder) =
        WearReminderPlan(
            enabled = true,
            language = WearLanguage.TR,
            sample = true,
            reminders = reminders.toList(),
        )

    private fun storedDue(): WearDueReminder {
        val stored =
            WearWatchStoreState(
                planTimestamp,
                "Summary",
                plan(reminder, WearReminder(at + 60_000L, WearReminderKind.END)),
            )
        val decision = stored.deliver(at, reminder.kind, now = at)
        assertTrue(decision is WearDeliveryDecision.Deliver)
        return (decision as WearDeliveryDecision.Deliver).due
    }

    private fun noticeState(due: WearDueReminder, postedAt: Long = at + 2_000L): WearSnoozeState {
        val result =
            WearSnoozePolicy.rememberNotice(
                state = WearSnoozeState.EMPTY,
                planEnabled = due.nextState.plan.enabled,
                planTimestamp = due.nextState.timestamp,
                reminder = due.reminder,
                postedAt = postedAt,
            )
        assertNotNull(result)
        return result ?: error("notice was rejected")
    }

    private fun scheduledState(
        due: WearDueReminder,
        now: Long = at + 3_000L,
    ): Pair<WearSnoozeRecord, WearSnoozeState> {
        val withNotice = noticeState(due)
        val decision =
            WearSnoozePolicy.schedule(
                state = withNotice,
                planEnabled = true,
                planTimestamp = due.nextState.timestamp,
                consent = true,
                notificationsEnabled = true,
                reminder = due.reminder,
                actionPlanTimestamp = due.nextState.timestamp,
                now = now,
            )
        assertTrue(decision is WearSnoozeDecision.Scheduled)
        val scheduled = decision as WearSnoozeDecision.Scheduled
        return scheduled.record to scheduled.nextState
    }

    @Test
    fun timelyNotificationOffersOneSnoozeAndReplayIsIgnored() {
        assertEquals(5 * 60_000L, WEAR_SNOOZE_DELAY_MS)
        val due = storedDue()
        assertEquals(planTimestamp, due.nextState.timestamp)
        assertTrue(due.nextState.plan.enabled)

        assertNull(
            WearSnoozePolicy.rememberNotice(
                WearSnoozeState.EMPTY,
                planEnabled = false,
                planTimestamp = planTimestamp,
                reminder = due.reminder,
                postedAt = at,
            ),
        )
        assertNull(
            WearSnoozePolicy.rememberNotice(
                WearSnoozeState.EMPTY,
                planEnabled = true,
                planTimestamp = 0L,
                reminder = due.reminder,
                postedAt = at,
            ),
        )
        // Never early, and a notification already at/after the five-minute grace is not eligible.
        assertNull(
            WearSnoozePolicy.rememberNotice(
                WearSnoozeState.EMPTY,
                planEnabled = true,
                planTimestamp = planTimestamp,
                reminder = due.reminder,
                postedAt = at - 1,
            ),
        )
        assertNull(
            WearSnoozePolicy.rememberNotice(
                WearSnoozeState.EMPTY,
                planEnabled = true,
                planTimestamp = planTimestamp,
                reminder = due.reminder,
                postedAt = at + WEAR_DELIVERY_GRACE_MS,
            ),
        )

        val eligiblePosts = listOf(at, at + 1, at + WEAR_DELIVERY_GRACE_MS - 1)
        for (postedAt in eligiblePosts) {
            val state = noticeState(due, postedAt)
            assertEquals(
                listOf(WearSnoozeNotice(due.reminder, planTimestamp, postedAt)),
                state.notices,
            )
            assertTrue(state.pending.isEmpty())
        }
        val withNotice = noticeState(due)
        assertEquals(
            withNotice,
            WearSnoozePolicy.rememberNotice(
                withNotice,
                planEnabled = true,
                planTimestamp = planTimestamp,
                reminder = due.reminder,
                postedAt = at + 4_000L,
            ),
        )

        val actionNow = at + 4_000L
        val decision =
            WearSnoozePolicy.schedule(
                state = withNotice,
                planEnabled = true,
                planTimestamp = planTimestamp,
                consent = true,
                notificationsEnabled = true,
                reminder = due.reminder,
                actionPlanTimestamp = planTimestamp,
                now = actionNow,
            )
        assertTrue(decision is WearSnoozeDecision.Scheduled)
        val scheduled = decision as WearSnoozeDecision.Scheduled
        assertEquals(
            WearSnoozeRecord(due.reminder, planTimestamp, actionNow + WEAR_SNOOZE_DELAY_MS),
            scheduled.record,
        )
        assertTrue(scheduled.nextState.notices.isEmpty())
        assertEquals(listOf(scheduled.record), scheduled.nextState.pending)

        // The one-time action is consumed: duplicate taps, stale generation and disabled paths
        // cannot create another snooze or another alarm.
        val replays =
            listOf(
                WearSnoozePolicy.schedule(
                    scheduled.nextState,
                    planEnabled = true,
                    planTimestamp = planTimestamp,
                    consent = true,
                    notificationsEnabled = true,
                    reminder = due.reminder,
                    actionPlanTimestamp = planTimestamp,
                    now = actionNow + 1_000L,
                ),
                WearSnoozePolicy.schedule(
                    withNotice,
                    planEnabled = true,
                    planTimestamp = planTimestamp,
                    consent = true,
                    notificationsEnabled = true,
                    reminder = due.reminder,
                    actionPlanTimestamp = planTimestamp + 1,
                    now = actionNow,
                ),
                WearSnoozePolicy.schedule(
                    withNotice,
                    planEnabled = true,
                    planTimestamp = planTimestamp,
                    consent = false,
                    notificationsEnabled = true,
                    reminder = due.reminder,
                    actionPlanTimestamp = planTimestamp,
                    now = actionNow,
                ),
                WearSnoozePolicy.schedule(
                    withNotice,
                    planEnabled = true,
                    planTimestamp = planTimestamp,
                    consent = true,
                    notificationsEnabled = false,
                    reminder = due.reminder,
                    actionPlanTimestamp = planTimestamp,
                    now = actionNow,
                ),
                WearSnoozePolicy.schedule(
                    withNotice,
                    planEnabled = false,
                    planTimestamp = planTimestamp,
                    consent = true,
                    notificationsEnabled = true,
                    reminder = due.reminder,
                    actionPlanTimestamp = planTimestamp,
                    now = actionNow,
                ),
                WearSnoozePolicy.schedule(
                    withNotice,
                    planEnabled = true,
                    planTimestamp = planTimestamp,
                    consent = true,
                    notificationsEnabled = true,
                    reminder = WearReminder(at, WearReminderKind.END),
                    actionPlanTimestamp = planTimestamp,
                    now = actionNow,
                ),
            )
        replays.forEach { assertTrue(it is WearSnoozeDecision.Ignored) }
    }

    @Test
    fun snoozeDeliveryNeverEarlyIsConsumedOnceAndCannotBeResnoozed() {
        val due = storedDue()
        val (record, state) = scheduledState(due)
        val dueAt = record.dueAt

        val early =
            WearSnoozePolicy.deliver(
                state = state,
                planEnabled = true,
                planTimestamp = planTimestamp,
                consent = true,
                notificationsEnabled = true,
                reminder = due.reminder,
                actionPlanTimestamp = planTimestamp,
                actionDueAt = dueAt,
                now = dueAt - 1,
            )
        assertTrue(early is WearSnoozeDeliveryDecision.Early)
        assertEquals(listOf(record), state.pending)

        val invalid =
            listOf(
                WearSnoozePolicy.deliver(
                    state,
                    false,
                    planTimestamp,
                    consent = true,
                    notificationsEnabled = true,
                    reminder = due.reminder,
                    actionPlanTimestamp = planTimestamp,
                    actionDueAt = dueAt,
                    now = dueAt,
                ),
                WearSnoozePolicy.deliver(
                    state,
                    true,
                    planTimestamp,
                    consent = false,
                    notificationsEnabled = true,
                    reminder = due.reminder,
                    actionPlanTimestamp = planTimestamp,
                    actionDueAt = dueAt,
                    now = dueAt,
                ),
                WearSnoozePolicy.deliver(
                    state,
                    true,
                    planTimestamp,
                    consent = true,
                    notificationsEnabled = false,
                    reminder = due.reminder,
                    actionPlanTimestamp = planTimestamp,
                    actionDueAt = dueAt,
                    now = dueAt,
                ),
                WearSnoozePolicy.deliver(
                    state,
                    true,
                    planTimestamp,
                    consent = true,
                    notificationsEnabled = true,
                    reminder = due.reminder,
                    actionPlanTimestamp = planTimestamp + 1,
                    actionDueAt = dueAt,
                    now = dueAt,
                ),
                WearSnoozePolicy.deliver(
                    state,
                    true,
                    planTimestamp,
                    consent = true,
                    notificationsEnabled = true,
                    reminder = due.reminder,
                    actionPlanTimestamp = planTimestamp,
                    actionDueAt = dueAt + 1,
                    now = dueAt,
                ),
                WearSnoozePolicy.deliver(
                    state,
                    true,
                    planTimestamp,
                    consent = true,
                    notificationsEnabled = true,
                    reminder = WearReminder(at, WearReminderKind.END),
                    actionPlanTimestamp = planTimestamp,
                    actionDueAt = dueAt,
                    now = dueAt,
                ),
            )
        invalid.forEach { assertTrue(it is WearSnoozeDeliveryDecision.Ignored) }

        val delivered =
            WearSnoozePolicy.deliver(
                state,
                true,
                planTimestamp,
                consent = true,
                notificationsEnabled = true,
                reminder = due.reminder,
                actionPlanTimestamp = planTimestamp,
                actionDueAt = dueAt,
                now = dueAt,
            )
        assertTrue(delivered is WearSnoozeDeliveryDecision.Deliver)
        val followUp = (delivered as WearSnoozeDeliveryDecision.Deliver).due
        assertEquals(due.reminder, followUp.reminder)
        assertEquals(planTimestamp, followUp.planTimestamp)
        assertEquals(dueAt, followUp.dueAt)
        assertTrue(followUp.nextState.pending.isEmpty())

        val replay =
            WearSnoozePolicy.deliver(
                state = followUp.nextState,
                planEnabled = true,
                planTimestamp = planTimestamp,
                consent = true,
                notificationsEnabled = true,
                reminder = due.reminder,
                actionPlanTimestamp = planTimestamp,
                actionDueAt = dueAt,
                now = dueAt,
            )
        assertTrue(replay is WearSnoozeDeliveryDecision.Ignored)
        // The follow-up has no fresh notice, so it cannot be snoozed again.
        assertTrue(
            WearSnoozePolicy.schedule(
                state = followUp.nextState,
                planEnabled = true,
                planTimestamp = planTimestamp,
                consent = true,
                notificationsEnabled = true,
                reminder = due.reminder,
                actionPlanTimestamp = planTimestamp,
                now = dueAt,
            ) is WearSnoozeDecision.Ignored,
        )

        val withinGrace =
            WearSnoozePolicy.deliver(
                state,
                true,
                planTimestamp,
                consent = true,
                notificationsEnabled = true,
                reminder = due.reminder,
                actionPlanTimestamp = planTimestamp,
                actionDueAt = dueAt,
                now = dueAt + WEAR_DELIVERY_GRACE_MS - 1,
            )
        assertTrue(withinGrace is WearSnoozeDeliveryDecision.Deliver)
        val late =
            WearSnoozePolicy.deliver(
                state,
                true,
                planTimestamp,
                consent = true,
                notificationsEnabled = true,
                reminder = due.reminder,
                actionPlanTimestamp = planTimestamp,
                actionDueAt = dueAt,
                now = dueAt + WEAR_DELIVERY_GRACE_MS,
            )
        assertTrue(late is WearSnoozeDeliveryDecision.LateDropped)
        assertTrue((late as WearSnoozeDeliveryDecision.LateDropped).nextState.pending.isEmpty())
    }

    @Test
    fun pendingSnoozesAndActionsAreCancelledOnRevocationReplanAndReconcile() {
        val due = storedDue()
        val (record, state) = scheduledState(due)
        val now = record.dueAt - 1

        assertEquals(
            state,
            WearSnoozePolicy.reconcile(state, true, planTimestamp, consent = true, now = now),
        )
        val overdue =
            WearSnoozePolicy.reconcile(
                state,
                true,
                planTimestamp,
                consent = true,
                now = record.dueAt,
            )
        assertTrue(overdue.pending.isEmpty())
        assertTrue(overdue.notices.isEmpty())
        // A newer plan generation / replan invalidates both pending alarms and stale actions.
        assertEquals(
            WearSnoozeState.EMPTY,
            WearSnoozePolicy.reconcile(
                state,
                true,
                planTimestamp + 1,
                consent = true,
                now = now,
            ),
        )
        assertEquals(
            WearSnoozeState.EMPTY,
            WearSnoozePolicy.reconcile(state, false, planTimestamp, consent = true, now = now),
        )
        assertEquals(
            WearSnoozeState.EMPTY,
            WearSnoozePolicy.reconcile(state, true, planTimestamp, consent = false, now = now),
        )
        assertTrue(
            WearSnoozePolicy.schedule(
                state = WearSnoozeState.EMPTY,
                planEnabled = true,
                planTimestamp = planTimestamp + 1,
                consent = true,
                notificationsEnabled = true,
                reminder = due.reminder,
                actionPlanTimestamp = planTimestamp,
                now = now,
            ) is WearSnoozeDecision.Ignored,
        )
    }

    @Test
    fun snoozeCodecRoundTripsAndRejectsGarbageWithoutLabels() {
        val due = storedDue()
        val (record, state) = scheduledState(due)
        val withNotice = noticeState(due)
        val both = state.copy(notices = withNotice.notices)
        val encoded = encodeWearSnoozeState(both)
        assertEquals(both, decodeWearSnoozeState(encoded))
        assertEquals(WearSnoozeState.EMPTY, decodeWearSnoozeState(null))
        assertEquals(WearSnoozeState.EMPTY, decodeWearSnoozeState(""))
        assertFalse(encoded.contains("Summary"))
        assertFalse(encoded.contains("Sample"))
        assertFalse(encoded.contains("START"))
        val singlePending = WearSnoozeState(pending = listOf(record))
        assertEquals(singlePending, decodeWearSnoozeState(encodeWearSnoozeState(singlePending)))
        assertTrue(record.dueAt > record.reminder.at)

        val garbage =
            listOf(
                "x",
                "2|0|0|0",
                "1|bad|",
                "1||bad",
                "1|1:9:500:10000|",
                "1|0:99:500:10000|",
                "1|10000:0:0:10000|",
                "1|10000:0:500:9000|",
                "1|10000:0:500:10000:extra|",
                "1|10000:0:500:10000;10000:0:500:10000|",
                "1|0:0:500:10000|",
                "1||0:0:500:10000",
                "1|10000:0:500:10000|10001:0:0:12000",
            )
        garbage.forEachIndexed { index, raw ->
            assertEquals("garbage #$index", WearSnoozeState.EMPTY, decodeWearSnoozeState(raw))
        }
    }

    @Test
    fun snoozeAndFollowUpCopyIsLocalizedAndMarked() {
        assertEquals("Snooze 5 min", WearReminderText.snoozeAction(WearLanguage.EN))
        assertEquals("۵ دقیقه تعویق", WearReminderText.snoozeAction(WearLanguage.FA))
        assertEquals("5 dk ertele", WearReminderText.snoozeAction(WearLanguage.TR))
        assertEquals("Snoozed", WearReminderText.snoozedLabel(WearLanguage.EN))
        for (language in WearLanguage.entries) {
            for (kind in WearReminderKind.entries) {
                val action = WearReminderText.snoozeAction(language)
                assertTrue(action.isNotBlank())
                val title = WearReminderText.title(language, kind, sample = false)
                val snoozedTitle =
                    WearReminderText.title(language, kind, sample = false, snoozed = true)
                assertFalse(title == snoozedTitle)
                assertTrue(snoozedTitle.contains(title))
                assertTrue(snoozedTitle.contains(WearReminderText.snoozedLabel(language)))
                val body = WearReminderText.body(language, kind)
                val snoozedBody = WearReminderText.body(language, kind, snoozed = true)
                assertFalse(body == snoozedBody)
                assertTrue(snoozedBody.contains(body))
                val sampleSnoozed =
                    WearReminderText.title(language, kind, sample = true, snoozed = true)
                assertTrue(sampleSnoozed.contains(snoozedTitle))
            }
        }
    }
}
