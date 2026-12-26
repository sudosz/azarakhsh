package io.github.sudosz.azarakhsh

import kotlin.test.*
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

class ManualHomesTest {
    private class Device(initial: String? = null) : Platform {
        var data: String? = initial
        var alerts = emptyList<Alert>()
        var changes = 0
        val changeDetails = mutableListOf<Pair<String, String>>()
        override val canConnect = true

        override fun enabled() = true

        override fun read() = data

        override fun save(value: String) {
            data = value
        }

        override fun schedule(alerts: List<Alert>) {
            this.alerts = alerts
        }

        override fun requestNotifications() = Unit

        override fun test(title: String, body: String) {
            changes++
            changeDetails += title to body
        }
    }

    private val zone = TimeZone.of("Asia/Tehran")
    private val saturday = "2026-07-11"

    private fun at(date: String, hour: Int, minute: Int = 0): Long =
        LocalDateTime(LocalDate.parse(date), LocalTime(hour, minute))
            .toInstant(zone)
            .toEpochMilliseconds()

    private fun fixedNow(): Long = at(saturday, 10)

    private fun weeklySchedule(interval: ManualInterval = ManualInterval(14 * 60, 16 * 60)) =
        ManualSchedule(weekly = listOf(WeeklyInterval(setOf(6), interval)))

    private fun singleSchedule(
        date: String = saturday,
        interval: ManualInterval = ManualInterval(14 * 60, 16 * 60),
    ) = ManualSchedule(dated = listOf(DatedInterval(date, interval)))

    private fun windowsOn(outages: List<Outage>, date: String): List<Pair<Long, Long>> =
        outages.filter { tehranDate(it.start).toString() == date }.map { it.start to it.end }

    @Test
    fun legacyJsonDefaultsManualFieldsAndPersistsDefinitionsWithoutGeneratedSchedule() {
        val now = fixedNow()
        val legacy =
            """{"language":"EN","notify":true,"places":[{"feed":{"schedule":{"revision":1,"checkedAt":${now - HOUR},"from":${at(saturday, 0)},"until":${at("2026-07-12", 0)},"outages":[{"id":"provider","start":${at(saturday, 14)},"end":${at(saturday, 16)}}]},"status":"FRESH"},"offsets":[30,5]}]}"""
        val decoded = Json.decodeFromString<Household>(legacy)
        val legacyPlace = decoded.places.single()
        assertNull(legacyPlace.manualSchedule)
        assertFalse(legacyPlace.useManual)
        assertFalse(legacyPlace.manualReminders)
        assertEquals(2, decoded.alerts(now).size)
        assertTrue(decoded.alerts(now).all { it.title.startsWith(Words(Language.EN).next) })
        assertEquals(decoded, Json.decodeFromString<Household>(Json.encodeToString(decoded)))

        val manualState =
            Household(language = Language.EN, notify = true)
                .addManualHome("Cellar", weeklySchedule())
                .withManualReminders(0, true)
        val device = Device()
        save(device, manualState)
        val raw = assertNotNull(device.data)
        assertTrue(raw.contains("manualSchedule"))
        assertFalse(raw.contains("manual:"))
        val restored = load(device)
        assertEquals(manualState, restored)
        assertEquals(weeklySchedule(), restored.places.single().manualSchedule)
        assertTrue(restored.places.single().useManual)
        assertTrue(restored.places.single().manualReminders)
    }

