package io.github.sudosz.azarakhsh

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate

class ChargingLossTest {
    private val hour = 3_600_000L
    private val day0 = LocalDate(2026, 7, 11)
    private val day = dayStart(day0)
    private val until = day + 3 * 24 * hour
    private val windowStart = day + 18 * hour
    private val windowEnd = day + 20 * hour
    private val now = day + 19 * hour
    private val bill = "1234567890123"
    private val schedule =
        Schedule(1, now, day, until, listOf(Outage("window-id", windowStart, windowEnd)))

    private open class TestDevice : Platform {
        var data: String? = null
        override val canConnect = true

        override fun enabled() = true

        override fun read(): String? = data

        override fun save(value: String) {
            data = value
        }

        override fun schedule(alerts: List<Alert>) = Unit

        override fun requestNotifications() = Unit

        override fun test(title: String, body: String) = Unit
    }

    private class ObservingDevice : TestDevice() {
        override val chargingLossClueSupported = true
        var observations = 0

        override fun observePlugged(
            onPlugged: (Boolean) -> Unit,
            onReset: () -> Unit,
        ): (() -> Unit)? {
            observations++
            return { observations-- }
        }
    }

    private fun place(
        scheduleOverride: Schedule = schedule,
        status: SyncStatus = SyncStatus.FRESH,
        account: Account? = Account("SECRET-TOKEN", bill),
        historyEnabled: Boolean = true,
        chargingLossClue: Boolean = true,
        issue: FetchIssue? = null,
        name: String = "Home",
    ) =
        Place(
            Feed(scheduleOverride, status),
            account = account,
            name = name,
            issue = issue,
            historyEnabled = historyEnabled,
            chargingLossClue = chargingLossClue,
        )

    private fun state(
        places: List<Place>,
        demo: Boolean = false,
        offline: Boolean = false,
    ) = Household(language = Language.EN, places = places, demo = demo, offline = offline)

    private fun sample() = state(listOf(place()))

    @Test
    fun clueOnlyInActiveFreshWindowOfSelectedConnectedOptedInHome() {
        val window = assertNotNull(sample().activeChargingLossWindow(0, now))
        assertEquals(0, window.placeIndex)
        assertEquals(bill, window.billId)
        assertEquals(1, window.revision)
        assertEquals(windowStart, window.start)
        assertEquals(windowEnd, window.end)

        // Default off: neither history nor the separate clue option grants observation alone.
        assertNull(
            state(listOf(place(historyEnabled = false, chargingLossClue = false)))
                .activeChargingLossWindow(0, now),
        )
        assertNull(
            state(listOf(place(historyEnabled = true, chargingLossClue = false)))
                .activeChargingLossWindow(0, now),
        )
        assertFalse(Place(Feed()).chargingLossClue)
        assertNull(state(listOf(place(account = null))).activeChargingLossWindow(0, now))
        assertNull(state(listOf(place()), demo = true).activeChargingLossWindow(0, now))
        assertNull(state(listOf(place()), offline = true).activeChargingLossWindow(0, now))
        assertNull(state(listOf(place(issue = FetchIssue.SERVER))).activeChargingLossWindow(0, now))
        assertNull(sample().activeChargingLossWindow(-1, now))
        assertNull(sample().activeChargingLossWindow(1, now))

        // Half-open [start, end) boundaries.
        assertNull(sample().activeChargingLossWindow(0, windowStart - 1))
        assertNotNull(sample().activeChargingLossWindow(0, windowStart))
        assertNotNull(sample().activeChargingLossWindow(0, windowEnd - 1))
        assertNull(sample().activeChargingLossWindow(0, windowEnd))

        // Freshness, status, coverage and schedule validity.
        assertNull(
            state(listOf(place(status = SyncStatus.STALE))).activeChargingLossWindow(0, now),
        )
        assertNull(
            state(listOf(place(status = SyncStatus.UNKNOWN))).activeChargingLossWindow(0, now),
        )
        assertNull(
            state(listOf(place(scheduleOverride = schedule.copy(checkedAt = now - STALE_MS))))
                .activeChargingLossWindow(0, now),
        )
        assertNotNull(
            state(
                    listOf(
                        place(scheduleOverride = schedule.copy(checkedAt = now - STALE_MS + 1)),
                    ),
                )
                .activeChargingLossWindow(0, now),
        )
        assertNull(sample().activeChargingLossWindow(0, until))
        assertNull(
            state(listOf(place(scheduleOverride = schedule.copy(until = windowEnd - hour))))
                .activeChargingLossWindow(0, now),
        )
        val future =
            schedule.copy(
                outages = listOf(Outage("future", windowEnd + hour, windowEnd + 2 * hour)),
            )
        assertNull(state(listOf(place(scheduleOverride = future))).activeChargingLossWindow(0, now))
    }

