package io.github.sudosz.azarakhsh

import kotlin.test.*
import kotlinx.datetime.LocalDate
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

class TaskerEventTest {
    private open class BaseDevice : Platform {
        var data: String? = null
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

    private class FakePlatform(
        override val taskerEventSupported: Boolean = true,
        var sendResult: Boolean = true,
        var throwOnSend: Boolean = false,
    ) : BaseDevice() {
        var sends = 0

        override fun sendTaskerEvent(): Boolean {
            sends++
            if (throwOnSend) error("simulated Tasker broadcast failure")
            return sendResult
        }
    }

    private val hour = 3_600_000L
    private val minute = 60_000L
    private val day0 = LocalDate(2026, 7, 11)
    private val day = dayStart(day0)
    private val nextDay = dayStart(LocalDate(2026, 7, 12))
    private val base = day + 16 * hour
    private val alertAt = day + 17 * hour + 30 * minute
    private val start = day + 18 * hour
    private val end = day + 19 * hour
    private val bill = "1234567890123"
    private val outage = Outage("home", start, end)
    private val schedule = Schedule(1, base, day, nextDay, listOf(outage))
    private val en = Words(Language.EN)

    private fun place(
        offsets: Set<Int> = setOf(30),
        taskerEvent: Boolean = false,
        account: Account? = Account("SECRET-TOKEN", bill),
        feed: Feed = Feed(schedule, SyncStatus.FRESH),
        issue: FetchIssue? = null,
        remindAtEnd: Boolean = false,
        eveningBriefing: Boolean = false,
        quietStart: Int? = null,
        quietEnd: Int? = null,
        pausedUntil: Long? = null,
        name: String = "Home",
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
            remindAtEnd = remindAtEnd,
            eveningBriefing = eveningBriefing,
            taskerEvent = taskerEvent,
        )