    @Test
    fun validationRejectsMalformedDefinitionsAndAcceptsOvernight() {
        assertTrue(ManualSchedule().isValid())
        assertTrue(weeklySchedule().isValid())
        assertTrue(
            ManualSchedule(
                    weekly =
                        listOf(
                            WeeklyInterval(
                                setOf(1, 7),
                                ManualInterval(23 * 60, 60, overnight = true),
                            ),
                        ),
                    dated = listOf(DatedInterval("2026-07-12", ManualInterval(60, 120))),
                    overrides = listOf(DayOverride("2026-07-13", emptyList())),
                )
                .isValid(),
        )
        assertTrue(
            ManualSchedule(
                    dated = listOf(DatedInterval("2026-07-12", ManualInterval(60, 1440))),
                )
                .isValid(),
        )

        val invalid =
            listOf(
                ManualSchedule(version = 2),
                ManualSchedule(
                    weekly = listOf(WeeklyInterval(emptySet(), ManualInterval(60, 120))),
                ),
                ManualSchedule(
                    weekly = listOf(WeeklyInterval(setOf(0), ManualInterval(60, 120))),
                ),
                ManualSchedule(
                    weekly = listOf(WeeklyInterval(setOf(8), ManualInterval(60, 120))),
                ),
                ManualSchedule(weekly = listOf(WeeklyInterval(setOf(1), ManualInterval(60, 60)))),
                ManualSchedule(
                    weekly = listOf(WeeklyInterval(setOf(1), ManualInterval(-1, 120))),
                ),
                ManualSchedule(
                    weekly = listOf(WeeklyInterval(setOf(1), ManualInterval(60, 1441))),
                ),
                ManualSchedule(
                    weekly = listOf(WeeklyInterval(setOf(1), ManualInterval(23 * 60, 60))),
                ),
                ManualSchedule(
                    weekly =
                        listOf(
                            WeeklyInterval(
                                setOf(1),
                                ManualInterval(60, 23 * 60, overnight = true),
                            ),
                        ),
                ),
                ManualSchedule(dated = listOf(DatedInterval("2026-7-11", ManualInterval(60, 120)))),
                ManualSchedule(
                    dated = listOf(DatedInterval("2026-02-30", ManualInterval(60, 120))),
                ),
                ManualSchedule(
                    dated = listOf(DatedInterval("2026-07-11", ManualInterval(120, 60))),
                ),
                ManualSchedule(
                    overrides = listOf(DayOverride("2026-07-11", listOf(ManualInterval(60, 60)))),
                ),
                ManualSchedule(
                    overrides =
                        listOf(
                            DayOverride("2026-07-11", emptyList()),
                            DayOverride("2026-07-11", emptyList()),
                        ),
                ),
            )
        invalid.forEachIndexed { index, schedule ->
            assertFalse(schedule.isValid(), "invalid schedule $index")
        }
    }

    @Test
    fun manualFeedProjectsRollingTehranWindowsWithStableDeduplicatedIds() {
        val schedule =
            ManualSchedule(
                weekly = listOf(WeeklyInterval(setOf(6), ManualInterval(14 * 60, 16 * 60))),
                dated =
                    listOf(
                        DatedInterval("2026-07-11", ManualInterval(14 * 60, 16 * 60)),
                        DatedInterval("2026-07-12", ManualInterval(9 * 60, 10 * 60)),
                        DatedInterval("2026-07-13", ManualInterval(11 * 60, 12 * 60)),
                    ),
                overrides =
                    listOf(
                        DayOverride("2026-07-12", listOf(ManualInterval(18 * 60, 19 * 60))),
                        DayOverride("2026-07-18", emptyList()),
                    ),
            )
        assertTrue(schedule.isValid())
        val now = fixedNow()
        val feed = schedule.manualFeed(now)
        assertEquals(SyncStatus.UNKNOWN, feed.status)
        val generated = assertNotNull(feed.schedule)
        assertTrue(generated.isValid())
        assertEquals(
            listOf(at("2026-07-11", 14) to at("2026-07-11", 16)),
            windowsOn(generated.outages, "2026-07-11"),
        )
        assertEquals(
            listOf(at("2026-07-12", 18) to at("2026-07-12", 19)),
            windowsOn(generated.outages, "2026-07-12"),
        )
        assertEquals(
            listOf(at("2026-07-13", 11) to at("2026-07-13", 12)),
            windowsOn(generated.outages, "2026-07-13"),
        )
        assertTrue(windowsOn(generated.outages, "2026-07-18").isEmpty())
        assertEquals(
            listOf(at("2026-07-25", 14) to at("2026-07-25", 16)),
            windowsOn(generated.outages, "2026-07-25"),
        )
        assertTrue(generated.outages.all { it.id == "manual:${it.start}:${it.end}" })
        assertEquals(generated.outages.size, generated.outages.map { it.id }.toSet().size)

        val later = assertNotNull(schedule.manualFeed(now + 2 * HOUR).schedule)
        assertEquals(generated.outages.map { it.id }, later.outages.map { it.id })
        val nextDay = assertNotNull(schedule.manualFeed(now + 24 * HOUR).schedule)
        val nextDayIds = nextDay.outages.map { it.id }.toSet()
        assertTrue(generated.outages.all { it.id in nextDayIds })

        val overnight =
            ManualSchedule(
                weekly =
                    listOf(
                        WeeklyInterval(
                            setOf(6),
                            ManualInterval(23 * 60, 60, overnight = true),
                        ),
                    ),
            )
        val overnightWindow =
            assertNotNull(overnight.manualFeed(now).schedule).outages.single {
                tehranDate(it.start) == LocalDate.parse("2026-07-11")
            }
        assertEquals(at("2026-07-11", 23), overnightWindow.start)
        assertEquals(at("2026-07-12", 1), overnightWindow.end)

        val selected = Place(Feed(), manualSchedule = schedule, useManual = true)
        assertEquals(generated.outages, selected.effectiveFeed(now).schedule?.outages)
        assertEquals(SyncStatus.UNKNOWN, selected.effectiveFeed(now).status)
        val invalid = ManualSchedule(version = 2, weekly = weeklySchedule().weekly)
        val invalidPlace = Place(Feed(), manualSchedule = invalid, useManual = true)
        assertEquals(Feed(), invalidPlace.effectiveFeed(now))
        assertTrue(invalidPlace.scheduledAlerts(now).isEmpty())
    }

