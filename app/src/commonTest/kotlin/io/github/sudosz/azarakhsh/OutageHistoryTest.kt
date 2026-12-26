package io.github.sudosz.azarakhsh

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

class OutageHistoryTest {
    private val hour = 3_600_000L
    private val minute = 60_000L
    private val day0 = LocalDate(2026, 7, 11)
    private val startOfDay = dayStart(day0)
    private val until = startOfDay + 3 * 24 * hour
    private val windowStart = startOfDay + 18 * hour
    private val windowEnd = startOfDay + 20 * hour
    private val now = startOfDay + 19 * hour
    private val token = "SECRET-TOKEN-123"
    private val bill = "1234567890123"

    private class Device(initial: String? = null) : Platform {
        var data: String? = initial
        var alerts = emptyList<Alert>()
        override val canConnect = true
        override val outageHistorySupported = true
        override val telegramSendSupported = true

        override fun enabled() = true

        override fun read() = data

        override fun save(value: String) {
            data = value
        }

        override fun schedule(alerts: List<Alert>) {
            this.alerts = alerts
        }

        override fun requestNotifications() = Unit

        override fun test(title: String, body: String) = Unit
    }

    private fun place(
        outages: List<Outage>,
        name: String = "Private villa",
        account: Account? = Account(token, bill),
        historyEnabled: Boolean = false,
        history: List<OutageHistoryEntry> = emptyList(),
    ) =
        Place(
            feed = Feed(Schedule(1, now, startOfDay, until, outages), SyncStatus.FRESH),
            name = name,
            account = account,
            historyEnabled = historyEnabled,
            history = history,
        )

    private fun state(
        places: List<Place>,
        demo: Boolean = false,
        offline: Boolean = false,
        language: Language = Language.EN,
    ) = Household(language = language, places = places, demo = demo, offline = offline)

    private fun sample() =
        state(listOf(place(listOf(Outage("private-window-id", windowStart, windowEnd)))))

    @Test
    fun historyOptInIsPerHomeAndNeverInferredFromSchedule() {
        val first = place(listOf(Outage("a", windowStart, windowEnd)))
        val second =
            place(
                listOf(Outage("b", windowStart, windowEnd)),
                name = "Other home",
                account = Account("OTHER-TOKEN", "9999999999999"),
            )
        val initial = state(listOf(first, second))
        assertFalse(initial.places[0].historyEnabled)
        assertFalse(initial.places[1].historyEnabled)
        assertTrue(initial.places[0].history.isEmpty())
        assertTrue(initial.places[1].history.isEmpty())
        assertNotNull(initial.places[0].feed.schedule)
        assertEquals(1, initial.places[0].reportableOutageWindows(now).size)

        // Even with reportable schedule windows, nothing is recorded until the user
        // enables/reports.
        val rejected =
            initial.recordObservedOutage(
                0,
                windowStart,
                windowEnd,
                ObservedOutageStatus.OUTAGE,
                now,
            )
        assertEquals(initial, rejected)
        assertTrue(initial.places[0].history.isEmpty())

        val enabled = initial.withOutageHistoryEnabled(0, true)
        assertTrue(enabled.places[0].historyEnabled)
        assertFalse(enabled.places[1].historyEnabled)
        assertTrue(enabled.places[0].history.isEmpty())
        assertTrue(enabled.places[1].history.isEmpty())

        val recorded =
            enabled.recordObservedOutage(
                0,
                windowStart,
                windowEnd,
                ObservedOutageStatus.OUTAGE,
                now,
            )
        assertEquals(1, recorded.places[0].history.size)
        assertTrue(recorded.places[1].history.isEmpty())

        val secondEnabled = recorded.withOutageHistoryEnabled(1, true)
        assertTrue(secondEnabled.places[1].historyEnabled)
        assertTrue(secondEnabled.places[1].history.isEmpty())
        assertEquals(recorded.places[0].history, secondEnabled.places[0].history)

        val optedOut = secondEnabled.withOutageHistoryEnabled(0, false)
        assertFalse(optedOut.places[0].historyEnabled)
        assertTrue(optedOut.places[0].history.isEmpty())
        assertTrue(optedOut.places[1].historyEnabled)
    }

