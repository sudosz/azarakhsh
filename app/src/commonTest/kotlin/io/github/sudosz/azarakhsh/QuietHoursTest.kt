package io.github.sudosz.azarakhsh

import kotlin.test.*
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

class QuietHoursTest {
    private class FakePlatform(
        private val allowed: Boolean = true,
        override val notificationsSupported: Boolean = true,
        override val approximate: Boolean = false,
    ) : Platform {
        override fun enabled() = allowed

        override fun read(): String? = null

        override fun save(value: String) = Unit

        override fun schedule(alerts: List<Alert>) = Unit

        override fun requestNotifications() = Unit

        override fun test(title: String, body: String) = Unit
    }

    private class Device : Platform {
        private var data: String? = null
        var alerts = emptyList<Alert>()
        var changes = 0
        override val canConnect = true

        override fun enabled() = true

        override fun read() = data

        override fun save(value: String) {
            data = value
        }

        override fun schedule(alerts: List<Alert>) {
            this.alerts = alerts
        }

        override fun test(title: String, body: String) {
            changes++
        }

        override fun requestNotifications() = Unit
    }

    private val day = dayStart(LocalDate(2026, 7, 11))
    private val nextDay = dayStart(LocalDate(2026, 7, 12))
    private val now = day + 11 * HOUR + 25 * MINUTE
    private val outage = Outage("home", day + 14 * HOUR, day + 16 * HOUR)
    private val schedule = Schedule(1, day + 11 * HOUR, day, nextDay, listOf(outage))
    private val fresh = Place(Feed(schedule, SyncStatus.FRESH), offsets = setOf(30, 5))

    private fun household(
        place: Place = fresh,
        notify: Boolean = true,
        demo: Boolean = false,
        offline: Boolean = false,
        language: Language = Language.EN,
    ) =
        Household(
            language = language,
            places = listOf(place),
            demo = demo,
            offline = offline,
            notify = notify,
        )

    private fun healthLines(
        state: Household = household(),
        platform: Platform = FakePlatform(),
        index: Int = 0,
        at: Long = now,
    ): List<String> =
        reminderHealthLines(Words(state.language), reminderHealth(platform, state, index, at)!!)

    @Test
    fun parsesQuietClockTimesIncludingPersianDigitsAndRejectsInvalid() {
        assertEquals(0, parseQuietTime("0:00"))
        assertEquals(0, parseQuietTime("00:00"))
        assertEquals(7 * 60 + 5, parseQuietTime("7:05"))
        assertEquals(7 * 60 + 5, parseQuietTime("07:05"))
        assertEquals(22 * 60 + 30, parseQuietTime("۲۲:۳۰"))
        assertEquals(14 * 60 + 30, parseQuietTime("١٤:٣٠"))
        assertEquals(22 * 60, parseQuietTime("2200"))
        assertEquals(7 * 60 + 5, parseQuietTime("۰۷۰۵"))
        assertEquals(22 * 60, parseQuietTime(" 22:00 "))

        for (invalid in
            listOf(
                "",
                " ",
                ":",
                "22",
                "220",
                "22000",
                "24:00",
                "23:60",
                "7:0",
                "007:00",
                "22:0",
                "22:000",
                "22:00:00",
                "22.00",
                "22 : 00",
                "abc",
                "-1:00",
                "+1:00",
                "12:3x",
                "۲۴:۰۰",
                "۲۲:۶۰",
                "999999999999999999999:00",
            )) {
            assertNull(parseQuietTime(invalid), invalid)
        }
    }