    @Test
    fun manualAlertsRequireOptInAndNotifyAndNeverUseProviderStaleClaims() {
        val now = fixedNow()
        val en = Words(Language.EN)
        val place =
            Place(
                Feed(),
                offsets = setOf(30, 5),
                name = "Cellar",
                manualSchedule = singleSchedule(),
                useManual = true,
            )
        val state = Household(language = Language.EN, places = listOf(place), notify = true)
        assertTrue(state.alerts(now).isEmpty())
        assertTrue(place.scheduledAlerts(now).isEmpty())

        val enabled = state.withManualReminders(0, true)
        assertTrue(enabled.copy(notify = false).alerts(now).isEmpty())
        val alerts = enabled.alerts(now)
        assertEquals(2, alerts.size)
        assertEquals(listOf(at(saturday, 13, 30), at(saturday, 13, 55)), alerts.map { it.at })
        assertTrue(alerts.all { it.title.startsWith(en.manualTitle) })
        assertTrue(alerts.all { it.title.endsWith(" · Cellar") })
        assertTrue(alerts.all { it.body.contains(en.manualTitle) })
        assertTrue(alerts.none { it.body.contains(en.stale) || it.title.contains(en.stale) })

        val sources = Language.entries.map { Words(it).manualTitle }
        assertEquals(3, sources.toSet().size)
        for (language in Language.entries) {
            val words = Words(language)
            val localized =
                Household(language = language, places = listOf(place), notify = true)
                    .withManualReminders(0, true)
            val alert = localized.alerts(now).first()
            assertTrue(alert.title.startsWith(words.manualTitle), language.name)
            assertFalse(alert.title.contains(words.stale), language.name)
            assertFalse(alert.body.contains(words.stale), language.name)
        }

        val invalid =
            Place(
                Feed(),
                manualSchedule = ManualSchedule(version = 9),
                useManual = true,
                manualReminders = true,
            )
        assertTrue(Household(places = listOf(invalid), notify = true).alerts(now).isEmpty())
    }