    @Test
    fun historyRequiresConnectedHomeAndIgnoresInvalidOrUnavailableTargets() {
        val connected = sample().withOutageHistoryEnabled(0, true)
        val disconnected = state(listOf(place(emptyList(), account = null)))
        assertEquals(disconnected, disconnected.withOutageHistoryEnabled(0, true))
        val demo = state(listOf(place(emptyList())), demo = true)
        assertEquals(demo, demo.withOutageHistoryEnabled(0, true))
        val offline = state(listOf(place(emptyList())), offline = true)
        assertEquals(offline, offline.withOutageHistoryEnabled(0, true))
        assertEquals(connected, connected.withOutageHistoryEnabled(-1, true))
        assertEquals(connected, connected.withOutageHistoryEnabled(1, true))

        val noAccount = connected.copy(places = listOf(connected.places[0].copy(account = null)))
        assertEquals(
            noAccount,
            noAccount.recordObservedOutage(
                0,
                windowStart,
                windowEnd,
                ObservedOutageStatus.OUTAGE,
                now,
            ),
        )
        val demoAttempt =
            connected
                .copy(demo = true)
                .recordObservedOutage(
                    0,
                    windowStart,
                    windowEnd,
                    ObservedOutageStatus.OUTAGE,
                    now,
                )
        assertTrue(demoAttempt.places[0].history.isEmpty())
        val offlineAttempt =
            connected
                .copy(offline = true)
                .recordObservedOutage(
                    0,
                    windowStart,
                    windowEnd,
                    ObservedOutageStatus.OUTAGE,
                    now,
                )
        assertTrue(offlineAttempt.places[0].history.isEmpty())
    }

    @Test
    fun eligibilityCoversOngoingAndBoundedGraceOnly() {
        val outage = Outage("id", windowStart, windowEnd)
        assertFalse(outage.isReportableAt(windowStart - 1))
        assertTrue(outage.isReportableAt(windowStart))
        assertTrue(outage.isReportableAt(windowStart + 1))
        assertTrue(outage.isReportableAt(windowEnd - 1))
        assertTrue(outage.isReportableAt(windowEnd))
        assertTrue(outage.isReportableAt(windowEnd + OUTAGE_HISTORY_GRACE_MS - 1))
        assertFalse(outage.isReportableAt(windowEnd + OUTAGE_HISTORY_GRACE_MS))
        assertFalse(outage.isReportableAt(windowEnd + OUTAGE_HISTORY_GRACE_MS + 1))

        val enabled = sample().withOutageHistoryEnabled(0, true)
        fun attempt(at: Long) =
            enabled.recordObservedOutage(
                0,
                windowStart,
                windowEnd,
                ObservedOutageStatus.OUTAGE,
                at,
            )

        assertEquals(enabled, attempt(windowStart - 1))
        assertTrue(enabled.places[0].reportableOutageWindows(windowStart - 1).isEmpty())
        for (at in
            listOf(
                windowStart,
                windowEnd - 1,
                windowEnd,
                windowEnd + OUTAGE_HISTORY_GRACE_MS - 1,
            )) {
            val result = attempt(at)
            assertEquals(1, result.places[0].history.size, "at $at")
            assertEquals(at, result.places[0].history.single().recordedAt)
        }
        assertEquals(enabled, attempt(windowEnd + OUTAGE_HISTORY_GRACE_MS))
        assertTrue(
            enabled.places[0]
                .reportableOutageWindows(windowEnd + OUTAGE_HISTORY_GRACE_MS)
                .isEmpty(),
        )
        assertTrue(enabled.places[0].reportableOutageWindows(windowStart - 1).isEmpty())

        assertFalse(Outage("invalid", windowStart, windowStart).isReportableAt(windowStart))
        assertFalse(Outage("invalid", windowEnd, windowStart).isReportableAt(now))
    }