    @Test
    fun quietWindowRespectsStartInclusiveEndExclusiveAndOvernightTehranClock() {
        val sameDay = Place(Feed(), quietStart = 9 * 60, quietEnd = 17 * 60)
        assertEquals(QuietWindow(9 * 60, 17 * 60), sameDay.quietWindow())
        assertTrue(sameDay.isQuietAt(day + 9 * HOUR))
        assertFalse(sameDay.isQuietAt(day + 9 * HOUR - 1))
        assertTrue(sameDay.isQuietAt(day + 16 * HOUR + 59 * MINUTE))
        assertFalse(sameDay.isQuietAt(day + 17 * HOUR))

        val overnight = Place(Feed(), quietStart = 22 * 60, quietEnd = 7 * 60)
        assertEquals(QuietWindow(22 * 60, 7 * 60), overnight.quietWindow())
        assertEquals(22 * 60, tehranMinuteOfDay(day + 22 * HOUR))
        assertEquals(0, tehranMinuteOfDay(day))
        assertTrue(overnight.isQuietAt(day + 22 * HOUR))
        assertFalse(overnight.isQuietAt(day + 22 * HOUR - 1))
        assertTrue(overnight.isQuietAt(day + 23 * HOUR + 59 * MINUTE))
        assertTrue(overnight.isQuietAt(nextDay))
        assertTrue(overnight.isQuietAt(nextDay + 7 * HOUR - 1))
        assertFalse(overnight.isQuietAt(nextDay + 7 * HOUR))
        assertFalse(overnight.isQuietAt(nextDay + 12 * HOUR))

        val equal = Place(Feed(), quietStart = 22 * 60, quietEnd = 22 * 60)
        assertNull(equal.quietWindow())
        assertFalse(equal.isQuietAt(day + 22 * HOUR))
        assertNull(Place(Feed(), quietStart = 22 * 60).quietWindow())
        assertNull(Place(Feed(), quietEnd = 7 * 60).quietWindow())
        assertNull(Place(Feed(), quietStart = -1, quietEnd = 7 * 60).quietWindow())
        assertNull(Place(Feed(), quietStart = 22 * 60, quietEnd = 1440).quietWindow())
        assertNull(Place(Feed(), quietStart = 0, quietEnd = 1440).quietWindow())
        assertFalse(Place(Feed(), quietStart = 0, quietEnd = 1440).isQuietAt(day))

        val defaults = Place(Feed())
        assertNull(defaults.quietStart)
        assertNull(defaults.quietEnd)
        assertNull(defaults.pausedUntil)
        assertEquals(plan(fresh.feed, now, fresh.offsets), fresh.scheduledReminders(now))
    }

    @Test
    fun quietHoursFilterEachScheduledReminderAtItsTehranTime() {
        val evening = Outage("evening", day + 21 * HOUR + 30 * MINUTE, day + 22 * HOUR)
        val atStart = Outage("start", day + 22 * HOUR + 30 * MINUTE, day + 23 * HOUR)
        val night = Outage("night", nextDay + 1 * HOUR, nextDay + 2 * HOUR)
        val dawn = Outage("dawn", nextDay + 7 * HOUR + 29 * MINUTE, nextDay + 8 * HOUR)
        val atEnd =
            Outage("end", nextDay + 7 * HOUR + 30 * MINUTE, nextDay + 8 * HOUR + 30 * MINUTE)
        val quietSchedule =
            Schedule(
                1,
                day + 20 * HOUR,
                day,
                nextDay + DAY,
                listOf(evening, atStart, night, dawn, atEnd),
            )
        val quietPlace =
            Place(
                Feed(quietSchedule, SyncStatus.FRESH),
                offsets = setOf(30),
                quietStart = 22 * 60,
                quietEnd = 7 * 60,
                name = "Quiet",
            )
        val state = household(place = quietPlace)

        val alerts = state.alerts(day + 20 * HOUR)
        assertEquals(listOf(day + 21 * HOUR, nextDay + 7 * HOUR), alerts.map { it.at })
        assertEquals(
            listOf(
                "0-evening:${evening.start}:${evening.end}:30",
                "0-end:${atEnd.start}:${atEnd.end}:30",
            ),
            alerts.map { it.id },
        )
        assertEquals(
            listOf(day + 21 * HOUR, nextDay + 7 * HOUR),
            quietPlace.scheduledReminders(day + 20 * HOUR).map { it.at },
        )

        val duringQuietNow = day + 23 * HOUR + 30 * MINUTE
        val lateAlerts = state.alerts(duringQuietNow)
        assertEquals(listOf(nextDay + 7 * HOUR), lateAlerts.map { it.at })
        assertEquals(
            listOf(nextDay + 7 * HOUR),
            quietPlace.scheduledReminders(duringQuietNow).map { it.at },
        )
    }