    @Test
    fun manualAlertsRespectQuietHoursPauseOffsetsEndAndBriefing() {
        val now = fixedNow()
        val en = Words(Language.EN)
        val place =
            Place(
                Feed(),
                offsets = setOf(30),
                name = "Cellar",
                manualSchedule = singleSchedule(),
                useManual = true,
                manualReminders = true,
                remindAtEnd = true,
            )
        val state = Household(language = Language.EN, places = listOf(place), notify = true)
        val alerts = state.alerts(now)
        assertEquals(2, alerts.size)
        val end = alerts.single { it.id.endsWith(":$END_REMINDER_SUFFIX") }
        assertEquals(at(saturday, 16), end.at)
        assertEquals(
            "${en.manualTitle} · ${en.scheduledWindowEnded} · Cellar",
            end.title,
        )
        val outage = assertNotNull(place.effectiveFeed(now).schedule).outages.single()
        assertEquals(en.manualEndReminderBody(outage), end.body)
        assertTrue(end.body.contains(en.notRestoredProof))
        assertFalse(end.body.contains(en.checked))
        assertFalse(end.body.contains(en.stale))

        val quiet =
            state.copy(
                places = listOf(place.copy(quietStart = 13 * 60 + 20, quietEnd = 13 * 60 + 40)),
            )
        assertEquals(listOf(end.at), quiet.alerts(now).map { it.at })

        val paused = state.copy(places = listOf(place.copy(pausedUntil = at(saturday, 14))))
        assertEquals(listOf(end.at), paused.alerts(now).map { it.at })
        val boundary = state.copy(places = listOf(place.copy(pausedUntil = at(saturday, 13, 30))))
        assertEquals(
            listOf(at(saturday, 13, 30), at(saturday, 16)),
            boundary.alerts(now).map { it.at },
        )

        val briefingState =
            Household(
                language = Language.EN,
                notify = true,
                places =
                    listOf(
                        Place(
                            Feed(),
                            offsets = emptySet(),
                            name = "Cellar",
                            manualSchedule =
                                singleSchedule(
                                    date = "2026-07-12",
                                    interval = ManualInterval(9 * 60, 10 * 60),
                                ),
                            useManual = true,
                            manualReminders = true,
                            eveningBriefing = true,
                        ),
                    ),
            )
        val briefing = briefingState.alerts(now).single()
        assertEquals(at(saturday, 20), briefing.at)
        assertTrue(briefing.id.contains(BRIEFING_REMINDER_PREFIX))
        assertEquals(
            "${en.manualTitle} · ${en.tomorrowOutagesTitle} · Cellar",
            briefing.title,
        )
        assertTrue(briefing.body.startsWith("${en.manualTitle} · "))
        assertFalse(briefing.body.contains(en.stale))
    }

    @Test
    fun manualSelectionKeepsProviderDataAndAlertsIndependentIncludingOffline() {
        val now = fixedNow()
        val en = Words(Language.EN)
        val providerWindow = Outage("provider", at(saturday, 18), at(saturday, 19))
        val providerSchedule =
            Schedule(
                7,
                now - HOUR,
                at(saturday, 0),
                at("2026-07-12", 0),
                listOf(providerWindow),
            )
        val providerPlace =
            Place(
                Feed(providerSchedule, SyncStatus.FRESH),
                offsets = setOf(10),
                account = Account("token", BILL_A),
                lastBackgroundSync = 99L,
                name = "Grid",
            )
        val manual = singleSchedule()
        val state =
            Household(language = Language.EN, notify = true, places = listOf(providerPlace))
                .withManualSchedule(0, manual)
                .withManualReminders(0, true)
        val selected = state.places.single()
        assertEquals(providerPlace.feed, selected.feed)
        assertEquals(providerPlace.account, selected.account)
        assertEquals(providerPlace.billId, selected.billId)
        assertTrue(selected.useManual)
        assertEquals(manual, selected.manualSchedule)

        val manualAlerts = state.alerts(now)
        assertEquals(1, manualAlerts.size)
        assertTrue(manualAlerts.single().id.startsWith("0-manual:"))
        assertTrue(manualAlerts.none { it.id.contains("provider") })
        assertEquals(manualAlerts, state.copy(offline = true).alerts(now))

        val provider = state.withProviderSchedule(0)
        assertFalse(provider.places.single().useManual)
        assertEquals(manual, provider.places.single().manualSchedule)
        assertTrue(provider.places.single().manualReminders)
        assertEquals(providerPlace.feed, provider.places.single().feed)
        assertEquals(providerPlace.account, provider.places.single().account)
        val providerAlerts = provider.alerts(now)
        assertEquals(1, providerAlerts.size)
        assertTrue(providerAlerts.single().id.contains("provider"))
        assertTrue(providerAlerts.single().title.startsWith(en.next))
        assertFalse(providerAlerts.single().body.contains(en.manualTitle))
        assertEquals(providerAlerts, provider.withManualReminders(0, false).alerts(now))
    }