    @Test
    fun recordsCorrectsDeletesAndRestrictsCorrectionsToReportableWindows() {
        val duplicate =
            place(
                listOf(
                    Outage("provider-a", windowStart, windowEnd),
                    Outage("provider-b", windowStart, windowEnd),
                ),
            )
        val enabled = state(listOf(duplicate)).withOutageHistoryEnabled(0, true)
        assertEquals(1, enabled.places[0].reportableOutageWindows(now).size)
        assertEquals(0, enabled.places[0].reportableOutageWindows(windowStart - 1).size)
        assertTrue(enabled.places[0].history.isEmpty())

        val reported =
            enabled.recordObservedOutage(
                0,
                windowStart,
                windowEnd,
                ObservedOutageStatus.OUTAGE,
                now,
            )
        val entry = reported.places[0].history.single()
        assertEquals(
            OutageHistoryEntry(windowStart, windowEnd, ObservedOutageStatus.OUTAGE, now),
            entry,
        )

        val correctedAt = now + 10 * minute
        val corrected =
            reported.recordObservedOutage(
                0,
                windowStart,
                windowEnd,
                ObservedOutageStatus.NO_OUTAGE,
                correctedAt,
            )
        assertEquals(1, corrected.places[0].history.size)
        assertEquals(
            OutageHistoryEntry(windowStart, windowEnd, ObservedOutageStatus.NO_OUTAGE, correctedAt),
            corrected.places[0].history.single(),
        )

        // Unknown windows and windows outside the schedule are rejected without changing history.
        assertEquals(
            corrected,
            corrected.recordObservedOutage(
                0,
                windowStart + minute,
                windowEnd + minute,
                ObservedOutageStatus.OUTAGE,
                now,
            ),
        )
        val otherScheduleWindow =
            corrected.copy(
                places =
                    listOf(
                        corrected.places[0].copy(
                            feed =
                                Feed(
                                    Schedule(
                                        1,
                                        now,
                                        startOfDay,
                                        until,
                                        listOf(
                                            Outage("other", windowStart + hour, windowEnd + hour),
                                        ),
                                    ),
                                    SyncStatus.FRESH,
                                ),
                        ),
                    ),
            )
        assertEquals(
            otherScheduleWindow,
            otherScheduleWindow.recordObservedOutage(
                0,
                windowStart,
                windowEnd,
                ObservedOutageStatus.OUTAGE,
                now,
            ),
        )

        // After the grace period the saved result cannot be corrected but can still be deleted.
        val afterGrace = windowEnd + OUTAGE_HISTORY_GRACE_MS
        assertEquals(
            corrected,
            corrected.recordObservedOutage(
                0,
                windowStart,
                windowEnd,
                ObservedOutageStatus.OUTAGE,
                afterGrace,
            ),
        )
        val deleted = corrected.deleteObservedOutage(0, windowStart, windowEnd)
        assertTrue(deleted.places[0].history.isEmpty())
        assertEquals(deleted, deleted.deleteObservedOutage(0, windowStart, windowEnd))

        // Deletion works after the reporting grace period as well.
        assertEquals(
            reported.deleteObservedOutage(0, windowStart, windowEnd),
            reported.deleteObservedOutage(0, windowStart, windowEnd),
        )
        assertTrue(
            reported.deleteObservedOutage(0, windowStart, windowEnd).places[0].history.isEmpty(),
        )
        assertEquals(
            OutageHistoryEntry(windowStart, windowEnd, ObservedOutageStatus.OUTAGE, now),
            reported.places[0].history.single(),
        )
    }

    @Test
    fun deleteWorksRegardlessOfTimeAndInvalidIndexesAreNoOps() {
        val entry = OutageHistoryEntry(windowStart, windowEnd, ObservedOutageStatus.OUTAGE, now)
        val saved =
            state(listOf(place(emptyList(), historyEnabled = true, history = listOf(entry))))
        val deleted = saved.deleteObservedOutage(0, windowStart, windowEnd)
        assertTrue(deleted.places[0].history.isEmpty())
        assertEquals(saved, saved.deleteObservedOutage(-1, windowStart, windowEnd))
        assertEquals(saved, saved.deleteObservedOutage(1, windowStart, windowEnd))
        assertEquals(saved, saved.deleteObservedOutage(0, windowStart + 1, windowEnd))
        assertEquals(saved, saved.clearOutageHistory(-1))
        assertEquals(saved, saved.clearOutageHistory(1))
    }