    @Test
    fun pauseFiltersPerReminderAndExpiresAutomaticallyWhileOffline() {
        val during = Outage("during", day + 11 * HOUR, day + 12 * HOUR)
        val boundary = Outage("boundary", day + 17 * HOUR + 30 * MINUTE, day + 18 * HOUR)
        val after = Outage("after", day + 18 * HOUR + 30 * MINUTE, day + 19 * HOUR)
        val pauseSchedule =
            Schedule(
                1,
                day + 9 * HOUR,
                day,
                nextDay,
                listOf(during, boundary, after),
            )
        val place = Place(Feed(pauseSchedule, SyncStatus.FRESH), offsets = setOf(30, 5))
        val base = household(place = place)
        val start = day + 9 * HOUR
        val state = base.pauseReminders(0, start, PAUSE_SHORT_HOURS)
        val pausedUntil = day + 17 * HOUR
        assertEquals(pausedUntil, state.places.single().pausedUntil)

        assertFalse(place.copy(pausedUntil = pausedUntil).reminderAllowed(pausedUntil - 1))
        assertTrue(place.copy(pausedUntil = pausedUntil).reminderAllowed(pausedUntil))

        val alerts = state.alerts(start)
        assertEquals(
            listOf(
                day + 17 * HOUR,
                day + 17 * HOUR + 25 * MINUTE,
                day + 18 * HOUR,
                day + 18 * HOUR + 25 * MINUTE,
            ),
            alerts.map { it.at },
        )
        assertEquals(
            alerts.map { it.at },
            state.places.single().scheduledReminders(start).map { it.at },
        )
        assertTrue(alerts.all { it.at >= pausedUntil })

        val afterExpiry = day + 17 * HOUR + 10 * MINUTE
        val remaining = state.alerts(afterExpiry)
        assertEquals(pausedUntil, state.places.single().pausedUntil)
        assertEquals(
            listOf(
                day + 17 * HOUR + 25 * MINUTE,
                day + 18 * HOUR,
                day + 18 * HOUR + 25 * MINUTE,
            ),
            remaining.map { it.at },
        )

        val longPause = base.pauseReminders(0, start, PAUSE_LONG_HOURS)
        assertEquals(start + 24 * HOUR, longPause.places.single().pausedUntil)
        val resumed = longPause.withPausedUntil(0, null)
        assertNull(resumed.places.single().pausedUntil)
        assertEquals(base, base.pauseReminders(0, start, 0))
        assertEquals(base, base.pauseReminders(5, start, PAUSE_SHORT_HOURS))
        assertEquals(base, base.withPausedUntil(-1, start))
    }

