package io.github.sudosz.azarakhsh

import kotlin.test.*
import kotlinx.datetime.LocalDate
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

class WindowCountdownTest {
    private class Device(var data: String? = null) : Platform {
        override val canConnect = true

        override fun read() = data

        override fun save(value: String) {
            data = value
        }

        override fun schedule(alerts: List<Alert>) = Unit

        override fun enabled() = true

        override fun requestNotifications() = Unit

        override fun test(title: String, body: String) = Unit
    }

    private val hour = 3_600_000L
    private val minute = 60_000L
    private val day = dayStart(LocalDate(2026, 7, 11))
    private val nextDay = dayStart(LocalDate(2026, 7, 12))
    private val base = day + 17 * hour
    private val preStart = day + 17 * hour + 30 * minute
    private val start = day + 18 * hour
    private val end = day + 19 * hour
    private val outage = Outage("home", start, end)
    private val schedule = Schedule(1, base, day, nextDay, listOf(outage))

    private fun place(
        offsets: Set<Int> = setOf(30, 0),
        windowCountdown: Boolean = true,
        countdown: Boolean = false,
        style: ReminderStyle = ReminderStyle.NORMAL,
        name: String = "Home",
        outageId: String = outage.id,
        feed: Feed =
            Feed(
                if (outageId == outage.id) schedule
                else schedule.copy(outages = listOf(Outage(outageId, start, end))),
                SyncStatus.FRESH,
            ),
        issue: FetchIssue? = null,
        account: Account? = null,
        remindAtEnd: Boolean = false,
        eveningBriefing: Boolean = false,
        quietStart: Int? = null,
        quietEnd: Int? = null,
        pausedUntil: Long? = null,
    ) =
        Place(
            feed,
            offsets = offsets,
            account = account,
            name = name,
            issue = issue,
            quietStart = quietStart,
            quietEnd = quietEnd,
            pausedUntil = pausedUntil,
            reminderStyle = style,
            showCountdown = countdown,
            showWindowCountdown = windowCountdown,
            remindAtEnd = remindAtEnd,
            eveningBriefing = eveningBriefing,
        )

    private fun household(
        place: Place = place(),
        places: List<Place> = listOf(place),
        notify: Boolean = true,
        offline: Boolean = false,
        demo: Boolean = false,
    ) =
        Household(
            language = Language.EN,
            places = places,
            notify = notify,
            offline = offline,
            demo = demo,
        )

    private fun alertAt(state: Household, at: Long = start, index: Int = 0): Alert =
        state.alerts(at).single { it.id.startsWith("$index-") && it.at == at }