    @Test
    fun helpersAreAdditivePreserveInactiveRulesAndValidate() {
        val provider = Place(Feed(), account = Account("t", BILL_A), name = "Original")
        val state = Household(places = listOf(provider), notify = true)
        val added = state.addManualHome("Cellar", weeklySchedule())
        assertEquals(2, added.places.size)
        assertEquals(provider, added.places[0])
        val manualPlace = added.places[1]
        assertEquals("Cellar", manualPlace.name)
        assertEquals(weeklySchedule(), manualPlace.manualSchedule)
        assertTrue(manualPlace.useManual)
        assertFalse(manualPlace.manualReminders)
        assertNull(manualPlace.account)
        assertEquals(Feed(), manualPlace.feed)

        assertSame(state, state.addManualHome("Bad", ManualSchedule(version = 2)))
        assertSame(state, state.withManualSchedule(-1, weeklySchedule()))
        assertSame(state, state.withManualSchedule(2, weeklySchedule()))
        assertSame(state, state.withManualSchedule(0, ManualSchedule(version = 2)))

        val selected = state.withManualSchedule(0, weeklySchedule())
        assertEquals(provider.feed, selected.places[0].feed)
        assertEquals(provider.account, selected.places[0].account)
        assertTrue(selected.places[0].useManual)
        assertSame(selected, selected.withManualSchedule(0, weeklySchedule()))

        val reminders = selected.withManualReminders(0, true)
        assertTrue(reminders.places[0].manualReminders)
        assertSame(reminders, reminders.withManualReminders(0, true))
        assertSame(reminders, reminders.withManualReminders(5, false))

        val providerAgain = reminders.withProviderSchedule(0)
        assertFalse(providerAgain.places[0].useManual)
        assertEquals(weeklySchedule(), providerAgain.places[0].manualSchedule)
        assertTrue(providerAgain.places[0].manualReminders)
        assertEquals(provider.feed, providerAgain.places[0].feed)
        assertEquals(provider.account, providerAgain.places[0].account)
        assertSame(providerAgain, providerAgain.withProviderSchedule(0))
    }

    @Test
    fun editingCancelingOrDisablingManualHomeDropsStaleQueuedAlerts() = runTest {
        val base = nowMs()
        val tomorrow = tehranDate(base).plus(1, DateTimeUnit.DAY).toString()
        val scheduleA =
            singleSchedule(
                date = tomorrow,
                interval = ManualInterval(14 * 60, 16 * 60),
            )
        val scheduleB =
            singleSchedule(
                date = tomorrow,
                interval = ManualInterval(15 * 60, 17 * 60),
            )
        val device = Device()
        val initial =
            Household(language = Language.EN, notify = true)
                .addManualHome("Cellar", scheduleA)
                .withManualReminders(0, true)
        save(device, initial)
        val queued = device.alerts
        assertEquals(2, queued.size)
        val oldAlert = queued.first()
        val late = oldAlert.at + 1000
        assertEquals(listOf(oldAlert), initial.dueAlerts(queued, late))

        val edited = initial.withManualSchedule(0, scheduleB)
        save(device, edited)
        assertTrue(device.alerts.none { it.id == oldAlert.id })
        assertEquals(2, device.alerts.size)
        assertTrue(edited.dueAlerts(queued, late).isEmpty())

        val canceled =
            edited.withManualSchedule(
                0,
                ManualSchedule(
                    dated = scheduleB.dated,
                    overrides = listOf(DayOverride(tomorrow, emptyList())),
                ),
            )
        save(device, canceled)
        assertTrue(device.alerts.isEmpty())
        assertTrue(canceled.dueAlerts(queued, late).isEmpty())

        val disabled = initial.withManualReminders(0, false)
        save(device, disabled)
        assertTrue(device.alerts.isEmpty())
        assertTrue(disabled.dueAlerts(queued, late).isEmpty())

        val provider = initial.withProviderSchedule(0)
        save(device, provider)
        assertTrue(device.alerts.isEmpty())
        assertTrue(provider.dueAlerts(queued, late).isEmpty())
    }