    @Test
    fun quietAndPauseApplyOnlyToTheirOwnHome() {
        val quietHome = fresh.copy(quietStart = 13 * 60, quietEnd = 13 * 60 + 45, name = "Quiet")
        val normalHome = fresh.copy(name = "Normal")
        val pausedHome = fresh.copy(pausedUntil = day + 14 * HOUR, name = "Paused")
        val state =
            Household(
                language = Language.EN,
                places = listOf(quietHome, normalHome, pausedHome),
                notify = true,
            )

        val alerts = state.alerts(now)
        assertEquals(3, alerts.size)
        assertEquals(
            listOf(
                day + 13 * HOUR + 30 * MINUTE,
                day + 13 * HOUR + 55 * MINUTE,
                day + 13 * HOUR + 55 * MINUTE,
            ),
            alerts.map { it.at },
        )
        assertEquals(1, alerts.count { it.id.startsWith("0-") })
        assertEquals(2, alerts.count { it.id.startsWith("1-") })
        assertEquals(0, alerts.count { it.id.startsWith("2-") })
        assertEquals(day + 13 * HOUR + 55 * MINUTE, alerts.single { it.id.startsWith("0-") }.at)
        assertTrue(alerts.none { it.title.endsWith(" · Paused") })
        assertEquals(
            listOf(day + 13 * HOUR + 55 * MINUTE),
            quietHome.scheduledReminders(now).map { it.at },
        )
        assertEquals(
            listOf(day + 13 * HOUR + 30 * MINUTE, day + 13 * HOUR + 55 * MINUTE),
            normalHome.scheduledReminders(now).map { it.at },
        )
        assertTrue(pausedHome.scheduledReminders(now).isEmpty())

        val changed = state.withQuietHours(1, 14 * 60, 15 * 60)
        assertEquals(state.places[0], changed.places[0])
        assertEquals(14 * 60, changed.places[1].quietStart)
        assertEquals(15 * 60, changed.places[1].quietEnd)
        assertEquals(state.places[2], changed.places[2])
        assertEquals(Language.EN, changed.language)
        assertTrue(changed.notify)

        val paused = state.pauseReminders(1, now, PAUSE_SHORT_HOURS)
        assertEquals(state.places[0], paused.places[0])
        assertEquals(now + 8 * HOUR, paused.places[1].pausedUntil)
        assertEquals(state.places[2], paused.places[2])
    }