    @Test
    fun activeWindowSelectionAtEdgesIsDeterministic() {
        val overlap =
            schedule.copy(
                outages =
                    listOf(
                        Outage("late", windowStart - hour, windowEnd),
                        Outage("early-b", windowStart - 2 * hour, windowEnd + hour),
                        Outage("early-a", windowStart - 2 * hour, windowEnd + hour),
                    ),
            )
        val selected =
            assertNotNull(
                state(listOf(place(scheduleOverride = overlap))).activeChargingLossWindow(0, now),
            )
        assertEquals(windowStart - 2 * hour, selected.start)
        assertEquals(windowEnd + hour, selected.end)
        assertEquals(1, selected.revision)
    }

    @Test
    fun pluggedSignalRequiresKnownExtraAndTreatsAnyPlugAsPlugged() {
        assertNull(pluggedFromExtra(-1))
        assertNull(pluggedFromExtra(Int.MIN_VALUE))
        assertFalse(assertNotNull(pluggedFromExtra(0)))
        // AC, USB, wireless and dock values all mean plugged, so charging pauses remain plugged.
        for (plugged in listOf(1, 2, 4, 8)) {
            assertTrue(assertNotNull(pluggedFromExtra(plugged)))
        }
    }

    @Test
    fun initialAndRepeatedSignalsNeverTriggerOnlyPluggedToUnpluggedDoes() {
        val window = assertNotNull(sample().activeChargingLossWindow(0, now))

        // Initial unplugged reading is only a baseline.
        var clue = ChargingLossState().onPluggedSignal(window, false)
        assertFalse(clue.clueVisible)
        assertEquals(false, clue.lastPlugged)
        clue = clue.onPluggedSignal(window, false)
        assertFalse(clue.clueVisible)

        // Plugged and repeated/reconfirmed plugged pauses are baselines, never triggers.
        clue = clue.onPluggedSignal(window, true)
        assertFalse(clue.clueVisible)
        assertEquals(true, clue.lastPlugged)
        clue = clue.onPluggedSignal(window, true)
        assertFalse(clue.clueVisible)

        // Actual plugged -> unplugged transition while active shows the clue.
        clue = clue.onPluggedSignal(window, false)
        assertTrue(clue.clueVisible)
        assertEquals(false, clue.lastPlugged)

        // Signals without an eligible active window never trigger or retain baselines.
        val inactive = ChargingLossState().onPluggedSignal(null, true).onPluggedSignal(null, false)
        assertFalse(inactive.clueVisible)
        assertNull(inactive.window)
        assertNull(inactive.lastPlugged)
    }

