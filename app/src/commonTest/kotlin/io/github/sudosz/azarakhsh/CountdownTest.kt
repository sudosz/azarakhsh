package io.github.sudosz.azarakhsh

import kotlin.test.*
import kotlinx.datetime.LocalDate
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

class CountdownTest {
    private class Device(
        initial: String? = null,
        override val reminderCountdownSupported: Boolean = false,
    ) : Platform {
        var data: String? = initial
        override val canConnect = true

        override fun enabled() = true

        override fun read() = data

        override fun save(value: String) {
            data = value
        }

        override fun schedule(alerts: List<Alert>) = Unit

        override fun requestNotifications() = Unit

        override fun test(title: String, body: String) = Unit
    }

    private val hour = 60 * 60_000L
    private val minute = 60_000L
    private val day = dayStart(LocalDate(2026, 7, 11))
    private val nextDay = dayStart(LocalDate(2026, 7, 12))
    private val base = day + 16 * hour
    private val alertAt = day + 17 * hour + 30 * minute
    private val outage = Outage("home", day + 18 * hour, day + 19 * hour)
    private val schedule = Schedule(1, base, day, nextDay, listOf(outage))

    private fun place(
        countdown: Boolean = true,
        style: ReminderStyle = ReminderStyle.NORMAL,
        name: String = "Home",
        outageId: String = outage.id,
    ) =
        Place(
            Feed(
                if (outageId == outage.id) schedule
                else
                    schedule.copy(
                        outages = listOf(Outage(outageId, outage.start, outage.end)),
                    ),
                SyncStatus.FRESH,
            ),
            offsets = setOf(30, 5),
            name = name,
            reminderStyle = style,
            showCountdown = countdown,
        )

    private fun household(
        place: Place = place(),
        notify: Boolean = true,
        offline: Boolean = false,
        places: List<Place> = listOf(place),
    ) =
        Household(
            language = Language.EN,
            places = places,
            notify = notify,
            offline = offline,
        )

    private fun alertsAt(state: Household, at: Long = alertAt) = state.alerts(at)

    @Test
    fun defaultsLegacyPersistenceAndPerHomeUpdatesPreserveSettings() {
        assertFalse(Place(Feed()).showCountdown)
        assertEquals(false, Device().reminderCountdownSupported)
        assertFalse(Device().reminderCountdownSupported)
        assertTrue(Device(reminderCountdownSupported = true).reminderCountdownSupported)

        val legacy = load(Device("""{"language":"TR","places":[{"feed":{}}]}"""))
        assertFalse(legacy.places.single().showCountdown)
        assertEquals(Language.TR, legacy.language)

        val first =
            place(style = ReminderStyle.SILENT, name = "First")
                .copy(
                    offsets = setOf(15, 5),
                    quietStart = 22 * 60,
                    quietEnd = 7 * 60,
                    pausedUntil = base - hour,
                    showCountdown = true,
                )
        val second =
            place(style = ReminderStyle.VIBRATE, name = "Second").copy(showCountdown = false)
        val state =
            Household(
                language = Language.TR,
                light = true,
                places = listOf(first, second),
                notify = true,
                offline = false,
                theme = ThemeMode.LIGHT,
            )
        val device = Device()
        save(device, state)
        val restored = load(device)
        assertEquals(state, restored)
        assertEquals(first, restored.places[0])
        assertEquals(second, restored.places[1])
        assertTrue(restored.places[0].showCountdown)
        assertFalse(restored.places[1].showCountdown)
        assertEquals(state, Json.decodeFromString<Household>(Json.encodeToString(state)))

        val disabled = state.withCountdown(0, false)
        assertEquals(first.copy(showCountdown = false), disabled.places[0])
        assertEquals(second, disabled.places[1])
        assertEquals(Language.TR, disabled.language)
        assertEquals(ThemeMode.LIGHT, disabled.theme)
        assertEquals(ReminderStyle.SILENT, disabled.places[0].reminderStyle)
        assertEquals(first.quietStart, disabled.places[0].quietStart)
        assertEquals(first.pausedUntil, disabled.places[0].pausedUntil)
        assertEquals(state, disabled.withCountdown(0, true))
        assertEquals(disabled, disabled.withCountdown(0, false))
        assertSame(disabled, disabled.withCountdown(0, false))
        assertSame(state, state.withCountdown(-1, false))
        assertSame(state, state.withCountdown(2, false))

        val enabled = state.withCountdown(1, true)
        assertEquals(second.copy(showCountdown = true), enabled.places[1])
        assertEquals(first, enabled.places[0])
    }