    @Test
    fun healthUsesSharedFilterAndMatchesAlertsForQuietPauseStaleAndMultiHome() {
        val quietHome = fresh.copy(quietStart = 13 * 60, quietEnd = 13 * 60 + 45)
        val quietState = household(place = quietHome)
        val quietInfo = reminderHealth(FakePlatform(), quietState, 0, now)!!
        assertEquals(ReminderHealthStatus.NEXT, quietInfo.status)
        assertEquals(day + 13 * HOUR + 55 * MINUTE, quietInfo.next?.at)
        assertEquals(listOf("Next planned reminder · 11 Jul 2026 13:55"), healthLines(quietState))
        assertEquals(
            quietInfo.next?.at,
            quietState.alerts(now).single().at,
        )

        val pausedHome = fresh.copy(pausedUntil = day + 13 * HOUR + 40 * MINUTE)
        val pausedState = household(place = pausedHome)
        val pausedInfo = reminderHealth(FakePlatform(), pausedState, 0, now)!!
        assertEquals(ReminderHealthStatus.NEXT, pausedInfo.status)
        assertEquals(day + 13 * HOUR + 55 * MINUTE, pausedInfo.next?.at)
        assertEquals(pausedInfo.next?.at, pausedState.alerts(now).single().at)

        val pauseAll = fresh.copy(pausedUntil = day + 14 * HOUR)
        val pauseAllState = household(place = pauseAll)
        val pauseAllInfo = reminderHealth(FakePlatform(), pauseAllState, 0, now)!!
        assertEquals(ReminderHealthStatus.NONE_DUE, pauseAllInfo.status)
        assertNull(pauseAllInfo.next)
        assertEquals(listOf("No upcoming reminder."), healthLines(pauseAllState))
        assertTrue(pauseAllState.alerts(now).isEmpty())

        val quietAll = fresh.copy(quietStart = 13 * 60, quietEnd = 14 * 60)
        val quietAllState = household(place = quietAll)
        val quietAllInfo = reminderHealth(FakePlatform(), quietAllState, 0, now)!!
        assertEquals(ReminderHealthStatus.NONE_DUE, quietAllInfo.status)
        assertNull(quietAllInfo.next)
        assertEquals(listOf("No upcoming reminder."), healthLines(quietAllState))
        assertTrue(quietAllState.alerts(now).isEmpty())

        val staleQuiet = quietHome.copy(feed = Feed(schedule, SyncStatus.STALE))
        val staleQuietState = household(place = staleQuiet)
        val staleQuietInfo = reminderHealth(FakePlatform(), staleQuietState, 0, now)!!
        assertEquals(ReminderHealthStatus.STALE, staleQuietInfo.status)
        assertEquals(day + 13 * HOUR + 55 * MINUTE, staleQuietInfo.next?.at)
        assertEquals(
            listOf(
                "Out of date",
                "Next reminder in saved schedule · 11 Jul 2026 13:55",
            ),
            healthLines(staleQuietState),
        )
        val staleAlert = staleQuietState.alerts(now).single()
        assertEquals(staleQuietInfo.next?.at, staleAlert.at)
        assertTrue(staleAlert.body.contains(Words(Language.EN).stale))

        val staleQuietAll = quietAll.copy(feed = Feed(schedule, SyncStatus.STALE))
        val staleQuietAllState = household(place = staleQuietAll)
        val staleQuietAllInfo = reminderHealth(FakePlatform(), staleQuietAllState, 0, now)!!
        assertEquals(ReminderHealthStatus.STALE, staleQuietAllInfo.status)
        assertNull(staleQuietAllInfo.next)
        assertEquals(
            listOf("Out of date", "No upcoming reminder in the saved schedule."),
            healthLines(staleQuietAllState),
        )
        assertTrue(staleQuietAllState.alerts(now).isEmpty())

        val blocked = FakePlatform(allowed = false)
        val blockedInfo = reminderHealth(blocked, quietState, 0, now)!!
        assertEquals(ReminderHealthStatus.PERMISSION, blockedInfo.status)
        assertEquals(
            listOf(
                "Notifications are off.",
                "Next planned reminder · 11 Jul 2026 13:55",
            ),
            healthLines(quietState, platform = blocked),
        )

        val homes =
            Household(
                language = Language.EN,
                places =
                    listOf(
                        quietHome,
                        fresh,
                        fresh.copy(pausedUntil = day + 14 * HOUR),
                    ),
                notify = true,
            )
        val expectedNext =
            listOf(day + 13 * HOUR + 55 * MINUTE, day + 13 * HOUR + 30 * MINUTE, null)
        expectedNext.forEachIndexed { index, expected ->
            val info = reminderHealth(FakePlatform(), homes, index, now)!!
            val homeAlerts = homes.alerts(now).filter { it.id.startsWith("$index-") }
            assertEquals(expected, info.next?.at, "home $index")
            assertEquals(info.next?.at, homeAlerts.minOfOrNull { it.at }, "home $index")
        }
        assertEquals(
            ReminderHealthStatus.NONE_DUE,
            reminderHealth(FakePlatform(), homes, 2, now)?.status,
        )
    }