    private fun household(
        place: Place = place(taskerEvent = true),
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

    private fun startAlert(state: Household, index: Int = 0, at: Long = alertAt): Alert =
        state.alerts(at).single { it.id.startsWith("$index-") && it.at == at }

    @Test
    fun optInDefaultsOffPersistsPerConnectedHomeAndIsOptional() {
        assertFalse(Place(Feed()).taskerEvent)
        val baseDevice = BaseDevice()
        assertFalse(baseDevice.taskerEventSupported)
        assertFalse(baseDevice.sendTaskerEvent())
        assertTrue(FakePlatform().taskerEventSupported)

        val legacy =
            load(BaseDevice().apply { data = """{"language":"TR","places":[{"feed":{}}]}""" })
        assertFalse(legacy.places.single().taskerEvent)

        val first =
            place(taskerEvent = false, offsets = setOf(15, 5), name = "First")
                .copy(
                    reminderStyle = ReminderStyle.SILENT,
                    quietStart = 22 * 60,
                    quietEnd = 7 * 60,
                    pausedUntil = base + hour,
                    showCountdown = true,
                    allowSnooze = true,
                    batteryHint = true,
                    historyEnabled = true,
                    chargingLossClue = true,
                )
        val second =
            place(
                account = Account("OTHER-TOKEN", "9999999999999"),
                taskerEvent = false,
                name = "Second",
            )
        val initial =
            Household(
                language = Language.TR,
                light = true,
                places = listOf(first, second),
                notify = true,
                theme = ThemeMode.LIGHT,
            )
        assertFalse(initial.places[0].taskerEvent)
        assertFalse(initial.places[1].taskerEvent)
        val enabled = initial.withTaskerEvent(0, true)
        assertEquals(first.copy(taskerEvent = true), enabled.places[0])
        assertEquals(second, enabled.places[1])
        assertEquals(initial.language, enabled.language)
        assertEquals(initial.theme, enabled.theme)
        assertTrue(enabled.places[0].historyEnabled)
        assertTrue(enabled.places[0].chargingLossClue)
        assertSame(enabled, enabled.withTaskerEvent(0, true))
        assertSame(initial, initial.withTaskerEvent(0, false))
        assertSame(initial, initial.withTaskerEvent(-1, true))
        assertSame(initial, initial.withTaskerEvent(2, true))
        val disabled = enabled.withTaskerEvent(0, false)
        assertFalse(disabled.places[0].taskerEvent)
        assertTrue(disabled.places[0].historyEnabled)
        assertEquals(second, disabled.places[1])
        val both = enabled.withTaskerEvent(1, true)
        assertTrue(both.places[0].taskerEvent)
        assertTrue(both.places[1].taskerEvent)

        val device = FakePlatform()
        save(device, both)
        val restored = load(device)
        assertTrue(restored.places[0].taskerEvent)
        assertTrue(restored.places[1].taskerEvent)
        val roundTripped = Json.decodeFromString<Household>(Json.encodeToString(both))
        assertTrue(roundTripped.places[0].taskerEvent)
        assertTrue(roundTripped.places[1].taskerEvent)
        assertEquals(both.places[0].account?.token, roundTripped.places[0].account?.token)
        assertEquals(both.places[0].account?.bill, roundTripped.places[0].account?.bill)
        assertEquals(Json.encodeToString(both), Json.encodeToString(roundTripped))

        val demo = initial.copy(demo = true)
        val offline = initial.copy(offline = true)
        val disconnected = initial.copy(places = listOf(first.copy(account = null), second))
        assertSame(demo, demo.withTaskerEvent(0, true))
        assertSame(offline, offline.withTaskerEvent(0, true))
        assertSame(disconnected, disconnected.withTaskerEvent(0, true))
        assertFalse(both.copy(demo = true).withTaskerEvent(0, false).places[0].taskerEvent)

        val incoming =
            Place(
                feed = Feed(schedule.copy(revision = 2), SyncStatus.FRESH),
                account = Account("new-token", bill),
                name = "Incoming title",
            )
        val reconnected =
            Household(places = listOf(first.copy(taskerEvent = true)))
                .withHomes(
                    listOf(incoming),
                )
        assertTrue(reconnected.places.single().taskerEvent)
        assertEquals("First", reconnected.places.single().name)
    }

    @Test
    fun localizedCopyStatesExactActionRecipientTimingAndTaskerSetup() {
        assertEquals("net.dinglisch.android.taskerm", TASKER_EVENT_PACKAGE)
        assertEquals("io.github.sudosz.azarakhsh.action.TASKER_REMINDER", TASKER_EVENT_ACTION)
        assertTrue(TASKER_EVENT_ACTION.startsWith("io.github.sudosz.azarakhsh."))

        val titles = Language.entries.map { Words(it).taskerEventTitle }
        val notes = Language.entries.map { Words(it).taskerEventNote }
        titles.forEach { assertTrue(it.isNotBlank()) }
        notes.forEach { assertTrue(it.isNotBlank()) }
        assertEquals(3, titles.toSet().size)
        assertEquals(3, notes.toSet().size)
        notes.forEach { note ->
            assertTrue(note.contains(TASKER_EVENT_PACKAGE), note)
            assertTrue(note.contains(TASKER_EVENT_ACTION), note)
            assertTrue(note.contains("Tasker"), note)
        }
        assertTrue(en.taskerEventNote.contains("Best effort"))
        assertTrue(
            en.taskerEventNote.contains(
                "after an eligible scheduled pre-start reminder notification is submitted",
            ),
        )
        assertTrue(en.taskerEventNote.contains("not proof the notification was displayed"))
        assertTrue(en.taskerEventNote.contains("Timing is disclosed"))
        assertTrue(en.taskerEventNote.contains("follows notification submission"))
        assertTrue(en.taskerEventNote.contains("must configure Tasker"))
        assertTrue(en.taskerEventNote.contains("does not configure or change Tasker"))
        assertTrue(en.taskerEventNote.contains("guarantee receipt"))
        notes.forEach { note ->
            val lower = note.lowercase()
            assertFalse(lower.contains("silent"), note)
            assertFalse(lower.contains("muted"), note)
        }
        assertTrue(Words(Language.FA).taskerEventNote.contains("بهترین تلاش"))
        assertTrue(Words(Language.FA).taskerEventNote.contains("پیکربندی"))
        assertTrue(Words(Language.FA).taskerEventNote.contains("تضمین نمی‌کند"))
        assertTrue(Words(Language.TR).taskerEventNote.contains("En iyi çaba"))
        assertTrue(Words(Language.TR).taskerEventNote.contains("yapılandırmalısınız"))
        assertTrue(Words(Language.TR).taskerEventNote.contains("garanti etmez"))
    }

    @Test
    fun mapsSelectedChannelImportanceToAllowedDeniedOrUnknown() {
        assertEquals(TaskerChannelStatus.ALLOWED, taskerChannelStatus(1))
        assertEquals(TaskerChannelStatus.ALLOWED, taskerChannelStatus(2))
        assertEquals(TaskerChannelStatus.ALLOWED, taskerChannelStatus(3))
        assertEquals(TaskerChannelStatus.ALLOWED, taskerChannelStatus(4))
        assertEquals(TaskerChannelStatus.ALLOWED, taskerChannelStatus(5))
        assertEquals(TaskerChannelStatus.DENIED, taskerChannelStatus(0))
        assertEquals(TaskerChannelStatus.UNKNOWN, taskerChannelStatus(null))
        assertEquals(TaskerChannelStatus.UNKNOWN, taskerChannelStatus(-1000))
        assertEquals(TaskerChannelStatus.UNKNOWN, taskerChannelStatus(-1))
        assertEquals(TaskerChannelStatus.UNKNOWN, taskerChannelStatus(6))
        assertEquals(TaskerChannelStatus.UNKNOWN, taskerChannelStatus(Int.MIN_VALUE))
    }

    @Test
    fun rejectsDeniedOrUnknownSelectedChannelEvenWhenNotifyReturned() {
        val state = household()
        val alert = startAlert(state)
        val platform = FakePlatform()
        for (status in
            listOf(
                TaskerChannelStatus.DENIED,
                TaskerChannelStatus.UNKNOWN,
            )) {
            assertFalse(
                state.canSendTaskerEvent(alert, alertAt, posted = true, channelStatus = status),
            )
            assertFalse(
                platform.routeTaskerEvent(
                    state,
                    alert,
                    alertAt,
                    TaskerPostSource.SCHEDULED_REMINDER,
                    posted = true,
                    channelStatus = status,
                ),
            )
        }
        assertEquals(0, platform.sends)
        assertTrue(
            platform.routeTaskerEvent(
                state,
                alert,
                alertAt,
                TaskerPostSource.SCHEDULED_REMINDER,
                posted = true,
                channelStatus = TaskerChannelStatus.ALLOWED,
            ),
        )
        assertEquals(1, platform.sends)
    }

    @Test
    fun rejectsEarlyAndObsoleteAlertsAtTimingEdges() {
        val state = household()
        val alert = startAlert(state)
        assertFalse(state.canSendTaskerEvent(alert, alertAt - 1))
        assertTrue(state.canSendTaskerEvent(alert, alertAt))
        assertTrue(state.canSendTaskerEvent(alert, alertAt + TASKER_EVENT_MAX_LATENESS_MS - 1))
        assertFalse(state.canSendTaskerEvent(alert, alertAt + TASKER_EVENT_MAX_LATENESS_MS))
        assertFalse(state.canSendTaskerEvent(alert, alertAt + TASKER_EVENT_MAX_LATENESS_MS + 1))

        val fake = FakePlatform()
        assertFalse(
            fake.routeTaskerEvent(
                state,
                alert,
                alertAt - 1,
                TaskerPostSource.SCHEDULED_REMINDER,
                posted = true,
            ),
        )
        assertFalse(
            fake.routeTaskerEvent(
                state,
                alert,
                alertAt + TASKER_EVENT_MAX_LATENESS_MS,
                TaskerPostSource.SCHEDULED_REMINDER,
                posted = true,
            ),
        )
        assertEquals(0, fake.sends)
    }

    @Test
    fun gatesPostedOnlyOptInFreshOnlinePreStartStartReminder() {
        val state = household()
        val alert = startAlert(state)
        assertTrue(state.canSendTaskerEvent(alert, alertAt))
        val platform = FakePlatform()
        assertTrue(
            platform.routeTaskerEvent(
                state,
                alert,
                alertAt,
                TaskerPostSource.SCHEDULED_REMINDER,
                posted = true,
            ),
        )
        assertEquals(1, platform.sends)

        val blocked =
            listOf(
                state.withTaskerEvent(0, false),
                state.copy(notify = false),
                state.copy(offline = true),
                state.copy(demo = true),
                state.copy(places = listOf(place(taskerEvent = true, account = null))),
                state.copy(
                    places =
                        listOf(
                            place(
                                taskerEvent = true,
                                feed = Feed(schedule, SyncStatus.STALE),
                            ),
                        ),
                ),
                state.copy(
                    places =
                        listOf(
                            place(
                                taskerEvent = true,
                                feed = Feed(schedule, SyncStatus.EXPIRED),
                            ),
                        ),
                ),
                state.copy(
                    places =
                        listOf(
                            place(
                                taskerEvent = true,
                                feed = Feed(schedule, SyncStatus.UNKNOWN),
                            ),
                        ),
                ),
                state.copy(
                    places =
                        listOf(
                            place(
                                taskerEvent = true,
                                feed =
                                    Feed(
                                        schedule.copy(checkedAt = alertAt - STALE_MS),
                                        SyncStatus.FRESH,
                                    ),
                            ),
                        ),
                ),
                state.copy(
                    places =
                        listOf(
                            place(taskerEvent = true, issue = FetchIssue.NETWORK),
                        ),
                ),
                state.withQuietHours(0, 17 * 60, 18 * 60),
                state.withPausedUntil(0, alertAt + 1),
            )
        blocked.forEach { target ->
            assertFalse(target.canSendTaskerEvent(alert, alertAt))
            val fake = FakePlatform()
            assertFalse(
                fake.routeTaskerEvent(
                    target,
                    alert,
                    alertAt,
                    TaskerPostSource.SCHEDULED_REMINDER,
                    posted = true,
                ),
            )
            assertEquals(0, fake.sends)
        }

        val justFresh =
            state.copy(
                places =
                    listOf(
                        place(
                            taskerEvent = true,
                            feed =
                                Feed(
                                    schedule.copy(checkedAt = alertAt - STALE_MS + 1),
                                    SyncStatus.FRESH,
                                ),
                        ),
                    ),
            )
        assertTrue(justFresh.canSendTaskerEvent(alert, alertAt))
        assertTrue(state.withPausedUntil(0, alertAt).canSendTaskerEvent(alert, alertAt))

        assertFalse(
            state.canSendTaskerEvent(alert, alertAt, TaskerPostSource.SNOOZE, posted = true),
        )
        assertFalse(state.canSendTaskerEvent(alert, alertAt, TaskerPostSource.TEST, posted = true))
        assertFalse(
            state.canSendTaskerEvent(
                alert,
                alertAt,
                TaskerPostSource.SCHEDULED_REMINDER,
                posted = false,
            ),
        )
        val rejected = FakePlatform()
        assertFalse(
            rejected.routeTaskerEvent(
                state,
                alert,
                alertAt,
                TaskerPostSource.SNOOZE,
                posted = true,
            ),
        )
        assertFalse(
            rejected.routeTaskerEvent(
                state,
                alert,
                alertAt,
                TaskerPostSource.TEST,
                posted = true,
            ),
        )
        assertFalse(
            rejected.routeTaskerEvent(
                state,
                alert,
                alertAt,
                TaskerPostSource.SCHEDULED_REMINDER,
                posted = false,
            ),
        )
        assertEquals(0, rejected.sends)

        val unsupported = FakePlatform(taskerEventSupported = false)
        assertFalse(
            unsupported.routeTaskerEvent(
                state,
                alert,
                alertAt,
                TaskerPostSource.SCHEDULED_REMINDER,
                posted = true,
            ),
        )
        assertEquals(0, unsupported.sends)

        assertFalse(state.canSendTaskerEvent(alert, start))
        assertFalse(state.canSendTaskerEvent(alert, start + 1))

        val close = household(place = place(offsets = setOf(2), taskerEvent = true))
        val closeAlert = startAlert(close, at = start - 2 * minute)
        assertTrue(close.canSendTaskerEvent(closeAlert, start - 1))
        assertFalse(close.canSendTaskerEvent(closeAlert, start))

        val zero = household(place = place(offsets = setOf(0), taskerEvent = true))
        val zeroAlert = startAlert(zero, at = start)
        assertFalse(zero.canSendTaskerEvent(zeroAlert, start - 1))
        assertFalse(zero.canSendTaskerEvent(zeroAlert, start))

        val lateQuiet = state.withQuietHours(0, 17 * 60 + 31, 17 * 60 + 40)
        assertFalse(lateQuiet.canSendTaskerEvent(alert, alertAt + 2 * minute))

        assertTrue(
            state.canSendTaskerEvent(alert.copy(title = "Tampered", body = "99:99"), alertAt),
        )
        assertFalse(state.canSendTaskerEvent(alert.copy(id = "0-other"), alertAt))
        assertFalse(state.canSendTaskerEvent(alert.copy(id = "9-${alert.id}"), alertAt))
        assertFalse(state.canSendTaskerEvent(alert.copy(at = alert.at + 1), alertAt))

        val moved =
            state.copy(
                places =
                    listOf(
                        place(
                            taskerEvent = true,
                            feed =
                                Feed(
                                    schedule.copy(
                                        revision = 2,
                                        outages = listOf(Outage("moved", start + hour, end + hour)),
                                    ),
                                    SyncStatus.FRESH,
                                ),
                        ),
                    ),
            )
        assertFalse(moved.canSendTaskerEvent(alert, alertAt))

        val off = household(place = place(taskerEvent = false))
        val on = household(place = place(taskerEvent = true))
        assertEquals(off.alerts(alertAt), on.alerts(alertAt))
        assertEquals(on.alerts(alertAt), state.alerts(alertAt))
    }

    @Test
    fun routesPerHomeAndExcludesSnoozeTestEndBriefingDuplicatesAndDemo() {
        val first = place(taskerEvent = true, name = "First")
        val second =
            place(
                account = Account("OTHER-TOKEN", "9999999999999"),
                taskerEvent = false,
                name = "Second",
            )
        val mixed = household(places = listOf(first, second))
        val firstAlert = startAlert(mixed, index = 0)
        val secondAlert = startAlert(mixed, index = 1)
        assertTrue(mixed.canSendTaskerEvent(firstAlert, alertAt))
        assertFalse(mixed.canSendTaskerEvent(secondAlert, alertAt))

        val bothOn = mixed.withTaskerEvent(1, true)
        assertTrue(bothOn.canSendTaskerEvent(firstAlert, alertAt))
        assertTrue(bothOn.canSendTaskerEvent(secondAlert, alertAt))
        val platform = FakePlatform()
        assertTrue(
            platform.routeTaskerEvent(
                bothOn,
                firstAlert,
                alertAt,
                TaskerPostSource.SCHEDULED_REMINDER,
                posted = true,
            ),
        )
        assertTrue(
            platform.routeTaskerEvent(
                bothOn,
                secondAlert,
                alertAt,
                TaskerPostSource.SCHEDULED_REMINDER,
                posted = true,
            ),
        )
        assertEquals(2, platform.sends)
        assertFalse(
            bothOn.canSendTaskerEvent(
                secondAlert,
                alertAt + SNOOZE_DELAY_MS,
                TaskerPostSource.SNOOZE,
                posted = true,
            ),
        )

        val demo =
            Household(language = Language.EN)
                .simulate(base)
                .withTaskerEvent(0, true)
                .copy(notify = true, testAt = base + minute)
        assertFalse(demo.places[0].taskerEvent)
        val testAlert = demo.alerts(base).single { it.id == "demo-test" }
        assertFalse(demo.canSendTaskerEvent(testAlert, base + minute))

        val endSchedule = schedule.copy(checkedAt = end - hour)
        val endPlace =
            place(
                taskerEvent = true,
                remindAtEnd = true,
                feed = Feed(endSchedule, SyncStatus.FRESH),
            )
        val endState = household(place = endPlace)
        val endReminder = endPlace.scheduledEndReminders(base).single { it.outage == outage }
        val endAlert = endState.alerts(endReminder.at - 1).single { it.id == "0-${endReminder.id}" }
        assertFalse(endState.canSendTaskerEvent(endAlert, endReminder.at))

        val tomorrow = Outage("tomorrow", nextDay + 10 * hour, nextDay + 12 * hour)
        val briefingAt = eveningBriefingAt(day0)
        val briefingSchedule =
            Schedule(1, day + 19 * hour, day, nextDay + 13 * hour, listOf(tomorrow))
        val briefingPlace =
            place(
                taskerEvent = true,
                offsets = setOf(30),
                eveningBriefing = true,
                feed = Feed(briefingSchedule, SyncStatus.FRESH),
            )
        val briefingState = household(place = briefingPlace)
        val briefing = briefingPlace.scheduledBriefings(briefingAt).single { it.at == briefingAt }
        val briefingAlert = briefingState.alerts(briefingAt).single { it.id == "0-${briefing.id}" }
        assertFalse(briefingState.canSendTaskerEvent(briefingAlert, briefingAt))

        val duplicateA = Outage("dup-a", start, end)
        val duplicateB = Outage("dup-b", start, end)
        val duplicateSchedule = Schedule(1, base, day, nextDay, listOf(duplicateB, duplicateA))
        val duplicateState =
            household(
                place =
                    place(
                        taskerEvent = true,
                        feed = Feed(duplicateSchedule, SyncStatus.FRESH),
                    ),
            )
        val duplicateAlerts =
            duplicateState.alerts(alertAt).filter { it.id.startsWith("0-") && it.at == alertAt }
        assertEquals(2, duplicateAlerts.size)
        val allowed = duplicateAlerts.filter { duplicateState.canSendTaskerEvent(it, alertAt) }
        assertEquals(1, allowed.size)
        assertTrue(allowed.single().id.contains("dup-a"))
    }

    @Test
    fun routingFailuresDoNotPropagateOrAlterReminderPlanning() {
        val state = household()
        val alert = startAlert(state)
        val before = state.alerts(alertAt)

        val throwing = FakePlatform(throwOnSend = true)
        assertFalse(
            throwing.routeTaskerEvent(
                state,
                alert,
                alertAt,
                TaskerPostSource.SCHEDULED_REMINDER,
                posted = true,
            ),
        )
        assertEquals(1, throwing.sends)
        assertEquals(before, state.alerts(alertAt))

        val refused = FakePlatform(sendResult = false)
        assertFalse(
            refused.routeTaskerEvent(
                state,
                alert,
                alertAt,
                TaskerPostSource.SCHEDULED_REMINDER,
                posted = true,
            ),
        )
        assertEquals(1, refused.sends)

        val platform = FakePlatform()
        assertTrue(
            platform.routeTaskerEvent(
                state,
                alert,
                alertAt,
                TaskerPostSource.SCHEDULED_REMINDER,
                posted = true,
            ),
        )
        assertEquals(1, platform.sends)
        assertNull(platform.data)
        assertEquals(before, state.alerts(alertAt))
    }
}