    @Test
    fun repeatTransitionsDoNotDuplicateAndDismissStaysForWindowContext() {
        val window = assertNotNull(sample().activeChargingLossWindow(0, now))
        var clue = ChargingLossState().onPluggedSignal(window, true).onPluggedSignal(window, false)
        assertTrue(clue.clueVisible)

        val repeatedUnplugged = clue.onPluggedSignal(window, false)
        assertEquals(clue, repeatedUnplugged)
        clue = clue.onPluggedSignal(window, true)
        assertTrue(clue.clueVisible)
        clue = clue.onPluggedSignal(window, false)
        assertTrue(clue.clueVisible)

        val dismissed = clue.dismissChargingLossClue()
        assertFalse(dismissed.clueVisible)
        assertTrue(dismissed.dismissed)
        val afterDismiss = dismissed.onPluggedSignal(window, true).onPluggedSignal(window, false)
        assertFalse(afterDismiss.clueVisible)
        assertTrue(afterDismiss.dismissed)

        val idle = ChargingLossState(window = window)
        assertEquals(idle, idle.dismissChargingLossClue())

        // A new revision is a new context and requires a fresh observed transition.
        val nextRevision = window.copy(revision = 2)
        var revised = afterDismiss.onPluggedSignal(nextRevision, false)
        assertFalse(revised.clueVisible)
        assertFalse(revised.dismissed)
        revised = revised.onPluggedSignal(nextRevision, true).onPluggedSignal(nextRevision, false)
        assertTrue(revised.clueVisible)
    }

    @Test
    fun selectionBackgroundOptOutRevisionAndStaleResetWithoutCarryover() {
        val first = place()
        val second = place(account = Account("OTHER-TOKEN", "9999999999999"), name = "Other")
        val both = state(listOf(first, second))
        val window0 = assertNotNull(both.activeChargingLossWindow(0, now))
        val window1 = assertNotNull(both.activeChargingLossWindow(1, now))
        assertNotEquals(window0, window1)
        assertEquals(0, window0.placeIndex)
        assertEquals(1, window1.placeIndex)

        var clue =
            ChargingLossState().onPluggedSignal(window0, true).onPluggedSignal(window0, false)
        assertTrue(clue.clueVisible)

        // Cross-home selection resets clue and baseline; next unplugged is initial only.
        var other = clue.onPluggedSignal(window1, false)
        assertFalse(other.clueVisible)
        assertEquals(window1, other.window)
        assertFalse(other.dismissed)
        other = other.onPluggedSignal(window1, true).onPluggedSignal(window1, false)
        assertTrue(other.clueVisible)

        // Background/pause reset clears clue and baseline; resume needs a new transition.
        val reset = other.resetChargingLoss(window1)
        assertFalse(reset.clueVisible)
        assertNull(reset.lastPlugged)
        assertFalse(reset.dismissed)
        assertNull(other.resetChargingLoss().window)
        var resumed = reset.onPluggedSignal(window1, false)
        assertFalse(resumed.clueVisible)
        resumed = resumed.onPluggedSignal(window1, true).onPluggedSignal(window1, false)
        assertTrue(resumed.clueVisible)

        // Opt-out removes eligibility; sync(null) clears clue, baseline and dismissal.
        val optedOut = state(listOf(first.copy(historyEnabled = false), second))
        assertNull(optedOut.activeChargingLossWindow(0, now))
        var hidden = resumed.syncChargingLossWindow(null)
        assertFalse(hidden.clueVisible)
        assertNull(hidden.window)
        assertNull(hidden.lastPlugged)
        assertFalse(hidden.dismissed)
        var reenabled = hidden.onPluggedSignal(window0, false)
        assertFalse(reenabled.clueVisible)
        reenabled = reenabled.onPluggedSignal(window0, true).onPluggedSignal(window0, false)
        assertTrue(reenabled.clueVisible)

        // Stale schedule removes eligibility; returning fresh cannot carry the clue.
        val stale = state(listOf(place(status = SyncStatus.STALE), second))
        assertNull(stale.activeChargingLossWindow(0, now))
        val staleSynced = reenabled.syncChargingLossWindow(null)
        assertFalse(staleSynced.clueVisible)
        var freshAgain = staleSynced.onPluggedSignal(window0, false)
        assertFalse(freshAgain.clueVisible)
        freshAgain = freshAgain.onPluggedSignal(window0, true).onPluggedSignal(window0, false)
        assertTrue(freshAgain.clueVisible)

        // Schedule revision changes context; previous clue/baseline cannot carry over.
        val revisedWindow = window0.copy(revision = 2)
        var afterRevision = freshAgain.onPluggedSignal(revisedWindow, false)
        assertFalse(afterRevision.clueVisible)
        afterRevision =
            afterRevision.onPluggedSignal(revisedWindow, true).onPluggedSignal(revisedWindow, false)
        assertTrue(afterRevision.clueVisible)
    }