    @Test
    fun quietAndPausePreserveDemoTestAlertAndLateRecovery() {
        val base = 1_790_000_000_000L
        val demo =
            Household(language = Language.EN)
                .simulate(base)
                .copy(notify = true, testAt = base + MINUTE)
        val queued = demo.alerts(base)
        assertEquals("demo-test", queued.first().id)
        assertEquals(base + MINUTE, queued.first().at)
        val late = base + MINUTE + 1_000

        val pausedDemo =
            demo.copy(
                places = demo.places.map { it.copy(pausedUntil = base + 7 * DAY) },
            )
        assertEquals(listOf("demo-test"), pausedDemo.alerts(base).map { it.id })
        assertEquals(listOf(queued.first()), pausedDemo.dueAlerts(queued, late))

        val testMinute = tehranMinuteOfDay(base + MINUTE)
        val quietDemo =
            demo.copy(
                places =
                    demo.places.map {
                        it.copy(
                            quietStart = testMinute,
                            quietEnd = (testMinute + 1) % QUIET_MINUTES_PER_DAY,
                        )
                    },
            )
        assertTrue(quietDemo.alerts(base).any { it.id == "demo-test" && it.at == base + MINUTE })
        assertEquals(listOf(queued.first()), quietDemo.dueAlerts(queued, late))

        val single = fresh.copy(offsets = setOf(5))
        val singleState = household(place = single)
        val singleQueued = singleState.alerts(now)
        assertEquals(1, singleQueued.size)
        val alertAt = day + 13 * HOUR + 55 * MINUTE
        assertEquals(alertAt, singleQueued.single().at)
        val resumed = alertAt + 1_000
        assertEquals(singleQueued, singleState.dueAlerts(singleQueued, resumed))

        val pausedState = household(place = single.copy(pausedUntil = day + 14 * HOUR))
        assertTrue(pausedState.dueAlerts(singleQueued, resumed).isEmpty())
        val quietState = household(place = single.copy(quietStart = 13 * 60, quietEnd = 14 * 60))
        assertTrue(quietState.dueAlerts(singleQueued, resumed).isEmpty())
        val boundaryState = household(place = single.copy(pausedUntil = alertAt))
        assertEquals(singleQueued, boundaryState.dueAlerts(singleQueued, resumed))

        val stalePlace = single.copy(feed = Feed(schedule, SyncStatus.STALE))
        val staleState = household(place = stalePlace)
        val staleQueued = staleState.alerts(now)
        assertTrue(staleQueued.single().body.contains(Words(Language.EN).stale))
        assertEquals(staleQueued, staleState.dueAlerts(staleQueued, resumed))
        val stalePaused = household(place = stalePlace.copy(pausedUntil = day + 14 * HOUR))
        assertTrue(stalePaused.dueAlerts(staleQueued, resumed).isEmpty())
        val staleQuiet =
            household(place = stalePlace.copy(quietStart = 13 * 60, quietEnd = 14 * 60))
        assertTrue(staleQuiet.dueAlerts(staleQueued, resumed).isEmpty())

        val laterOutage = Outage("later", day + 18 * HOUR, day + 19 * HOUR)
        val laterSchedule = Schedule(1, day + 16 * HOUR, day, nextDay, listOf(laterOutage))
        val endingPausePlace =
            Place(
                Feed(laterSchedule, SyncStatus.FRESH),
                offsets = setOf(30, 5),
                pausedUntil = day + 17 * HOUR,
            )
        val endingPauseState = household(place = endingPausePlace)
        val laterQueued = endingPauseState.alerts(day + 16 * HOUR)
        assertEquals(
            listOf(day + 17 * HOUR + 30 * MINUTE, day + 17 * HOUR + 55 * MINUTE),
            laterQueued.map { it.at },
        )
        val recovered = laterQueued.first { it.at == day + 17 * HOUR + 30 * MINUTE }
        assertEquals(
            listOf(recovered),
            endingPauseState.dueAlerts(laterQueued, day + 17 * HOUR + 30 * MINUTE + 1_000),
        )
        assertEquals(day + 17 * HOUR, endingPauseState.places.single().pausedUntil)
    }