    @Test
    fun historyIsBoundedSortedAndPersistsWithExistingStateStorage() {
        val oldEntries =
            (0 until OUTAGE_HISTORY_LIMIT).map { index ->
                OutageHistoryEntry(
                    startOfDay - (OUTAGE_HISTORY_LIMIT - index) * hour,
                    startOfDay - (OUTAGE_HISTORY_LIMIT - index) * hour + 30 * minute,
                    if (index % 2 == 0) ObservedOutageStatus.OUTAGE
                    else ObservedOutageStatus.NO_OUTAGE,
                    now - (OUTAGE_HISTORY_LIMIT - index) * minute,
                )
            }
        val filled =
            state(
                listOf(
                    place(
                        listOf(Outage("current", windowStart, windowEnd)),
                        historyEnabled = true,
                        history = oldEntries,
                    ),
                ),
            )
        val added =
            filled.recordObservedOutage(
                0,
                windowStart,
                windowEnd,
                ObservedOutageStatus.OUTAGE,
                now,
            )
        val history = added.places[0].history
        assertEquals(OUTAGE_HISTORY_LIMIT, history.size)
        assertEquals(oldEntries.first().start, oldEntries.minOf { it.start })
        assertTrue(history.none { it.start == oldEntries.first().start })
        assertEquals(history.map { it.start }.sorted(), history.map { it.start })
        assertEquals(
            OutageHistoryEntry(windowStart, windowEnd, ObservedOutageStatus.OUTAGE, now),
            history.last(),
        )
        assertEquals(history.size, history.distinctBy { it.start to it.end }.size)

        val device = Device()
        save(device, added)
        val restored = load(device)
        assertEquals(added.places[0].historyEnabled, restored.places[0].historyEnabled)
        assertEquals(history, restored.places[0].history)
        assertEquals(history, restored.places[0].history.takeLast(OUTAGE_HISTORY_LIMIT))

        val legacy = load(Device("""{"language":"EN","places":[{"feed":{}}]}"""))
        assertFalse(legacy.places.single().historyEnabled)
        assertTrue(legacy.places.single().history.isEmpty())
    }

    @Test
    fun historySurvivesScheduleRefreshAndReconnectButExpiresWithDisconnect() = runTest {
        val stored = sample().withOutageHistoryEnabled(0, true)
        val recorded =
            stored.recordObservedOutage(
                0,
                windowStart,
                windowEnd,
                ObservedOutageStatus.NO_OUTAGE,
                now,
            )
        val history = recorded.places[0].history
        val device = Device()
        save(device, recorded)

        val refreshed =
            Schedule(
                2,
                now + minute,
                startOfDay,
                until,
                listOf(
                    Outage("new-schedule-id", windowStart + 2 * hour, windowEnd + 2 * hour),
                ),
            )
        syncWithFetcher(device, clock = { now + minute }) { _, _ ->
            FetchResult(Update.Snapshot(refreshed))
        }
        val afterRefresh = load(device).places.single()
        assertEquals(SyncStatus.FRESH, afterRefresh.feed.status)
        assertEquals(refreshed, afterRefresh.feed.schedule)
        assertTrue(afterRefresh.historyEnabled)
        assertEquals(history, afterRefresh.history)
        assertEquals(recorded.places[0].account?.bill, afterRefresh.account?.bill)
        assertEquals(recorded.places[0].account?.token, afterRefresh.account?.token)

        val reconnected =
            load(device)
                .withHomes(
                    listOf(
                        Place(
                            Feed(),
                            account = Account("new-token", bill),
                            name = "Default",
                        ),
                    ),
                )
        assertEquals(history, reconnected.places.single().history)
        assertTrue(reconnected.places.single().historyEnabled)

        val expiredDevice = Device()
        save(expiredDevice, recorded)
        syncWithFetcher(expiredDevice, clock = { now + minute }) { _, _ ->
            FetchResult(Update.Expired, FetchIssue.SESSION)
        }
        val expired = load(expiredDevice).places.single()
        assertNull(expired.account)
        assertFalse(expired.historyEnabled)
        assertTrue(expired.history.isEmpty())
    }