    @Test
    fun historyAloneNeverObservesAndClueRequiresSeparateOptIn() {
        val historyOnly = state(listOf(place(historyEnabled = true, chargingLossClue = false)))
        assertNull(historyOnly.activeChargingLossWindow(0, now))
        val device = ObservingDevice()
        assertNull(device.watchChargingLossClue(historyOnly, 0, now, {}, {}))
        assertEquals(0, device.observations)
        var clue = ChargingLossState().onPluggedSignal(historyOnly, 0, now, true)
        clue = clue.onPluggedSignal(historyOnly, 0, now, false)
        assertFalse(clue.clueVisible)
        assertNull(clue.window)
        assertNull(clue.lastPlugged)

        val optedIn = historyOnly.withChargingLossClue(0, true)
        assertTrue(optedIn.places[0].chargingLossClue)
        assertTrue(optedIn.places[0].historyEnabled)
        val close = device.watchChargingLossClue(optedIn, 0, now, {}, {})
        assertNotNull(close)
        assertEquals(1, device.observations)
        close?.invoke()
        assertEquals(0, device.observations)

        // Unsupported platforms and stale/opted-out homes never register an observer.
        assertNull(TestDevice().watchChargingLossClue(optedIn, 0, now, {}, {}))
        val stale = state(listOf(place(status = SyncStatus.STALE, chargingLossClue = true)))
        assertNull(device.watchChargingLossClue(stale, 0, now, {}, {}))
        assertNull(device.watchChargingLossClue(historyOnly, 0, now, {}, {}))
        assertEquals(0, device.observations)
    }

    @Test
    fun clueOptInPersistsPerHomeAndResetsOnDisableAndExpiry() = runTest {
        val first = place(historyEnabled = true, chargingLossClue = false)
        val second =
            place(
                account = Account("OTHER-TOKEN", "9999999999999"),
                name = "Other",
                historyEnabled = true,
                chargingLossClue = false,
            )
        val initial = state(listOf(first, second))
        val historyOffOnly = state(listOf(place(historyEnabled = false, chargingLossClue = false)))
        assertEquals(historyOffOnly, historyOffOnly.withChargingLossClue(0, true))
        val firstOn = initial.withChargingLossClue(0, true)
        assertTrue(firstOn.places[0].chargingLossClue)
        assertFalse(firstOn.places[1].chargingLossClue)
        val bothOn = firstOn.withChargingLossClue(1, true)
        assertTrue(bothOn.places[1].chargingLossClue)
        assertTrue(bothOn.places[0].chargingLossClue)

        val device = TestDevice()
        save(device, bothOn)
        val restored = load(device)
        assertTrue(restored.places[0].historyEnabled)
        assertTrue(restored.places[0].chargingLossClue)
        assertTrue(restored.places[1].chargingLossClue)
        val legacy = TestDevice().apply { data = """{"language":"EN","places":[{"feed":{}}]}""" }
        assertFalse(load(legacy).places.single().chargingLossClue)

        // Disabling history resets the clue option for that home only.
        val historyOff = bothOn.withOutageHistoryEnabled(0, false)
        assertFalse(historyOff.places[0].historyEnabled)
        assertFalse(historyOff.places[0].chargingLossClue)
        assertTrue(historyOff.places[1].chargingLossClue)

        // Disabling the clue directly leaves manual history enabled and isolated.
        val clueOff = bothOn.withChargingLossClue(0, false)
        assertFalse(clueOff.places[0].chargingLossClue)
        assertTrue(clueOff.places[0].historyEnabled)
        assertTrue(clueOff.places[1].chargingLossClue)

        // Session expiry wipes history and resets the clue option without touching other homes.
        val entry = OutageHistoryEntry(windowStart, windowEnd, ObservedOutageStatus.OUTAGE, now)
        val withEntry =
            bothOn.copy(
                places =
                    bothOn.places.mapIndexed { i, p ->
                        if (i == 0) p.copy(history = listOf(entry)) else p
                    },
            )
        val expiredDevice = TestDevice()
        save(expiredDevice, withEntry)
        syncWithFetcher(expiredDevice, clock = { now + 60_000L }) { account, _ ->
            if (account.bill == bill) {
                FetchResult(Update.Expired, FetchIssue.SESSION)
            } else {
                FetchResult(Update.Snapshot(schedule))
            }
        }
        val expired = load(expiredDevice)
        assertNull(expired.places[0].account)
        assertFalse(expired.places[0].historyEnabled)
        assertTrue(expired.places[0].history.isEmpty())
        assertFalse(expired.places[0].chargingLossClue)
        assertTrue(expired.places[1].historyEnabled)
        assertTrue(expired.places[1].chargingLossClue)
    }