    @Test
    fun quietAndPausePersistRoundTripAndRemainBackwardCompatible() {
        val legacyJson =
            """{"language":"EN","places":[{"feed":{"schedule":{"revision":1,"checkedAt":${day + 11 * HOUR},"from":$day,"until":$nextDay,"outages":[{"id":"home","start":${day + 14 * HOUR},"end":${day + 16 * HOUR}}]},"status":"FRESH"},"offsets":[30,5]}],"notify":true}"""
        val legacy = Json.decodeFromString<Household>(legacyJson)
        val legacyPlace = legacy.places.single()
        assertNull(legacyPlace.quietStart)
        assertNull(legacyPlace.quietEnd)
        assertNull(legacyPlace.pausedUntil)
        assertNull(legacyPlace.quietWindow())
        assertEquals(
            Household(language = Language.EN, places = listOf(fresh), notify = true).alerts(now),
            legacy.alerts(now),
        )

        val pausedUntil = now + 2 * HOUR
        val modernPlace =
            fresh.copy(
                quietStart = 22 * 60,
                quietEnd = 7 * 60,
                pausedUntil = pausedUntil,
                name = "Villa",
            )
        val modern =
            Household(
                language = Language.EN,
                places = listOf(modernPlace, fresh),
                notify = true,
            )
        val restored = Json.decodeFromString<Household>(Json.encodeToString(modern))
        assertEquals(modernPlace, restored.places[0])
        assertEquals(fresh, restored.places[1])
        assertEquals(modern.alerts(now), restored.alerts(now))

        val equalWindow = household(place = fresh.copy(quietStart = 22 * 60, quietEnd = 22 * 60))
        assertNull(equalWindow.places.single().quietWindow())
        assertEquals(household().alerts(now), equalWindow.alerts(now))
        val outOfRange = household(place = fresh.copy(quietStart = -1, quietEnd = 1440))
        assertNull(outOfRange.places.single().quietWindow())
        assertEquals(household().alerts(now), outOfRange.alerts(now))

        val twoHomes =
            Household(
                language = Language.TR,
                places = listOf(fresh, fresh.copy(name = "Second")),
                notify = true,
            )
        val quiet = twoHomes.withQuietHours(0, 22 * 60, 7 * 60)
        assertEquals(22 * 60, quiet.places[0].quietStart)
        assertEquals(7 * 60, quiet.places[0].quietEnd)
        assertEquals(twoHomes.places[1], quiet.places[1])
        assertEquals(Language.TR, quiet.language)
        assertTrue(quiet.notify)
        assertEquals(quiet, quiet.withQuietHours(0, 22 * 60, 22 * 60))
        assertEquals(quiet, quiet.withQuietHours(0, -1, 60))
        assertEquals(quiet, quiet.withQuietHours(0, 60, null))
        assertEquals(quiet, quiet.withQuietHours(5, 60, 120))
        assertNull(quiet.withQuietHours(0, null, null).places[0].quietStart)
        assertNull(quiet.withQuietHours(0, null, null).places[0].quietEnd)
        assertEquals(twoHomes.places[1], quiet.withQuietHours(0, null, null).places[1])
        assertNull(quiet.withQuietHours(0, null, null).places[1].quietStart)
    }

    @Test
    fun acceptedSyncPreservesQuietPauseAndStillSendsScheduleChangeAlert() = runTest {
        val device = Device()
        val initialOutage = Outage("old", NOW + HOUR, NOW + 2 * HOUR)
        val initialSchedule =
            Schedule(1, NOW - 30 * MINUTE, NOW - DAY, NOW + 7 * DAY, listOf(initialOutage))
        val reminderMinute = tehranMinuteOfDay(NOW + 4 * HOUR + 30 * MINUTE)
        val quietStart = (reminderMinute + 60) % QUIET_MINUTES_PER_DAY
        val quietEnd = (reminderMinute + 120) % QUIET_MINUTES_PER_DAY
        val place =
            Place(
                Feed(initialSchedule, SyncStatus.FRESH),
                offsets = setOf(30, 5),
                account = Account("sample", BILL_A),
                lastBackgroundSync = 7L,
                name = "Villa",
                quietStart = quietStart,
                quietEnd = quietEnd,
                pausedUntil = NOW + 2 * HOUR,
            )
        val state = Household(language = Language.EN, places = listOf(place), notify = true)
        save(device, state)
        assertTrue(device.alerts.isEmpty())

        val newOutage = Outage("new", NOW + 5 * HOUR, NOW + 6 * HOUR)
        val newSchedule = Schedule(2, NOW, NOW - DAY, NOW + 7 * DAY, listOf(newOutage))
        syncWithFetcher(device, background = true) { _, _ ->
            FetchResult(Update.Snapshot(newSchedule))
        }

        val saved = load(device)
        val restored = saved.places.single()
        assertEquals(quietStart, restored.quietStart)
        assertEquals(quietEnd, restored.quietEnd)
        assertEquals(NOW + 2 * HOUR, restored.pausedUntil)
        assertEquals("Villa", restored.name)
        assertEquals(BILL_A, restored.billId)
        assertEquals("sample", restored.account?.token)
        assertEquals(NOW, restored.lastBackgroundSync)
        assertEquals(newSchedule, restored.feed.schedule)
        assertEquals(SyncStatus.FRESH, restored.feed.status)
        assertNull(restored.issue)
        assertEquals(1, device.changes)
        assertEquals(
            restored.scheduledReminders(NOW - DAY).map { "0-${it.id}" },
            device.alerts.map { it.id },
        )
        assertEquals(2, device.alerts.size)
    }