    @Test
    fun targetComesFromAuthoritativeCurrentReminderNotAlertOrProviderText() {
        val state = household()
        val alert = alertsAt(state).first { it.at == alertAt }
        assertEquals(day + 18 * hour, state.countdownTarget(alert, alertAt))

        val tampered =
            alert.copy(
                title = "Sample · 99:99 · Outage at 123456",
                body = "Starts ${day + 21 * hour} · 0 min before",
            )
        assertEquals(day + 18 * hour, state.countdownTarget(tampered, alertAt))
        assertNull(state.countdownTarget(alert.copy(id = alert.id + "x"), alertAt))
        assertNull(state.countdownTarget(alert.copy(at = alert.at + 1), alertAt))
        assertNull(state.countdownTarget(alert.copy(id = "demo-test"), alertAt))
        assertNull(state.countdownTarget(alert.copy(id = "9-${alert.id}"), alertAt))
        assertNull(state.countdownTarget(alert.copy(id = "not-an-alert"), alertAt))

        val hyphenated = household(place(outageId = "100000-200000:fake"))
        val hyphenAlert = alertsAt(hyphenated).first { it.at == alertAt }
        assertEquals(day + 18 * hour, hyphenated.countdownTarget(hyphenAlert, alertAt))

        val other = alertsAt(state).first { it.at == day + 17 * hour + 55 * minute }
        assertEquals(day + 18 * hour, state.countdownTarget(other, alertAt))
    }

    @Test
    fun timingIsPositiveBeforeStartAndSkipsPastStartAndLateAlerts() {
        val target = day + 18 * hour
        assertEquals(CountdownTiming(target, 1), countdownTiming(target, target - 1))
        assertEquals(CountdownTiming(target, 30 * minute), countdownTiming(target, alertAt))
        assertNull(countdownTiming(null, alertAt))
        assertNull(countdownTiming(target, target))
        assertNull(countdownTiming(target, target + 1))
        assertNull(countdownTiming(target, target + hour))
        assertTrue(countdownTiming(target, alertAt)!!.remainingMs > 0)

        val state = household()
        val alert = alertsAt(state).first { it.at == alertAt }
        assertEquals(target, state.countdownTarget(alert, alertAt))
        assertEquals(target, state.countdownTarget(alert, target - 1))
        assertNull(state.countdownTarget(alert, target))
        assertNull(state.countdownTarget(alert, target + 1))

        val atStart = household(place().copy(offsets = setOf(0)))
        val startAlert = atStart.alerts(target).single { it.at == target }
        assertNull(atStart.countdownTarget(startAlert, target))
        assertNull(atStart.countdownTarget(startAlert, target + minute))
    }

    @Test
    fun skipsTestsStaleOfflineQuietPausedAndDisabledStates() {
        val state = household()
        val alert = alertsAt(state).first { it.at == alertAt }
        assertEquals(day + 18 * hour, state.countdownTarget(alert, alertAt))

        val demo =
            Household(language = Language.EN)
                .simulate(base)
                .withCountdown(0, true)
                .copy(notify = true, testAt = base + minute)
        val testAlert = demo.alerts(base).single { it.id == "demo-test" }
        assertNull(demo.countdownTarget(testAlert, base))

        assertNull(state.copy(notify = false).countdownTarget(alert, alertAt))
        assertNull(state.copy(offline = true).countdownTarget(alert, alertAt))
        assertNull(state.withCountdown(0, false).countdownTarget(alert, alertAt))

        val staleStatus =
            state.copy(places = listOf(place().copy(feed = Feed(schedule, SyncStatus.STALE))))
        assertNull(staleStatus.countdownTarget(alert, alertAt))
        val expired =
            state.copy(places = listOf(place().copy(feed = Feed(schedule, SyncStatus.EXPIRED))))
        assertNull(expired.countdownTarget(alert, alertAt))

        val staleAt = alertAt - STALE_MS
        val oldCheck =
            state.copy(
                places =
                    listOf(
                        place()
                            .copy(
                                feed = Feed(schedule.copy(checkedAt = staleAt), SyncStatus.FRESH),
                            ),
                    ),
            )
        assertNull(oldCheck.countdownTarget(alert, alertAt))
        assertEquals(day + 18 * hour, oldCheck.countdownTarget(alert, alertAt - 1))

        val quiet = state.withQuietHours(0, 17 * 60, 18 * 60)
        assertNull(quiet.countdownTarget(alert, alertAt))
        assertEquals(
            day + 18 * hour,
            state.withQuietHours(0, 18 * 60, 19 * 60).countdownTarget(alert, alertAt),
        )

        val paused = state.withPausedUntil(0, alertAt + 1)
        assertNull(paused.countdownTarget(alert, alertAt))
        assertEquals(
            day + 18 * hour,
            state.withPausedUntil(0, alertAt).countdownTarget(alert, alertAt),
        )
        assertEquals(
            day + 18 * hour,
            state.withPausedUntil(0, alertAt - 1).countdownTarget(alert, alertAt),
        )
    }