    @Test
    fun disableAndReenableClueStartsFreshWithNoCarryover() {
        val entry = OutageHistoryEntry(windowStart, windowEnd, ObservedOutageStatus.OUTAGE, now)
        val household = state(listOf(place().copy(history = listOf(entry))))
        val window = assertNotNull(household.activeChargingLossWindow(0, now))
        var clue = ChargingLossState().onPluggedSignal(window, true).onPluggedSignal(window, false)
        assertTrue(clue.clueVisible)

        val disabled = household.withChargingLossClue(0, false)
        assertFalse(disabled.places[0].chargingLossClue)
        assertTrue(disabled.places[0].historyEnabled)
        assertEquals(listOf(entry), disabled.places[0].history)
        assertNull(disabled.activeChargingLossWindow(0, now))
        clue = clue.onPluggedSignal(disabled, 0, now, false)
        assertFalse(clue.clueVisible)
        assertNull(clue.window)
        assertNull(clue.lastPlugged)
        assertFalse(clue.dismissed)

        // Re-enabling requires a fresh plugged -> unplugged transition; old state cannot carry.
        val reenabled = disabled.withChargingLossClue(0, true)
        assertTrue(reenabled.places[0].chargingLossClue)
        var fresh = clue.onPluggedSignal(reenabled, 0, now, false)
        assertFalse(fresh.clueVisible)
        fresh =
            fresh.onPluggedSignal(reenabled, 0, now, true).onPluggedSignal(reenabled, 0, now, false)
        assertTrue(fresh.clueVisible)

        // History opt-out also wipes the clue option and clears any active state.
        val historyOff = reenabled.withOutageHistoryEnabled(0, false)
        assertFalse(historyOff.places[0].chargingLossClue)
        val historyOn = historyOff.withOutageHistoryEnabled(0, true)
        assertFalse(historyOn.places[0].chargingLossClue)
        val afterHistory =
            fresh.onPluggedSignal(historyOn, 0, now, true).onPluggedSignal(historyOn, 0, now, false)
        assertFalse(afterHistory.clueVisible)
        assertNull(afterHistory.window)
        assertNull(afterHistory.lastPlugged)
    }