    @Test
    fun recordsContainOnlyMinimalTimestampsStatusAndNeverProviderOrAccountData() {
        val duplicate =
            place(
                listOf(
                    Outage("provider-outage-id-1", windowStart, windowEnd),
                    Outage("provider-outage-id-2", windowStart, windowEnd),
                ),
            )
        val recorded =
            state(listOf(duplicate))
                .withOutageHistoryEnabled(0, true)
                .recordObservedOutage(
                    0,
                    windowStart,
                    windowEnd,
                    ObservedOutageStatus.OUTAGE,
                    now,
                )
        val entry = recorded.places[0].history.single()
        val json = Json.encodeToString(entry)
        val obj = assertNotNull(Json.parseToJsonElement(json) as? JsonObject)
        assertEquals(setOf("start", "end", "status", "recordedAt"), obj.keys)
        val secrets =
            listOf(
                token,
                bill,
                "Private villa",
                "provider-outage-id-1",
                "provider-outage-id-2",
                "saapa",
                "Barghe",
                "account",
                "billId",
                "token",
            )
        secrets.forEach { secret ->
            assertFalse(json.contains(secret), json)
            assertFalse(entry.toString().contains(secret), entry.toString())
        }

        // Saving the household keeps existing account storage, but history entries stay minimal.
        val device = Device()
        save(device, recorded)
        val saved = Json.parseToJsonElement(assertNotNull(device.data)).jsonObject
        val savedHistory =
            saved
                .getValue("places")
                .let { it as kotlinx.serialization.json.JsonArray }
                .first()
                .jsonObject
                .getValue("history")
                .let { it as kotlinx.serialization.json.JsonArray }
                .first()
                .jsonObject
        assertEquals(setOf("start", "end", "status", "recordedAt"), savedHistory.keys)
        assertFalse(savedHistory.toString().contains("provider-outage-id"))
        assertFalse(savedHistory.toString().contains(token))
        assertFalse(savedHistory.toString().contains(bill))
        assertFalse(savedHistory.toString().contains("Private villa"))
    }

    @Test
    fun historyDoesNotLeakToAlertsWearSharingCalendarOrTelegram() = runTest {
        val futureStart = startOfDay + 21 * hour
        val futureEnd = startOfDay + 22 * hour
        val basePlace =
            place(
                listOf(
                    Outage("reported-window", windowStart, windowEnd),
                    Outage("future-window", futureStart, futureEnd),
                ),
                historyEnabled = true,
            )
        val base = state(listOf(basePlace)).copy(notify = true, watchReminders = true)
        val recorded =
            base.recordObservedOutage(
                0,
                windowStart,
                windowEnd,
                ObservedOutageStatus.OUTAGE,
                now,
            )
        assertEquals(1, recorded.places[0].history.size)

        assertEquals(base.alerts(now), recorded.alerts(now))
        assertEquals(watchSummary(base, now), watchSummary(recorded, now))
        assertEquals(base.watchReminderPlan(now), recorded.watchReminderPlan(now))
        assertEquals(
            assertNotNull(base.familyShareSnapshot(0, now)),
            assertNotNull(recorded.familyShareSnapshot(0, now)),
        )
        assertEquals(
            assertNotNull(base.calendarSnapshot(0, now)),
            assertNotNull(recorded.calendarSnapshot(0, now)),
        )

        val share = assertNotNull(recorded.familyShareSnapshot(0, now))
        val calendar = assertNotNull(recorded.calendarSnapshot(0, now))
        val labels =
            listOf(
                Words(Language.EN).outageHistoryTitle,
                Words(Language.EN).outageHistoryOutage,
                Words(Language.EN).outageHistoryNoOutage,
                Words(Language.EN).outageHistoryReported,
            )
        labels.forEach { label ->
            assertFalse(share.text.contains(label), share.text)
            assertFalse(calendar.content.contains(label), calendar.content)
            assertFalse(watchSummary(recorded, now).contains(label))
        }

        val device = Device()
        save(device, recorded)
        val sentTexts = mutableListOf<String>()
        val transport =
            object : TelegramTransport {
                override suspend fun send(
                    token: String,
                    chatId: String,
                    text: String,
                ): TelegramSendResult {
                    sentTexts += text
                    return TelegramSendResult.SENT
                }
            }
        val outcome =
            sendTelegramSnapshot(
                device,
                transport,
                share,
                0,
                "123456:ABC_def-9",
                "12345",
                now,
            )
        assertEquals(TelegramSendOutcome.Sent, outcome)
        assertEquals(listOf(share.text), sentTexts)
        labels.forEach { label -> assertFalse(sentTexts.single().contains(label)) }
    }