    @Test
    fun invalidationOnRemovalRevisionDisconnectOptOutAndQuietPause() {
        val state = household()
        val alert = alertsAt(state).first { it.at == alertAt }
        val validTarget = day + 18 * hour
        assertEquals(validTarget, state.countdownTarget(alert, alertAt))

        assertNull(state.removeHome(0).countdownTarget(alert, alertAt))
        assertNull(state.reset().countdownTarget(alert, alertAt))
        assertNull(state.copy(notify = false).countdownTarget(alert, alertAt))
        assertNull(state.withCountdown(0, false).countdownTarget(alert, alertAt))
        assertNull(state.copy(offline = true).countdownTarget(alert, alertAt))
        assertNull(state.withQuietHours(0, 17 * 60, 18 * 60).countdownTarget(alert, alertAt))
        assertNull(state.withPausedUntil(0, alertAt + 1).countdownTarget(alert, alertAt))

        val removed =
            state.copy(
                places =
                    listOf(
                        place()
                            .copy(
                                feed =
                                    Feed(
                                        schedule.copy(revision = 2, outages = emptyList()),
                                        SyncStatus.FRESH,
                                    ),
                            ),
                    ),
            )
        assertNull(removed.countdownTarget(alert, alertAt))

        val movedOutage = Outage("home", day + 19 * hour, day + 20 * hour)
        val revised =
            state.copy(
                places =
                    listOf(
                        place()
                            .copy(
                                feed =
                                    Feed(
                                        schedule.copy(revision = 2, outages = listOf(movedOutage)),
                                        SyncStatus.FRESH,
                                    ),
                            ),
                    ),
            )
        assertNull(revised.countdownTarget(alert, alertAt))
        val revisedAlert = revised.alerts(alertAt).single { it.at == day + 18 * hour + 30 * minute }
        assertEquals(day + 19 * hour, revised.countdownTarget(revisedAlert, alertAt))

        val resaved =
            state.copy(
                places =
                    listOf(
                        place()
                            .copy(
                                feed =
                                    Feed(
                                        schedule.copy(revision = 2, checkedAt = base + hour),
                                        SyncStatus.FRESH,
                                    ),
                            ),
                    ),
            )
        assertEquals(validTarget, resaved.countdownTarget(alert, alertAt))

        val stale =
            state.copy(
                places = listOf(place().copy(feed = Feed(schedule, SyncStatus.STALE))),
            )
        assertNull(stale.countdownTarget(alert, alertAt))
    }

    @Test
    fun invalidationIsPerHomeAndLeavesUnrelatedCountdownsValid() {
        val otherOutage = Outage("work", day + 20 * hour, day + 21 * hour)
        val otherPlace =
            Place(
                Feed(
                    Schedule(1, base, day, nextDay, listOf(otherOutage)),
                    SyncStatus.FRESH,
                ),
                offsets = setOf(30),
                name = "Work",
                showCountdown = true,
            )
        val state =
            household(
                places = listOf(place(name = "First", style = ReminderStyle.SILENT), otherPlace),
            )
        val firstAlert = state.alerts(alertAt).single { it.id.startsWith("0-") && it.at == alertAt }
        val otherAlert =
            state.alerts(alertAt).single {
                it.id.startsWith("1-") && it.at == day + 19 * hour + 30 * minute
            }
        assertEquals(day + 18 * hour, state.countdownTarget(firstAlert, alertAt))
        assertEquals(day + 20 * hour, state.countdownTarget(otherAlert, alertAt))

        val firstChanged =
            state
                .withCountdown(0, false)
                .withQuietHours(0, 17 * 60, 18 * 60)
                .withPausedUntil(0, alertAt + 1)
        assertNull(firstChanged.countdownTarget(firstAlert, alertAt))
        assertEquals(day + 20 * hour, firstChanged.countdownTarget(otherAlert, alertAt))
        assertEquals(
            ReminderStyle.VIBRATE,
            state.withReminderStyle(1, ReminderStyle.VIBRATE).places[1].reminderStyle,
        )
        assertNull(
            state
                .copy(
                    places =
                        listOf(
                            place(name = "First"),
                            otherPlace.copy(
                                feed = Feed(otherPlace.feed.schedule, SyncStatus.STALE),
                            ),
                        ),
                )
                .countdownTarget(otherAlert, alertAt),
        )
        assertEquals(day + 18 * hour, state.countdownTarget(firstAlert, alertAt))
    }

    @Test
    fun labelsAreLocalizedForPersianEnglishAndTurkish() {
        assertEquals("شمارش معکوس تا شروع", Words(Language.FA).countdownTitle)
        assertEquals("Countdown to start", Words(Language.EN).countdownTitle)
        assertEquals("Başlangıca geri sayım", Words(Language.TR).countdownTitle)
        assertTrue(Words(Language.FA).countdownNote.isNotBlank())
        assertTrue(Words(Language.EN).countdownNote.isNotBlank())
        assertTrue(Words(Language.TR).countdownNote.isNotBlank())
    }
}