    @Test
    fun manualSchedulesSkipProviderCallsRefreshAndNoticesIncludingInflightSwitch() = runTest {
        val now = fixedNow()
        val providerWindow = Outage("old", at(saturday, 18), at(saturday, 19))
        val providerSchedule =
            Schedule(
                1,
                now - HOUR,
                at(saturday, 0),
                at("2026-07-12", 0),
                listOf(providerWindow),
            )
        val providerPlace =
            Place(
                Feed(providerSchedule, SyncStatus.FRESH),
                offsets = setOf(10),
                account = Account("t", BILL_A),
                lastBackgroundSync = 55L,
                name = "Grid",
                detailedChangeNotices = true,
            )
        val manual = singleSchedule()
        val selected =
            Household(language = Language.EN, notify = true, places = listOf(providerPlace))
                .withManualSchedule(0, manual)
                .withManualReminders(0, true)
        assertFalse(selected.needsRefresh(now))
        val staleProvider = providerPlace.copy(feed = Feed(null, SyncStatus.UNKNOWN))
        assertTrue(Household(places = listOf(staleProvider)).needsRefresh(now))
        assertFalse(
            Household(
                    places =
                        listOf(
                            staleProvider.copy(manualSchedule = manual, useManual = true),
                        ),
                )
                .needsRefresh(now),
        )

        val localDevice = Device()
        save(localDevice, selected)
        var fetchCalls = 0
        syncWithFetcher(localDevice, background = true, clock = { now }) { _, _ ->
            fetchCalls++
            FetchResult(Update.Snapshot(providerSchedule.copy(revision = 2, checkedAt = now)))
        }
        assertEquals(0, fetchCalls)
        val restored = load(localDevice)
        val selectedPlace = selected.places.single()
        val restoredPlace = restored.places.single()
        assertEquals(Json.encodeToString(selected), Json.encodeToString(restored))
        assertEquals(selectedPlace.account?.token, restoredPlace.account?.token)
        assertEquals(selectedPlace.account?.bill, restoredPlace.account?.bill)
        assertEquals(0, localDevice.changes)
        assertTrue(localDevice.changeDetails.isEmpty())

        val switchDevice = Device()
        save(
            switchDevice,
            Household(language = Language.EN, notify = true, places = listOf(providerPlace)),
        )
        var switched = false
        syncWithFetcher(switchDevice, background = true, clock = { now }) { _, _ ->
            val current = load(switchDevice)
            save(
                switchDevice,
                current.withManualSchedule(0, manual).withManualReminders(0, true),
            )
            switched = true
            val replacement = Outage("new", at(saturday, 20), at(saturday, 21))
            FetchResult(
                Update.Snapshot(
                    providerSchedule.copy(
                        revision = 2,
                        checkedAt = now,
                        outages = listOf(replacement),
                    ),
                ),
            )
        }
        assertTrue(switched)
        val after = load(switchDevice).places.single()
        assertTrue(after.useManual)
        assertEquals(manual, after.manualSchedule)
        assertTrue(after.manualReminders)
        assertEquals(providerSchedule, after.feed.schedule)
        assertEquals(providerPlace.feed.status, after.feed.status)
        assertEquals(providerPlace.account?.token, after.account?.token)
        assertEquals(providerPlace.account?.bill, after.account?.bill)
        assertEquals(55L, after.lastBackgroundSync)
        assertEquals(0, switchDevice.changes)
        assertTrue(switchDevice.changeDetails.isEmpty())
    }

    @Test
    fun manualAlertsRefreshAndLateRecoveryWorkOfflineWithoutProviderSync() = runTest {
        val base = nowMs()
        val tomorrow = tehranDate(base).plus(1, DateTimeUnit.DAY).toString()
        val schedule =
            singleSchedule(
                date = tomorrow,
                interval = ManualInterval(14 * 60, 16 * 60),
            )
        val device = Device()
        val state =
            Household(language = Language.EN, notify = true)
                .copy(offline = true)
                .addManualHome("Cellar", schedule)
                .withManualReminders(0, true)
        save(device, state)
        val queued = device.alerts
        assertTrue(queued.isNotEmpty())
        assertTrue(queued.all { it.title.startsWith(Words(Language.EN).manualTitle) })
        assertTrue(queued.none { it.body.contains(Words(Language.EN).stale) })

        refresh(device)
        assertEquals(queued, device.alerts)
        val first = queued.first()
        assertEquals(listOf(first), state.dueAlerts(queued, first.at + 500))
        assertEquals(0, device.changes)
        assertTrue(device.changeDetails.isEmpty())
    }