    @Test
    fun optInDefaultsOffPersistsPerHomeAndWithHomesPreservesSettings() {
        assertFalse(Place(Feed()).showWindowCountdown)
        val legacy = load(Device("""{"language":"TR","places":[{"feed":{}}]}"""))
        assertFalse(legacy.places.single().showWindowCountdown)
        assertEquals(Language.TR, legacy.language)

        val bill = "1234567890123"
        val first =
            place(
                    offsets = setOf(15, 5),
                    windowCountdown = false,
                    countdown = true,
                    style = ReminderStyle.SILENT,
                    name = "First",
                )
                .copy(
                    quietStart = 22 * 60,
                    quietEnd = 7 * 60,
                    pausedUntil = base + hour,
                    allowSnooze = true,
                    batteryHint = true,
                    historyEnabled = true,
                    chargingLossClue = true,
                    taskerEvent = true,
                    finalEscalation = true,
                )
        val second = place(windowCountdown = false, name = "Second").copy(showCountdown = false)
        val state =
            Household(
                language = Language.TR,
                light = true,
                places = listOf(first, second),
                notify = true,
                theme = ThemeMode.LIGHT,
            )
        assertFalse(state.places[0].showWindowCountdown)
        val enabled = state.withWindowCountdown(0, true)
        assertEquals(first.copy(showWindowCountdown = true), enabled.places[0])
        assertEquals(second, enabled.places[1])
        assertEquals(state.language, enabled.language)
        assertEquals(state.theme, enabled.theme)
        assertTrue(enabled.places[0].showCountdown)
        assertTrue(enabled.places[0].taskerEvent)
        assertTrue(enabled.places[0].finalEscalation)
        assertTrue(enabled.places[0].chargingLossClue)
        assertEquals(first.quietStart, enabled.places[0].quietStart)
        assertEquals(first.pausedUntil, enabled.places[0].pausedUntil)
        assertSame(enabled, enabled.withWindowCountdown(0, true))
        assertSame(state, state.withWindowCountdown(0, false))
        assertSame(state, state.withWindowCountdown(-1, true))
        assertSame(state, state.withWindowCountdown(2, true))
        val disabled = enabled.withWindowCountdown(0, false)
        assertEquals(first, disabled.places[0])
        assertEquals(second, disabled.places[1])
        assertSame(disabled, disabled.withWindowCountdown(0, false))

        val windowOnly = state.withWindowCountdown(0, true).withCountdown(0, false)
        assertTrue(windowOnly.places[0].showWindowCountdown)
        assertFalse(windowOnly.places[0].showCountdown)
        val countdownOnly = state.withWindowCountdown(0, false).withCountdown(0, true)
        assertTrue(countdownOnly.places[0].showCountdown)
        assertFalse(countdownOnly.places[0].showWindowCountdown)

        val device = Device()
        save(device, enabled)
        val restored = load(device)
        assertEquals(state.withWindowCountdown(0, true), restored)
        assertEquals(second, restored.places[1])
        assertTrue(restored.places[0].showWindowCountdown)
        val roundTrip = Json.decodeFromString<Household>(Json.encodeToString(enabled))
        assertEquals(Json.encodeToString(enabled), Json.encodeToString(roundTrip))
        assertTrue(roundTrip.places[0].showWindowCountdown)

        val incoming =
            Place(
                feed = Feed(schedule.copy(revision = 2), SyncStatus.FRESH),
                account = Account("new-token", bill),
                name = "Incoming title",
            )
        val owned =
            Place(
                feed = Feed(schedule, SyncStatus.FRESH),
                account = Account("SECRET-TOKEN", bill),
                name = "First",
                showWindowCountdown = true,
            )
        val reconnected = Household(places = listOf(owned)).withHomes(listOf(incoming))
        assertTrue(reconnected.places.single().showWindowCountdown)
        assertEquals("First", reconnected.places.single().name)
        assertEquals(bill, reconnected.places.single().billId)
    }

    @Test
    fun targetsScheduledEndOnlyForAtStartReminderWithinWindow() {
        val state = household()
        val startAlert = alertAt(state, start)
        val preAlert = state.alerts(preStart).single { it.id.startsWith("0-") && it.at == preStart }
        assertNull(state.countdownTarget(preAlert, preStart))
        assertNull(state.countdownTarget(preAlert, start - 1))
        assertNull(state.countdownTarget(startAlert, start - 1))
        assertEquals(end, state.countdownTarget(startAlert, start))
        assertEquals(end, state.countdownTarget(startAlert, start + 1))
        assertEquals(end, state.countdownTarget(startAlert, start + 30 * minute))
        assertEquals(end, state.countdownTarget(startAlert, end - 1))
        assertNull(state.countdownTarget(startAlert, end))
        assertNull(state.countdownTarget(startAlert, end + 1))
        assertEquals(
            CountdownTiming(end, end - start),
            countdownTiming(state.countdownTarget(startAlert, start), start),
        )
        assertEquals(
            CountdownTiming(end, 1),
            countdownTiming(state.countdownTarget(startAlert, end - 1), end - 1),
        )
        assertNull(countdownTiming(state.countdownTarget(startAlert, end), end))
        assertNull(countdownTiming(null, start))
    }

