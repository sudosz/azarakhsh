package io.github.sudosz.azarakhsh.wear

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WearPlanTest {
    private fun reminder(at: Long, kind: WearReminderKind = WearReminderKind.SOON) =
        WearReminder(at, kind)

    private fun plan(
        reminders: List<WearReminder> = listOf(reminder(2_000L)),
        enabled: Boolean = true,
        language: WearLanguage = WearLanguage.EN,
        sample: Boolean = false,
    ) =
        WearReminderPlan(
            enabled = enabled,
            language = language,
            sample = sample,
            reminders = reminders,
        )

    @Test
    fun fromPayloadValidatesVersionBoundsOrderingAndFailsClosed() {
        val valid =
            WearReminderPlan.fromPayload(
                version = 1,
                enabled = true,
                language = "FA",
                sample = true,
                times = longArrayOf(2_000L, 3_000L),
                kinds = listOf(WearReminderKind.SOON.code, WearReminderKind.END.code),
            )
        assertNotNull(valid)
        assertEquals(
            WearReminderPlan(
                enabled = true,
                language = WearLanguage.FA,
                sample = true,
                reminders =
                    listOf(
                        reminder(2_000L, WearReminderKind.SOON),
                        reminder(3_000L, WearReminderKind.END),
                    ),
            ),
            valid,
        )
        val sameTimeDistinctKinds =
            WearReminderPlan.fromPayload(
                version = 1,
                enabled = true,
                language = "TR",
                sample = false,
                times = longArrayOf(2_000L, 2_000L),
                kinds = listOf(WearReminderKind.SOON.code, WearReminderKind.START.code),
            )
        assertEquals(
            listOf(
                reminder(2_000L, WearReminderKind.SOON),
                reminder(2_000L, WearReminderKind.START),
            ),
            sameTimeDistinctKinds?.reminders,
        )
        assertNotNull(
            WearReminderPlan.fromPayload(
                version = 1,
                enabled = true,
                language = "TR",
                sample = false,
                times = longArrayOf(),
                kinds = emptyList(),
            ),
        )
        val disabled =
            WearReminderPlan.fromPayload(
                version = 1,
                enabled = false,
                language = null,
                sample = false,
                times = longArrayOf(),
                kinds = emptyList(),
            )
        assertEquals(WearReminderPlan.DISABLED, disabled)

        val tooMany = LongArray(WearReminderPlan.LIMIT + 1) { 1_000L + it }
        val manyKinds = List(WearReminderPlan.LIMIT + 1) { WearReminderKind.SOON.code }
        val invalid =
            listOf(
                WearReminderPlan.fromPayload(2, true, "EN", false, longArrayOf(1), listOf(0)),
                WearReminderPlan.fromPayload(0, true, "EN", false, longArrayOf(1), listOf(0)),
                WearReminderPlan.fromPayload(1, true, null, false, longArrayOf(1), listOf(0)),
                WearReminderPlan.fromPayload(1, true, "XX", false, longArrayOf(1), listOf(0)),
                WearReminderPlan.fromPayload(1, true, "EN", false, null, listOf(0)),
                WearReminderPlan.fromPayload(1, true, "EN", false, longArrayOf(1), null),
                WearReminderPlan.fromPayload(1, true, "EN", false, longArrayOf(1, 2), listOf(0)),
                WearReminderPlan.fromPayload(1, true, "EN", false, tooMany, manyKinds),
                WearReminderPlan.fromPayload(1, true, "EN", false, longArrayOf(0L), listOf(0)),
                WearReminderPlan.fromPayload(1, true, "EN", false, longArrayOf(-1L), listOf(0)),
                WearReminderPlan.fromPayload(1, true, "EN", false, longArrayOf(10L), listOf(99)),
                WearReminderPlan.fromPayload(
                    1,
                    true,
                    "EN",
                    false,
                    longArrayOf(3_000L, 2_000L),
                    listOf(0, 0),
                ),
                WearReminderPlan.fromPayload(
                    1,
                    true,
                    "EN",
                    false,
                    longArrayOf(2_000L, 2_000L),
                    listOf(0, 0),
                ),
                WearReminderPlan.fromPayload(
                    1,
                    true,
                    "EN",
                    false,
                    longArrayOf(2_000L, 2_000L),
                    listOf(WearReminderKind.END.code, WearReminderKind.SOON.code),
                ),
                WearReminderPlan.fromPayload(1, false, "EN", false, longArrayOf(1L), emptyList()),
                WearReminderPlan.fromPayload(1, false, "EN", false, longArrayOf(), listOf(0)),
            )
        invalid.forEachIndexed { index, candidate -> assertNull("invalid #$index", candidate) }
    }

    @Test
    fun codecRoundTripsAndRejectsGarbageWithoutCrashing() {
        val original =
            plan(
                reminders =
                    listOf(
                        reminder(1_000L, WearReminderKind.SOON),
                        reminder(1_000L, WearReminderKind.START),
                        reminder(5_000L, WearReminderKind.BRIEFING),
                    ),
                language = WearLanguage.TR,
                sample = true,
            )
        assertEquals(original, decodeWearPlan(encodeWearPlan(original)))
        val disabled =
            WearReminderPlan(
                enabled = false,
                language = WearLanguage.FA,
                sample = true,
                reminders = emptyList(),
            )
        assertEquals(disabled, decodeWearPlan(encodeWearPlan(disabled)))
        val emptyEnabled = plan(reminders = emptyList())
        assertEquals(emptyEnabled, decodeWearPlan(encodeWearPlan(emptyEnabled)))

        val garbage =
            listOf(
                "",
                "x",
                "1|0|EN|0",
                "2|0|EN|0|",
                "1|1|EN|0|1000",
                "1|1|EN|0|1000:",
                "1|1|EN|0|:0",
                "1|1|EN|0|1000:9",
                "1|1|EN|0|3000:0,2000:0",
                "1|1|EN|0|2000:0,2000:0",
                "1|1|EN|0|2000:1,2000:0",
                "1|1|EN|0|abc:0",
                "1|2|EN|0|",
                "1|1|EN|2|",
                "junk|1|EN|0|1000:0",
                "1|1|XX|0|1000:0",
                "1|0|EN|0|1000:0",
            )
        garbage.forEachIndexed { index, raw ->
            assertNull("garbage #$index", decodeWearPlan(raw))
        }
        val tooMany =
            "1|1|EN|0|" +
                (0 until WearReminderPlan.LIMIT + 1).joinToString(",") { "${1000 + it}:0" }
        assertNull(decodeWearPlan(tooMany))
    }

    @Test
    fun newerPayloadWinsOlderIsIgnoredAndDeletionKeepsTombstone() {
        val firstPlan = plan(listOf(reminder(1_000L)), language = WearLanguage.EN)
        val secondPlan =
            plan(listOf(reminder(2_000L, WearReminderKind.END)), language = WearLanguage.FA)
        val initial = WatchState("Summary A", 100L, firstPlan)
        assertEquals(initial, WatchState().merge(initial))
        assertEquals(initial, initial.merge(WatchState("Old", 90L, secondPlan)))

        val stored = WearWatchStoreState().apply(initial)
        assertNotNull(stored)
        assertEquals("Summary A", stored!!.summary)
        assertEquals(firstPlan, stored.plan)
        assertNull(stored.apply(WatchState("Older", 99L, secondPlan)))
        assertNull(stored.apply(WatchState("Equal redelivery", 100L, secondPlan)))

        val newer = stored.apply(WatchState("Summary B", 110L, secondPlan))
        assertNotNull(newer)
        assertEquals("Summary B", newer!!.summary)
        assertEquals(secondPlan, newer.plan)

        val cleared = newer.cleared()
        assertTrue(cleared.hasMessage)
        assertFalse(cleared.hasSummary)
        assertFalse(cleared.plan.enabled)
        assertTrue(cleared.plan.reminders.isEmpty())
        // Delayed older payload cannot resurrect deleted reminders.
        assertNull(cleared.apply(WatchState("Delayed", 105L, firstPlan)))
        assertNull(cleared.apply(WatchState("Equal", 110L, firstPlan)))
        val revived = cleared.apply(WatchState("Summary C", 120L, firstPlan))
        assertNotNull(revived)
        assertEquals(120L, revived!!.timestamp)
        assertEquals(firstPlan, revived.plan)

        val emptyCleared = WearWatchStoreState().cleared()
        assertEquals(WearWatchStoreState(), emptyCleared)
    }

    @Test
    fun deliveredReminderStaysConsumedWhenEqualOrOlderPayloadIsRedelivered() {
        val originalPlan =
            plan(
                reminders =
                    listOf(
                        reminder(1_000L, WearReminderKind.SOON),
                        reminder(1_000L, WearReminderKind.END),
                    ),
            )
        val stored = WearWatchStoreState(100L, "Summary", originalPlan)
        val decision = stored.deliver(1_000L, WearReminderKind.SOON, now = 1_000L)
        val next = (decision as WearDeliveryDecision.Deliver).due.nextState
        assertEquals(listOf(reminder(1_000L, WearReminderKind.END)), next.plan.reminders)
        assertNull(next.apply(WatchState("Equal redelivery", 100L, originalPlan)))
        assertNull(next.apply(WatchState("Older", 90L, originalPlan)))
        assertTrue(
            next.deliver(1_000L, WearReminderKind.SOON, now = 1_000L)
                is WearDeliveryDecision.Ignored,
        )
    }

    @Test
    fun deliveryIsNeverEarlyAndConsumesOnlyTheMatchedKindOnce() {
        val stored =
            WearWatchStoreState(
                timestamp = 100L,
                summary = "Summary",
                plan =
                    plan(
                        reminders =
                            listOf(
                                reminder(1_000L, WearReminderKind.SOON),
                                reminder(1_000L, WearReminderKind.END),
                                reminder(2_000L, WearReminderKind.START),
                            ),
                    ),
            )

        assertTrue(
            stored.deliver(1_000L, WearReminderKind.SOON, now = 999L) is WearDeliveryDecision.Early,
        )
        val delivered = stored.deliver(1_000L, WearReminderKind.SOON, now = 1_000L)
        assertTrue(delivered is WearDeliveryDecision.Deliver)
        val due = (delivered as WearDeliveryDecision.Deliver).due
        assertEquals(reminder(1_000L, WearReminderKind.SOON), due.reminder)
        assertEquals(WearLanguage.EN, due.language)
        assertFalse(due.sample)
        assertEquals(100L, due.nextState.timestamp)
        assertEquals("Summary", due.nextState.summary)
        assertEquals(
            listOf(
                reminder(1_000L, WearReminderKind.END),
                reminder(2_000L, WearReminderKind.START),
            ),
            due.nextState.plan.reminders,
        )
        assertTrue(
            due.nextState.deliver(1_000L, WearReminderKind.SOON, now = 1_000L)
                is WearDeliveryDecision.Ignored,
        )

        val sameTimeOther = due.nextState.deliver(1_000L, WearReminderKind.END, now = 1_000L)
        assertTrue(sameTimeOther is WearDeliveryDecision.Deliver)
        val otherDue = (sameTimeOther as WearDeliveryDecision.Deliver).due
        assertEquals(reminder(1_000L, WearReminderKind.END), otherDue.reminder)
        assertEquals(
            listOf(reminder(2_000L, WearReminderKind.START)),
            otherDue.nextState.plan.reminders,
        )
        assertTrue(
            otherDue.nextState.deliver(1_500L, WearReminderKind.SOON, now = 1_500L)
                is WearDeliveryDecision.Ignored,
        )
        assertTrue(
            otherDue.nextState.deliver(2_000L, WearReminderKind.END, now = 2_000L)
                is WearDeliveryDecision.Ignored,
        )

        val disabled = WearWatchStoreState(100L, "Summary", WearReminderPlan.DISABLED)
        assertTrue(
            disabled.deliver(1_000L, WearReminderKind.SOON, now = 1_000L)
                is WearDeliveryDecision.Ignored,
        )
    }

    @Test
    fun lateDeliveryAllowsUnderFiveMinutesOnceAndConsumesObsoleteBroadcasts() {
        val stored =
            WearWatchStoreState(
                timestamp = 100L,
                summary = "Summary",
                plan =
                    plan(
                        reminders =
                            listOf(
                                reminder(10_000L, WearReminderKind.SOON),
                                reminder(10_000L, WearReminderKind.END),
                                reminder(20_000L, WearReminderKind.START),
                            ),
                        language = WearLanguage.TR,
                        sample = true,
                    ),
            )

        val allowed =
            stored.deliver(
                10_000L,
                WearReminderKind.SOON,
                now = 10_000L + WEAR_DELIVERY_GRACE_MS - 1,
            )
        assertTrue(allowed is WearDeliveryDecision.Deliver)
        val allowedDue = (allowed as WearDeliveryDecision.Deliver).due
        assertEquals(WearLanguage.TR, allowedDue.language)
        assertTrue(allowedDue.sample)
        assertEquals(
            listOf(
                reminder(10_000L, WearReminderKind.END),
                reminder(20_000L, WearReminderKind.START),
            ),
            allowedDue.nextState.plan.reminders,
        )
        assertTrue(
            allowedDue.nextState.deliver(
                10_000L,
                WearReminderKind.SOON,
                now = 10_000L + WEAR_DELIVERY_GRACE_MS - 1,
            ) is WearDeliveryDecision.Ignored,
        )

        val dropped =
            stored.deliver(
                10_000L,
                WearReminderKind.SOON,
                now = 10_000L + WEAR_DELIVERY_GRACE_MS,
            )
        assertTrue(dropped is WearDeliveryDecision.LateDropped)
        val droppedNext = (dropped as WearDeliveryDecision.LateDropped).nextState
        assertEquals(
            listOf(
                reminder(10_000L, WearReminderKind.END),
                reminder(20_000L, WearReminderKind.START),
            ),
            droppedNext.plan.reminders,
        )
        assertTrue(
            droppedNext.deliver(
                10_000L,
                WearReminderKind.SOON,
                now = 10_000L + WEAR_DELIVERY_GRACE_MS,
            ) is WearDeliveryDecision.Ignored,
        )
        // A same-time distinct kind is still delivered on time after another kind was dropped.
        val sameTimeOther =
            droppedNext.deliver(
                10_000L,
                WearReminderKind.END,
                now = 10_000L + WEAR_DELIVERY_GRACE_MS - 1,
            )
        assertTrue(sameTimeOther is WearDeliveryDecision.Deliver)
        assertTrue(
            stored.deliver(
                10_000L,
                WearReminderKind.SOON,
                now = 10_000L + WEAR_DELIVERY_GRACE_MS + 1,
            ) is WearDeliveryDecision.LateDropped,
        )
    }

    @Test
    fun pruningExpiresOldRemindersOnBootAndClockChanges() {
        val stored =
            WearWatchStoreState(
                timestamp = 100L,
                summary = "Summary",
                plan =
                    plan(
                        reminders =
                            listOf(
                                reminder(1_000L, WearReminderKind.SOON),
                                reminder(1_000L, WearReminderKind.END),
                                reminder(2_000L, WearReminderKind.START),
                            ),
                    ),
            )
        assertEquals(3, stored.active(999L).size)
        assertEquals(
            listOf(reminder(2_000L, WearReminderKind.START)),
            stored.active(1_500L),
        )
        assertTrue(stored.active(2_000L).isEmpty())
        // Moving the clock backward keeps future reminders intact.
        assertEquals(stored, stored.prune(500L))

        val pruned = stored.prune(1_000L)
        assertEquals(listOf(reminder(2_000L, WearReminderKind.START)), pruned.plan.reminders)
        assertTrue(pruned.plan.enabled)
        assertEquals("Summary", pruned.summary)
        assertEquals(100L, pruned.timestamp)

        val expired = pruned.prune(2_000L)
        assertTrue(expired.plan.reminders.isEmpty())
        assertTrue(expired.plan.enabled)
        assertEquals(expired, expired.prune(3_000L))

        val disabled = WearWatchStoreState(100L, "Summary", WearReminderPlan.DISABLED)
        assertEquals(disabled, disabled.prune(999_999L))
    }

    @Test
    fun consentPermissionAndPlanGateSchedulingOnly() {
        assertTrue(WearReminderPolicy.shouldSchedule(true, true, true))
        assertFalse(WearReminderPolicy.shouldSchedule(false, true, true))
        assertFalse(WearReminderPolicy.shouldSchedule(true, false, true))
        assertFalse(WearReminderPolicy.shouldSchedule(true, true, false))
        assertFalse(WearReminderPolicy.shouldSchedule(false, false, false))
    }

    @Test
    fun notificationCopyIsGenericLocalizedAndSampleLabeled() {
        for (language in WearLanguage.entries) {
            for (kind in WearReminderKind.entries) {
                val title = WearReminderText.title(language, kind, sample = false)
                val body = WearReminderText.body(language, kind)
                assertTrue(title.isNotBlank())
                assertTrue(body.isNotBlank())
                assertFalse(title.contains("%"))
                assertFalse(body.contains("%"))
                assertEquals(title, WearReminderText.title(language, kind, sample = false))
                val sampleTitle = WearReminderText.title(language, kind, sample = true)
                assertNotEquals(title, sampleTitle)
                assertTrue(sampleTitle.contains(title))
            }
        }
        val english = WearReminderText.title(WearLanguage.EN, WearReminderKind.SOON, sample = false)
        val persian = WearReminderText.title(WearLanguage.FA, WearReminderKind.SOON, sample = false)
        val turkish = WearReminderText.title(WearLanguage.TR, WearReminderKind.SOON, sample = false)
        assertNotEquals(english, persian)
        assertNotEquals(english, turkish)
        assertNotEquals(persian, turkish)
        assertTrue(
            WearReminderText.body(WearLanguage.EN, WearReminderKind.END).contains("Not proof"),
        )
        assertTrue(
            WearReminderText.title(WearLanguage.EN, WearReminderKind.SOON, sample = true)
                .startsWith("Sample data"),
        )
    }

    @Test
    fun wearBoundaryRejectsOversizedSummaryWrongPathAndOversizedPlan() {
        val validPlan = plan()
        assertTrue(isExactWearPath(WEAR_DATA_PATH))
        assertFalse(isExactWearPath("/azarakhsh/summary/extra"))
        assertFalse(isExactWearPath("/azarakhsh/summary2"))
        assertFalse(isExactWearPath("/azarakhsh"))
        assertFalse(isExactWearPath(null))

        val atLimit = "a".repeat(WEAR_SUMMARY_LIMIT)
        val bounded = validateWearState(1_000L, atLimit, validPlan)
        assertNotNull(bounded)
        assertEquals(atLimit, bounded!!.summary)
        assertEquals("", validateWearState(1_000L, null, validPlan)?.summary)
        assertNull(validateWearState(0L, atLimit, validPlan))
        assertNull(validateWearState(-1L, atLimit, validPlan))
        assertNull(validateWearState(1_000L, atLimit + "b", validPlan))

        val oversizedTimes = LongArray(WearReminderPlan.LIMIT + 100) { 1_000L + it }
        val oversizedKinds = List(WearReminderPlan.LIMIT + 100) { WearReminderKind.SOON.code }
        assertNull(
            WearReminderPlan.fromPayload(
                version = 1,
                enabled = true,
                language = "EN",
                sample = false,
                times = oversizedTimes,
                kinds = oversizedKinds,
            ),
        )
    }

    @Test
    fun persistencePolicyNeverStoresSummaryAndRequiresWatchConsent() {
        val enabled = plan(listOf(reminder(5_000L)))
        // Before watch opt-in a newer payload is neither stored nor allowed to restore anything.
        assertNull(
            WearPersistencePolicy.apply(
                WearPersistedState(),
                consent = false,
                incoming = WatchState("Private villa", 100L, enabled),
            ),
        )
        assertEquals(
            WearPersistedState(100L, WearReminderPlan.DISABLED),
            WearPersistencePolicy.read(consent = false, timestamp = 100L, storedPlan = enabled),
        )
        assertEquals(
            WearPersistedState(),
            WearPersistencePolicy.read(consent = true, timestamp = 0L, storedPlan = enabled),
        )
        val consented = WearPersistencePolicy.read(true, 100L, enabled)
        assertEquals(WearPersistedState(100L, enabled), consented)

        // Equal and older payloads are replays: they cannot overwrite or restore the plan.
        assertNull(
            WearPersistencePolicy.apply(
                consented,
                consent = true,
                incoming = WatchState("Replay", 100L, WearReminderPlan.DISABLED),
            ),
        )
        assertNull(
            WearPersistencePolicy.apply(
                consented,
                consent = true,
                incoming = WatchState("Older", 90L, WearReminderPlan.DISABLED),
            ),
        )
        assertEquals(
            WearPersistedState(200L, enabled),
            WearPersistencePolicy.apply(
                consented,
                consent = true,
                incoming = WatchState("New", 200L, enabled),
            ),
        )
        assertEquals(
            WearPersistedState(200L, WearReminderPlan.DISABLED),
            WearPersistencePolicy.apply(
                consented,
                consent = true,
                incoming = WatchState("Phone off", 200L, WearReminderPlan.DISABLED),
            ),
        )

        // Phone deletion and revocation wipe the plan but preserve the ordering tombstone.
        val revoked = WearPersistencePolicy.revocation(consented)
        assertEquals(WearPersistedState(100L, WearReminderPlan.DISABLED), revoked)
        assertEquals(
            WearPersistedState(100L, WearReminderPlan.DISABLED),
            WearPersistencePolicy.cleared(consented),
        )
        assertEquals(WearPersistedState(), WearPersistencePolicy.revocation(WearPersistedState()))

        // Re-enabling consent restores the authoritative latest item including equal tombstone,
        // but never accepts an older payload or restores without consent.
        assertNull(
            WearPersistencePolicy.restoreLatestOnConsent(
                revoked,
                consent = false,
                latest = WatchState("Latest", 100L, enabled),
            ),
        )
        assertNull(
            WearPersistencePolicy.restoreLatestOnConsent(
                revoked,
                consent = true,
                latest = WatchState("Old", 90L, enabled),
            ),
        )
        assertEquals(
            WearPersistedState(100L, enabled),
            WearPersistencePolicy.restoreLatestOnConsent(
                revoked,
                consent = true,
                latest = WatchState("Latest", 100L, enabled),
            ),
        )
    }

    @Test
    fun displaySummaryRepopulatesAfterRestartButRejectsEqualAndOlderReplays() {
        val state100 = WatchState("Summary", 100L, plan())
        assertTrue(acceptWearDisplay(0L, 0L, state100))
        // Fresh process: memory is empty, so the persisted/loaded equal timestamp fills display.
        assertTrue(acceptWearDisplay(0L, 100L, state100))
        // Existing summary or cleared display is never overwritten by equal/older replays.
        assertFalse(acceptWearDisplay(100L, 100L, state100))
        assertFalse(acceptWearDisplay(100L, 100L, WatchState("Older", 99L, plan())))
        assertFalse(acceptWearDisplay(100L, 100L, WatchState("", 100L, plan())))
        assertFalse(acceptWearDisplay(0L, 100L, WatchState("Older", 99L, plan())))
        assertFalse(acceptWearDisplay(100L, 0L, WatchState("Older", 99L, plan())))
        assertTrue(acceptWearDisplay(100L, 100L, WatchState("Newer", 101L, plan())))
    }
}