    @Test
    fun quietAndPauseLabelsAndSummariesAreLocalizedForAllLanguages() {
        val until = day + 14 * HOUR + 30 * MINUTE
        fun distinct(selector: (Words) -> String) {
            val values = Language.entries.map { selector(Words(it)) }
            assertTrue(values.all { it.isNotBlank() }, values.toString())
            assertEquals(3, values.toSet().size, values.toString())
        }
        distinct { it.quietHoursTitle }
        distinct { it.quietHoursEnable }
        distinct { it.quietShort }
        distinct { it.quietFrom }
        distinct { it.quietTo }
        distinct { it.quietApply }
        distinct { it.quietInvalid }
        distinct { it.quietSame }
        distinct { it.quietScope }
        distinct { it.quietCollapsed }
        distinct { it.quietExpanded }
        distinct { it.quietExpand }
        distinct { it.quietCollapse }
        distinct { it.pause8Hours }
        distinct { it.pause24Hours }
        distinct { it.resumeReminders }
        distinct { it.pausedUntil }

        val fa = Words(Language.FA)
        val en = Words(Language.EN)
        val tr = Words(Language.TR)
        assertEquals("۲۲:۰۰", fa.quietClock(22 * 60))
        assertEquals("۰۰:۰۰", fa.quietClock(0))
        assertEquals("07:05", en.quietClock(7 * 60 + 5))
        assertEquals("07:05", tr.quietClock(7 * 60 + 5))
        assertEquals(
            "\u2066${fa.quietClock(22 * 60)}\u2069${fa.to}\u2066${fa.quietClock(7 * 60)}\u2069",
            fa.quietRange(22 * 60, 7 * 60),
        )
        for (w in listOf(fa, en, tr)) {
            assertEquals(
                w.pausedUntil.replace("{0}", "${w.date(tehranDate(until))} ${w.time(until)}"),
                w.pauseUntilLabel(until),
            )
            assertEquals(w.off, quietHoursSummary(w, Place(Feed()), now))
        }

        val quietPlace = Place(Feed(), quietStart = 22 * 60, quietEnd = 7 * 60)
        val pausedPlace = Place(Feed(), pausedUntil = until)
        val bothPlace = Place(Feed(), quietStart = 22 * 60, quietEnd = 7 * 60, pausedUntil = until)
        val quietText = "${en.quietShort} ${en.quietRange(22 * 60, 7 * 60)}"
        assertEquals(quietText, quietHoursSummary(en, quietPlace, now))
        assertEquals(en.pauseUntilLabel(until), quietHoursSummary(en, pausedPlace, now))
        assertEquals(
            "$quietText · ${en.pauseUntilLabel(until)}",
            quietHoursSummary(en, bothPlace, now),
        )
        assertEquals(en.off, quietHoursSummary(en, Place(Feed(), pausedUntil = now), now))
        assertEquals(en.off, quietHoursSummary(en, Place(Feed(), pausedUntil = now - 1), now))
        val faSummary = quietHoursSummary(fa, bothPlace, now)
        assertTrue(faSummary.contains("۲۲:۰۰"))
        assertTrue(faSummary.contains("۰۷:۰۰"))
        assertTrue(faSummary.contains(fa.pauseUntilLabel(until)))
        assertTrue(tr.quietScope.isNotBlank())
    }

    private companion object {
        const val MINUTE = 60_000L
        const val HOUR = 60 * MINUTE
        const val DAY = 24 * HOUR
        const val NOW = 1_800_000_000_000L
        const val BILL_A = "1111111111111"
    }
}