    @Test
    fun targetUsesAuthoritativeFreshWindowNotAlertTextUnknownIdsOrTests() {
        val state = household()
        val alert = alertAt(state, start)
        assertEquals(end, state.countdownTarget(alert, start))
        val tampered =
            alert.copy(
                title = "Sample · 99:99 · Restored",
                body = "Power restored at ${end + hour} · fake provider text",
            )
        assertEquals(end, state.countdownTarget(tampered, start))
        assertNull(state.countdownTarget(alert.copy(id = alert.id + "x"), start))
        assertNull(state.countdownTarget(alert.copy(at = alert.at + 1), start))
        assertNull(state.countdownTarget(alert.copy(id = "demo-test"), start))
        assertNull(state.countdownTarget(alert.copy(id = "9-${alert.id}"), start))
        assertNull(state.countdownTarget(alert.copy(id = "not-an-alert"), start))
        assertNull(state.countdownTarget(alert.copy(at = end), start))
        val wrongTitle = Alert(alert.id, alert.at, "Power is back", "Restored early")
        assertEquals(end, state.countdownTarget(wrongTitle, start))

        val hyphenated = household(place(outageId = "100000-200000:fake"))
        val hyphenAlert = alertAt(hyphenated, start)
        assertEquals(end, hyphenated.countdownTarget(hyphenAlert, start + minute))

        val issue = state.copy(places = listOf(place().copy(issue = FetchIssue.NETWORK)))
        assertNull(issue.countdownTarget(alert, start))

        val demo =
            Household(language = Language.EN)
                .simulate(base)
                .withWindowCountdown(0, true)
                .copy(notify = true, testAt = base + minute)
        val testAlert = demo.alerts(base).single { it.id == "demo-test" }
        assertNull(demo.countdownTarget(testAlert, base))
        val sampleAlert = demo.alerts(base).first { it.id.startsWith("0-") }
        assertNull(demo.countdownTarget(sampleAlert, sampleAlert.at))
        assertNull(state.copy(demo = true).countdownTarget(alert, start))
    }

    @Test
    fun excludesStaleExpiredMutedQuietPausedOfflineAndDisabledStates() {
        val state = household()
        val alert = alertAt(state, start)
        assertEquals(end, state.countdownTarget(alert, start))
        assertNull(state.copy(notify = false).countdownTarget(alert, start))
        assertNull(state.copy(offline = true).countdownTarget(alert, start))
        assertNull(state.withWindowCountdown(0, false).countdownTarget(alert, start))
        assertNull(state.withQuietHours(0, 18 * 60, 19 * 60).countdownTarget(alert, start))
        assertEquals(
            end,
            state.withQuietHours(0, 19 * 60, 20 * 60).countdownTarget(alert, start),
        )
        assertNull(state.withPausedUntil(0, start + 1).countdownTarget(alert, start))
        assertEquals(end, state.withPausedUntil(0, start).countdownTarget(alert, start))
        assertEquals(end, state.withPausedUntil(0, start - 1).countdownTarget(alert, start))

        for (status in
            listOf(
                SyncStatus.STALE,
                SyncStatus.EXPIRED,
                SyncStatus.UNKNOWN,
                SyncStatus.REVOKED,
            )) {
            val feed = Feed(schedule, status)
            assertNull(
                state
                    .copy(places = listOf(place().copy(feed = feed)))
                    .countdownTarget(alert, start),
                status.name,
            )
        }
        val staleAtStart =
            state.copy(
                places =
                    listOf(
                        place()
                            .copy(
                                feed =
                                    Feed(
                                        schedule.copy(checkedAt = start - STALE_MS),
                                        SyncStatus.FRESH,
                                    ),
                            ),
                    ),
            )
        assertNull(staleAtStart.countdownTarget(alert, start))
        val freshAtStart =
            state.copy(
                places =
                    listOf(
                        place()
                            .copy(
                                feed =
                                    Feed(
                                        schedule.copy(checkedAt = start - STALE_MS + 1),
                                        SyncStatus.FRESH,
                                    ),
                            ),
                    ),
            )
        assertEquals(end, freshAtStart.countdownTarget(alert, start))
        val goesStaleMidWindow =
            state.copy(
                places =
                    listOf(
                        place()
                            .copy(
                                feed =
                                    Feed(
                                        schedule.copy(checkedAt = start - STALE_MS + minute),
                                        SyncStatus.FRESH,
                                    ),
                            ),
                    ),
            )
        assertEquals(end, goesStaleMidWindow.countdownTarget(alert, start))
        assertNull(goesStaleMidWindow.countdownTarget(alert, start + minute))
    }