    @Test
    fun lateSignalRechecksTimeAndRejectsEndedOrStaleWindows() {
        val active = state(listOf(place()))
        val baseline = ChargingLossState().onPluggedSignal(active, 0, now, true)
        assertFalse(baseline.clueVisible)
        assertEquals(windowStart, baseline.window?.start)
        assertEquals(true, baseline.lastPlugged)

        // Signal arrives exactly at window end between screen ticks: no clue, state cleared.
        val ended = baseline.onPluggedSignal(active, 0, windowEnd, false)
        assertFalse(ended.clueVisible)
        assertNull(ended.window)
        assertNull(ended.lastPlugged)

        // Stale schedule between ticks: window times still span now, but freshness has expired.
        val longStart = day + 18 * hour
        val longEnd = day + 23 * hour
        val longSchedule = Schedule(1, now, day, until, listOf(Outage("long", longStart, longEnd)))
        val longHousehold = state(listOf(place(scheduleOverride = longSchedule)))
        val longBaseline = ChargingLossState().onPluggedSignal(longHousehold, 0, now, true)
        assertFalse(longBaseline.clueVisible)
        val staleAt = now + STALE_MS
        assertNull(longHousehold.activeChargingLossWindow(0, staleAt))
        val lateStale = longBaseline.onPluggedSignal(longHousehold, 0, staleAt, false)
        assertFalse(lateStale.clueVisible)
        assertNull(lateStale.window)
        assertNull(lateStale.lastPlugged)

        // One millisecond before the stale limit, the transition still raises the clue.
        val justInTime = longBaseline.onPluggedSignal(longHousehold, 0, staleAt - 1, false)
        assertTrue(justInTime.clueVisible)
        assertEquals(longStart, justInTime.window?.start)

        // A superseded revision cannot reuse the old baseline.
        val revised = state(listOf(place(scheduleOverride = longSchedule.copy(revision = 2))))
        val afterRevision = longBaseline.onPluggedSignal(revised, 0, now, false)
        assertFalse(afterRevision.clueVisible)
        assertFalse(afterRevision.lastPlugged == true)
    }

    @Test
    fun clueCopyIsLocalizedAndNeverClaimsPowerLoss() {
        val prompts = Language.entries.associateWith { Words(it).outageHistoryCluePrompt }
        val enables = Language.entries.associateWith { Words(it).outageHistoryClueEnable }
        Language.entries.forEach { language ->
            val w = Words(language)
            listOf(
                    w.outageHistoryClueEnable,
                    w.outageHistoryClueNote,
                    w.outageHistoryCluePrompt,
                    w.outageHistoryClueDismiss,
                )
                .forEach { assertTrue(it.isNotBlank(), "$language: $it") }
        }
        assertEquals(3, prompts.values.toSet().size)
        assertEquals(3, enables.values.toSet().size)
        val en = Words(Language.EN)
        assertTrue(en.outageHistoryCluePrompt.contains("may have been unplugged"))
        assertTrue(en.outageHistoryCluePrompt.contains("not proof that power went out"))
        assertTrue(en.outageHistoryClueNote.contains("this clue is enabled"))
        assertFalse(en.outageHistoryCluePrompt.contains("power is out"))
        assertFalse(en.outageHistoryCluePrompt.contains("Power outage detected"))
        assertTrue(Words(Language.FA).outageHistoryClueNote.contains("این نشانه فعال است"))
        assertTrue(Words(Language.TR).outageHistoryCluePrompt.contains("kanıtı değildir"))
        assertNotEquals(
            en.outageHistoryCluePrompt,
            Words(Language.FA).outageHistoryCluePrompt,
        )
        assertNotEquals(
            en.outageHistoryCluePrompt,
            Words(Language.TR).outageHistoryCluePrompt,
        )
    }

    @Test
    fun platformDefaultsKeepClueDisabledAndNeverObserve() {
        val device = TestDevice()
        assertFalse(device.chargingLossClueSupported)
        var signals = 0
        var resets = 0
        assertNull(device.observePlugged({ signals++ }, { resets++ }))
        assertEquals(0, signals)
        assertEquals(0, resets)
    }
}