    @Test
    fun optOutClearDisconnectAndRemovalWipeHistoryAndKeepOtherHomesIsolated() {
        val entry0 = OutageHistoryEntry(windowStart, windowEnd, ObservedOutageStatus.OUTAGE, now)
        val entry1 =
            OutageHistoryEntry(
                windowStart,
                windowEnd,
                ObservedOutageStatus.NO_OUTAGE,
                now + minute,
            )
        val first =
            place(
                listOf(Outage("first", windowStart, windowEnd)),
                historyEnabled = true,
                history = listOf(entry0),
            )
        val second =
            place(
                listOf(Outage("second", windowStart, windowEnd)),
                name = "Other home",
                account = Account("OTHER", "9999999999999"),
                historyEnabled = true,
                history = listOf(entry1),
            )
        val both = state(listOf(first, second))

        val clearedFirst = both.clearOutageHistory(0)
        assertTrue(clearedFirst.places[0].history.isEmpty())
        assertTrue(clearedFirst.places[0].historyEnabled)
        assertEquals(listOf(entry1), clearedFirst.places[1].history)

        val optedOut = both.withOutageHistoryEnabled(0, false)
        assertFalse(optedOut.places[0].historyEnabled)
        assertTrue(optedOut.places[0].history.isEmpty())
        assertEquals(listOf(entry1), optedOut.places[1].history)

        val removedFirst = both.removeHome(0)
        assertEquals(1, removedFirst.places.size)
        assertEquals("Other home", removedFirst.places.single().name)
        assertEquals(listOf(entry1), removedFirst.places.single().history)

        val wiped = both.reset()
        assertTrue(wiped.places.isEmpty())
        val device = Device()
        save(device, both)
        save(device, wiped)
        assertTrue(load(device).places.isEmpty())
        assertFalse(load(device).places.any { it.history.isNotEmpty() })
    }

    @Test
    fun withHomesPreservesAllPreferencesReportsAndPendingBehavior() {
        val oldEntry = OutageHistoryEntry(windowStart, windowEnd, ObservedOutageStatus.OUTAGE, now)
        val oldFeed = Feed(Schedule(1, now, startOfDay, until, emptyList()), SyncStatus.STALE)
        val old =
            Place(
                feed = oldFeed,
                offsets = setOf(15, 60),
                account = null,
                lastBackgroundSync = now - 2 * hour,
                name = "Dad",
                issue = FetchIssue.SERVER,
                billId = bill,
                quietStart = 22,
                quietEnd = 6,
                pausedUntil = now + 3 * hour,
                reminderStyle = ReminderStyle.VIBRATE,
                showCountdown = true,
                allowSnooze = true,
                remindAtEnd = true,
                eveningBriefing = true,
                detailedChangeNotices = true,
                batteryHint = true,
                historyEnabled = true,
                history = listOf(oldEntry),
                chargingLossClue = true,
            )
        val newFeed =
            Feed(
                Schedule(
                    2,
                    now,
                    startOfDay,
                    until,
                    listOf(Outage("fresh-window", windowStart, windowEnd)),
                ),
                SyncStatus.FRESH,
            )
        val pending =
            Place(
                Feed(),
                account = Account("pending-token", bill),
                name = "Pending title",
                issue = FetchIssue.PENDING,
            )
        val pendingState = Household(places = listOf(old), notify = true).withHomes(listOf(pending))
        assertTrue(pendingState.places.single() === old)

        val incoming =
            Place(
                feed = newFeed,
                account = Account("new-token", bill),
                name = "Incoming title",
                issue = null,
            )
        val updated = Household(places = listOf(old), notify = true).withHomes(listOf(incoming))
        val home = updated.places.single()
        assertEquals(newFeed, home.feed)
        assertEquals("new-token", home.account?.token)
        assertEquals(bill, home.account?.bill)
        assertNull(home.issue)
        assertEquals(bill, home.billId)
        assertEquals("Dad", home.name)
        assertEquals(setOf(15, 60), home.offsets)
        assertEquals(now - 2 * hour, home.lastBackgroundSync)
        assertEquals(22, home.quietStart)
        assertEquals(6, home.quietEnd)
        assertEquals(now + 3 * hour, home.pausedUntil)
        assertEquals(ReminderStyle.VIBRATE, home.reminderStyle)
        assertTrue(home.showCountdown)
        assertTrue(home.allowSnooze)
        assertTrue(home.remindAtEnd)
        assertTrue(home.eveningBriefing)
        assertTrue(home.detailedChangeNotices)
        assertTrue(home.batteryHint)
        assertTrue(home.historyEnabled)
        assertEquals(listOf(oldEntry), home.history)
        assertTrue(home.chargingLossClue)
        assertTrue(updated.notify)

        val unnamed =
            old.copy(name = "", account = Account("old-token", bill), issue = FetchIssue.NETWORK)
        val renamed =
            Household(places = listOf(unnamed)).withHomes(listOf(incoming)).places.single()
        assertEquals("Incoming title", renamed.name)
        assertNull(renamed.issue)
        assertEquals(listOf(oldEntry), renamed.history)
        assertTrue(renamed.historyEnabled)
        assertTrue(renamed.chargingLossClue)
    }