    @Test
    fun invalidationOnRemovalRevisionCancellationAndOffsetChanges() {
        val state = household()
        val alert = alertAt(state, start)
        assertEquals(end, state.countdownTarget(alert, start))
        assertNull(state.removeHome(0).countdownTarget(alert, start))
        assertNull(state.reset().countdownTarget(alert, start))
        assertNull(state.withWindowCountdown(0, false).countdownTarget(alert, start))
        assertNull(state.withReminderOffsets(0, setOf(30)).countdownTarget(alert, start))

        val cancelledFeed =
            Feed(schedule.copy(revision = 2, outages = emptyList()), SyncStatus.FRESH)
        val cancelled = state.copy(places = listOf(place().copy(feed = cancelledFeed)))
        assertNull(cancelled.countdownTarget(alert, start))

        val extended = Outage("home", start, end + hour)
        val revisedEnd =
            state.copy(
                places =
                    listOf(
                        place()
                            .copy(
                                feed =
                                    Feed(
                                        schedule.copy(revision = 2, outages = listOf(extended)),
                                        SyncStatus.FRESH,
                                    ),
                            ),
                    ),
            )
        assertNull(revisedEnd.countdownTarget(alert, start))
        val revisedEndAlert = alertAt(revisedEnd, start)
        assertNotEquals(alert.id, revisedEndAlert.id)
        assertEquals(end + hour, revisedEnd.countdownTarget(revisedEndAlert, start))
        assertEquals(
            end + hour,
            revisedEnd.countdownTarget(revisedEndAlert, start + 30 * minute),
        )

        val shifted = Outage("home", start + 30 * minute, end + 30 * minute)
        val revisedStart =
            state.copy(
                places =
                    listOf(
                        place()
                            .copy(
                                feed =
                                    Feed(
                                        schedule.copy(revision = 3, outages = listOf(shifted)),
                                        SyncStatus.FRESH,
                                    ),
                            ),
                    ),
            )
        assertNull(revisedStart.countdownTarget(alert, start))
        assertNull(revisedStart.countdownTarget(revisedEndAlert, start))
        val movedAlert = alertAt(revisedStart, start + 30 * minute)
        assertEquals(
            end + 30 * minute,
            revisedStart.countdownTarget(movedAlert, start + 30 * minute),
        )

        val refreshed =
            state.copy(
                places =
                    listOf(
                        place()
                            .copy(
                                feed =
                                    Feed(
                                        schedule.copy(revision = 2, checkedAt = base + minute),
                                        SyncStatus.FRESH,
                                    ),
                            ),
                    ),
            )
        assertEquals(end, refreshed.countdownTarget(alert, start))
    }

    @Test
    fun windowCountdownIsPerHomeAndKeepsOtherHomesAndStartCountdownsWorking() {
        val otherOutage = Outage("work", start + 30 * minute, end + 30 * minute)
        val otherPlace =
            place(name = "Work")
                .copy(
                    feed =
                        Feed(
                            Schedule(1, base, day, nextDay, listOf(otherOutage)),
                            SyncStatus.FRESH,
                        ),
                    showCountdown = true,
                    showWindowCountdown = true,
                )
        val first = place(name = "First", style = ReminderStyle.SILENT)
        val state = household(places = listOf(first, otherPlace))
        val firstAlert = state.alerts(start).single { it.id.startsWith("0-") && it.at == start }
        val otherAlert =
            state.alerts(start).single {
                it.id.startsWith("1-") && it.at == start + 30 * minute
            }
        assertEquals(end, state.countdownTarget(firstAlert, start))
        assertEquals(otherOutage.end, state.countdownTarget(otherAlert, start + 30 * minute))

        val changed = state.withWindowCountdown(0, false)
        assertNull(changed.countdownTarget(firstAlert, start))
        assertEquals(
            otherOutage.end,
            changed.countdownTarget(otherAlert, start + 30 * minute),
        )

        val firstQuiet =
            state.withQuietHours(0, 18 * 60, 19 * 60).withPausedUntil(0, start + minute)
        assertNull(firstQuiet.countdownTarget(firstAlert, start))
        assertEquals(
            otherOutage.end,
            firstQuiet.countdownTarget(otherAlert, start + 30 * minute),
        )

        val firstStale =
            state.copy(
                places =
                    listOf(
                        place(name = "First").copy(feed = Feed(schedule, SyncStatus.STALE)),
                        otherPlace,
                    ),
            )
        assertNull(firstStale.countdownTarget(firstAlert, start))
        assertEquals(
            otherOutage.end,
            firstStale.countdownTarget(otherAlert, start + 30 * minute),
        )

        assertNull(
            state.countdownTarget(
                otherAlert.copy(id = "0-" + otherAlert.id.substringAfter('-')),
                start + 30 * minute,
            ),
        )
    }