    @Test
    fun manualRemindersHealthSnoozeCountdownAndWatchUseSelectedSource() {
        val now = fixedNow()
        val place =
            Place(
                Feed(),
                offsets = setOf(30),
                name = "Cellar",
                manualSchedule = singleSchedule(),
                useManual = true,
                manualReminders = true,
                allowSnooze = true,
                showCountdown = true,
                showWindowCountdown = true,
            )
        val state =
            Household(
                language = Language.EN,
                places = listOf(place),
                notify = true,
                watchReminders = true,
            )
        val reminder = place.scheduledReminders(now).single()
        assertEquals(at(saturday, 13, 30), reminder.at)
        val alert = state.alerts(now).single()
        assertEquals(alert.at, reminder.at)
        assertNotNull(state.planSnooze(alert, alert.at))
        assertEquals(at(saturday, 14), state.countdownTarget(alert, alert.at))
        val watch = state.watchReminderPlan(now)
        assertTrue(watch.enabled)
        assertTrue(watch.reminders.any { it.at == reminder.at })

        val info = reminderHealth(Device(), state, 0, now)!!
        assertEquals(ReminderHealthStatus.NEXT, info.status)
        assertTrue(info.manual)
        assertFalse(info.stale)
        assertEquals(reminder.at, info.next?.at)
        assertEquals(
            listOf("Next planned reminder · 11 Jul 2026 13:30", "Manual schedule"),
            reminderHealthLines(Words(Language.EN), info),
        )
        assertEquals(
            ReminderHealthStatus.NEXT,
            reminderHealth(Device(), state.copy(offline = true), 0, now)?.status,
        )
        val withProviderMetadata =
            state.copy(
                places =
                    listOf(
                        place.copy(
                            feed = Feed(null, SyncStatus.STALE),
                            lastBackgroundSync = 123L,
                        ),
                    ),
            )
        val metadataInfo = reminderHealth(Device(), withProviderMetadata, 0, now)!!
        assertEquals(ReminderHealthStatus.NEXT, metadataInfo.status)
        assertNull(metadataInfo.lastBackgroundSync)
        assertTrue(
            reminderHealthLines(Words(Language.EN), metadataInfo).none {
                it.contains("Last background sync") || it.contains("Out of date")
            },
        )

        val offInfo =
            reminderHealth(
                Device(),
                state.withManualReminders(0, false),
                0,
                now,
            )!!
        assertEquals(ReminderHealthStatus.NO_TIMING, offInfo.status)
        assertTrue(offInfo.manualRemindersOff)
        val offLines = reminderHealthLines(Words(Language.EN), offInfo)
        assertTrue(offLines.contains(Words(Language.EN).manualRemindersOff))
        assertTrue(offLines.contains(Words(Language.EN).manualTitle))
    }

    @Test
    fun manualScheduleFlowsThroughCalendarShareWidgetOfflineWithProvenance() {
        val now = fixedNow()
        val providerWindow = Outage("provider-secret", at(saturday, 18), at(saturday, 19))
        val providerSchedule =
            Schedule(
                1,
                now - HOUR,
                at(saturday, 0),
                at("2026-07-12", 0),
                listOf(providerWindow),
            )
        val manualPlace =
            Place(
                Feed(providerSchedule, SyncStatus.STALE),
                offsets = setOf(30),
                account = Account("SECRET-TOKEN", BILL_A),
                lastBackgroundSync = 123L,
                name = "Cellar",
                manualSchedule = singleSchedule(),
                useManual = true,
                manualReminders = true,
            )
        val state =
            Household(language = Language.EN, notify = true, places = listOf(manualPlace))
                .copy(offline = true)
        val en = Words(Language.EN)

        val snapshot = assertNotNull(state.calendarSnapshot(0, now))
        val physicalLines = snapshot.content.removeSuffix("\r\n").split("\r\n")
        assertTrue(physicalLines.all { it.encodeToByteArray().size <= ICS_MAX_LINE_OCTETS })
        val logicalLines = snapshot.content.replace("\r\n ", "").removeSuffix("\r\n").split("\r\n")
        assertTrue(
            logicalLines.contains(
                "SUMMARY:" + escapeIcsText(en.calendarEventSummary(false, manual = true)),
            ),
        )
        assertTrue(
            logicalLines.contains(
                "DESCRIPTION:" + escapeIcsText(en.calendarEventDescription(false, manual = true)),
            ),
        )
        assertTrue(snapshot.content.contains("DTSTART:${formatIcsUtc(at(saturday, 14))}"))
        assertFalse(snapshot.content.contains("DTSTART:${formatIcsUtc(at(saturday, 18))}"))
        assertFalse(snapshot.content.contains("Cellar"))
        assertFalse(snapshot.content.contains("SECRET-TOKEN"))
        assertFalse(snapshot.content.contains(BILL_A))
        assertFalse(snapshot.content.contains("fresh", ignoreCase = true))

        val share = assertNotNull(state.familyShareSnapshot(0, now))
        assertTrue(share.subject.startsWith("Manual schedule outages · Asia/Tehran"))
        assertTrue(share.text.contains(en.familyShareManualFooter))
        assertFalse(share.text.contains(en.familyShareFooter))
        assertTrue(share.text.contains("14:00"))
        assertFalse(share.text.contains("18:00"))
        assertFalse(share.text.contains("Cellar"))
        assertFalse(share.text.contains("SECRET-TOKEN"))
        assertFalse(share.text.contains(BILL_A))

        val widget = widgetView(state, now)
        assertEquals(
            "Home 1 · 11 Jul 2026 \u206614:00\u2069 – \u206616:00\u2069",
            widget.headline,
        )
        assertEquals(en.manualTitle, widget.status)
        assertNull(widget.checked)
        assertFalse(widget.description.contains("Cellar"))
        assertFalse(widget.description.contains("SECRET-TOKEN"))
        assertFalse(widget.description.contains(BILL_A))

        val emptyState =
            Household(
                language = Language.EN,
                notify = true,
                places =
                    listOf(
                        manualPlace.copy(
                            manualSchedule = ManualSchedule(),
                        ),
                    ),
            )
        val emptyWidget = widgetView(emptyState, now)
        assertEquals(en.empty, emptyWidget.headline)
        assertEquals(en.manualTitle, emptyWidget.status)
        assertNull(emptyWidget.checked)
    }