    @Test
    fun disablingNonEmptyHistoryRequiresConfirmationAndCancelKeepsState() {
        val entry = OutageHistoryEntry(windowStart, windowEnd, ObservedOutageStatus.OUTAGE, now)
        val nonEmpty =
            state(listOf(place(emptyList(), historyEnabled = true, history = listOf(entry))))
        assertTrue(nonEmpty.outageHistoryDisableNeedsConfirmation(0, false))
        assertFalse(nonEmpty.outageHistoryDisableNeedsConfirmation(0, true))
        assertFalse(nonEmpty.outageHistoryDisableNeedsConfirmation(-1, false))
        assertFalse(nonEmpty.outageHistoryDisableNeedsConfirmation(1, false))

        val empty = state(listOf(place(emptyList(), historyEnabled = true)))
        assertFalse(empty.outageHistoryDisableNeedsConfirmation(0, false))
        val disabled = state(listOf(place(emptyList())))
        assertFalse(disabled.outageHistoryDisableNeedsConfirmation(0, false))

        // Cancelling the destructive prompt performs no update; confirming wipes both flag and
        // list.
        val kept = nonEmpty
        assertTrue(kept.places[0].historyEnabled)
        assertEquals(listOf(entry), kept.places[0].history)
        val confirmed = nonEmpty.withOutageHistoryEnabled(0, false)
        assertFalse(confirmed.places[0].historyEnabled)
        assertTrue(confirmed.places[0].history.isEmpty())
    }

    @Test
    fun localizesHistoryControlsAndStatusesForAllLanguages() {
        val values =
            Language.entries.associateWith { language ->
                val w = Words(language)
                listOf(
                    w.outageHistoryTitle,
                    w.outageHistoryNote,
                    w.outageHistoryEnable,
                    w.outageHistoryWindows,
                    w.outageHistoryNone,
                    w.outageHistoryOutage,
                    w.outageHistoryNoOutage,
                    w.outageHistoryReported,
                    w.outageHistorySaved,
                    w.outageHistoryClear,
                    w.outageHistoryClearTitle,
                    w.outageHistoryClearText,
                    w.outageHistoryDisableTitle,
                    w.outageHistoryDisableText,
                    w.outageHistoryDisableConfirm,
                )
            }
        for ((language, strings) in values) {
            strings.forEach { assertTrue(it.isNotBlank(), "$language: $it") }
            val w = Words(language)
            assertEquals(w.outageHistoryOutage, w.outageHistoryStatus(ObservedOutageStatus.OUTAGE))
            assertEquals(
                w.outageHistoryNoOutage,
                w.outageHistoryStatus(ObservedOutageStatus.NO_OUTAGE),
            )
        }
        assertEquals(
            "Outage history · Home",
            Words(Language.EN).outageHistoryTitle.replace("{0}", "Home"),
        )
        assertTrue(Words(Language.FA).outageHistoryTitle.contains("{0}"))
        assertTrue(Words(Language.TR).outageHistoryReported.contains("{0}"))
        assertFalse(
            Words(Language.FA).outageHistoryOutage == Words(Language.EN).outageHistoryOutage,
        )
        assertFalse(Words(Language.TR).outageHistoryNote == Words(Language.EN).outageHistoryNote)
        assertTrue(Words(Language.EN).outageHistoryNote.contains("session expiry"))
        assertTrue(Words(Language.FA).outageHistoryNote.contains("انقضای نشست"))
        assertTrue(Words(Language.TR).outageHistoryNote.contains("oturum süresinin dolması"))
        assertFalse(
            Words(Language.EN).outageHistoryDisableTitle ==
                Words(Language.EN).outageHistoryClearTitle,
        )
        assertFalse(
            Words(Language.EN).outageHistoryDisableConfirm == Words(Language.EN).outageHistoryClear,
        )
    }
}