    @Test
    fun excludesTestEndAndBriefingAlertsAndLeavesAlertsUnchanged() {
        val state = household(place(remindAtEnd = true, eveningBriefing = true))
        val startAlert = alertAt(state, start)
        assertEquals(end, state.countdownTarget(startAlert, start))
        val endAlert = state.alerts(start).single { it.id.endsWith(":end") }
        assertNull(state.countdownTarget(endAlert, start))
        assertNull(state.countdownTarget(endAlert, end - 1))

        val briefingAt = eveningBriefingAt(LocalDate(2026, 7, 10))
        val briefingState = household(place(eveningBriefing = true))
        val briefingAlert =
            briefingState.alerts(briefingAt).single { it.id.contains(BRIEFING_REMINDER_PREFIX) }
        assertNull(briefingState.countdownTarget(briefingAlert, start))

        val plain =
            household(place(remindAtEnd = true, eveningBriefing = true, windowCountdown = false))
        assertEquals(state.alerts(start).map { it.id }, plain.alerts(start).map { it.id })
        assertEquals(
            state.alerts(start).map { it.title to it.body },
            plain.alerts(start).map { it.title to it.body },
        )

        assertFalse(state.canOfferSnooze(startAlert, start))
        assertFalse(state.canSendTaskerEvent(startAlert, start))

        val escalated =
            Household(
                language = Language.EN,
                places =
                    listOf(
                        place(
                                offsets = setOf(30, 5, 0),
                                windowCountdown = false,
                                account = Account("TOKEN", "1234567890123"),
                            )
                            .copy(finalEscalation = true),
                    ),
                notify = true,
            )
        val escalatedWindow = escalated.pendingEscalationWindow(0, base)
        assertNotNull(escalatedWindow)
        assertEquals(start - 5 * minute, escalatedWindow.finalAt)
        assertEquals(
            escalatedWindow,
            escalated.withWindowCountdown(0, true).pendingEscalationWindow(0, base),
        )
    }

    @Test
    fun localizedCopyExplainsZeroPrerequisiteScheduledEndAndLimits() {
        val fa = Words(Language.FA)
        val en = Words(Language.EN)
        val tr = Words(Language.TR)
        assertEquals("شمارش معکوس تا پایان زمان‌بندی‌شده", fa.windowCountdownTitle)
        assertEquals("Countdown to scheduled end", en.windowCountdownTitle)
        assertEquals("Planlanan bitişe geri sayım", tr.windowCountdownTitle)

        val titles = Language.entries.map { Words(it).windowCountdownTitle }
        val notes = Language.entries.map { Words(it).windowCountdownNote }
        val warnings = Language.entries.map { Words(it).windowCountdownNeedsZero }
        assertEquals(3, titles.toSet().size)
        assertEquals(3, notes.toSet().size)
        assertEquals(3, warnings.toSet().size)
        (titles + notes + warnings).forEach { assertTrue(it.isNotBlank()) }
        for (words in listOf(fa, en, tr)) {
            val zero = words.num(0)
            assertTrue(words.windowCountdownNote.contains(zero), words.windowCountdownNote)
            assertTrue(
                words.windowCountdownNeedsZero.contains(zero),
                words.windowCountdownNeedsZero,
            )
        }
        assertTrue(en.windowCountdownNote.contains("Separate opt-in"))
        assertTrue(en.windowCountdownNote.contains("at-start reminders"))
        assertTrue(en.windowCountdownNote.contains("at outage start"))
        assertTrue(en.windowCountdownNote.contains("scheduled end"))
        assertTrue(en.windowCountdownNote.contains("never confirms"))
        assertTrue(en.windowCountdownNeedsZero.contains("No at-start reminder"))
        assertTrue(fa.windowCountdownNote.contains("شروع خاموشی"))
        assertTrue(fa.windowCountdownNote.contains("پایان"))
        assertTrue(fa.windowCountdownNote.contains("تأیید نمی‌کند"))
        assertTrue(tr.windowCountdownNote.contains("kesinti başlangıcı"))
        assertTrue(tr.windowCountdownNote.contains("planlanan bitişe"))
        assertTrue(tr.windowCountdownNote.contains("onaylamaz"))
    }
}