    @Test
    fun manualSelectionRejectsProviderOnlyFeatures() {
        val now = fixedNow()
        val providerWindow = Outage("provider", at(saturday, 18), at(saturday, 19))
        val providerSchedule =
            Schedule(
                1,
                now - HOUR,
                at(saturday, 0),
                at("2026-07-12", 0),
                listOf(providerWindow),
            )
        val base =
            Place(
                Feed(providerSchedule, SyncStatus.FRESH),
                offsets = setOf(30),
                account = Account("t", BILL_A),
                lastBackgroundSync = 55L,
                name = "Grid",
            )
        val manual = singleSchedule()
        val selected =
            Household(language = Language.EN, notify = true, places = listOf(base))
                .withManualSchedule(0, manual)
                .withManualReminders(0, true)
        val manualState =
            selected
                .withTaskerEvent(0, true)
                .withFinalEscalation(0, true)
                .withFinalAlarm(0, true)
                .withOutageHistoryEnabled(0, true)
                .withChargingLossClue(0, true)
                .withTelegramSandbox(0, true)
                .withHomeAssistantWebhook(0, true)
                .withCalendarSyncEnabled(0, 5L, "Cal")
        val place = manualState.places.single()
        assertFalse(place.taskerEvent)
        assertFalse(place.finalEscalation)
        assertFalse(place.finalAlarm)
        assertFalse(place.historyEnabled)
        assertFalse(place.chargingLossClue)
        assertFalse(place.integrations.telegramSandbox)
        assertFalse(place.integrations.homeAssistantWebhook)
        assertFalse(place.calendarSync)

        val preEnabled =
            Household(
                    language = Language.EN,
                    notify = true,
                    places =
                        listOf(
                            base.copy(
                                taskerEvent = true,
                                finalEscalation = true,
                                finalAlarm = true,
                                historyEnabled = true,
                                chargingLossClue = true,
                                calendarSync = true,
                                calendarSyncId = 5L,
                                calendarSyncName = "Cal",
                                integrations = IntegrationSettings(telegramSandbox = true),
                            ),
                        ),
                )
                .withManualSchedule(0, manual)
                .withManualReminders(0, true)
        val alert = preEnabled.alerts(now).single()
        assertFalse(
            preEnabled.canSendTaskerEvent(
                alert,
                alert.at,
                posted = true,
                channelStatus = TaskerChannelStatus.ALLOWED,
            ),
        )
        assertNull(
            preEnabled.eligibleIntegrationReminder(
                alert,
                alert.at,
                posted = true,
                channelStatus = TaskerChannelStatus.ALLOWED,
            ),
        )
        assertNull(preEnabled.activeChargingLossWindow(0, now))
        assertNull(preEnabled.pendingEscalationWindow(0, now))
        assertNull(preEnabled.freshUpcomingOutageWindows(0, now))
        assertTrue(preEnabled.places.single().reportableOutageWindows(now).isEmpty())
        assertTrue(preEnabled.places.single().scheduledReminders(now).isNotEmpty())
    }

    private companion object {
        const val MINUTE = 60_000L
        const val HOUR = 60 * MINUTE
        const val BILL_A = "1111111111111"
    }
}
