package io.github.sudosz.azarakhsh

import kotlin.test.*
import kotlinx.datetime.LocalDate
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

class BatteryHintTest {
    private class Device(
        initial: String? = null,
        override val batteryHintSupported: Boolean = false,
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

    private val minute = 60_000L
    private val hour = 60 * minute
    private val briefingDay = LocalDate(2026, 7, 11)
    private val day = dayStart(briefingDay)
    private val nextDay = dayStart(LocalDate(2026, 7, 12))
    private val base = day + 16 * hour
    private val alertAt = day + 17 * hour + 30 * minute
    private val start = day + 18 * hour
    private val end = day + 19 * hour
    private val outage = Outage("home", start, end)
    private val schedule = Schedule(1, base, day, nextDay, listOf(outage))
    private val en = Words(Language.EN)

    private fun place(
        batteryHint: Boolean = true,
        offsets: Set<Int> = setOf(30),
        style: ReminderStyle = ReminderStyle.NORMAL,
        remindAtEnd: Boolean = false,
        eveningBriefing: Boolean = false,
        countdown: Boolean = false,
        snooze: Boolean = false,
        name: String = "Home",
    ) =
        Place(
            Feed(schedule, SyncStatus.FRESH),
            offsets = offsets,
            name = name,
            reminderStyle = style,
            showCountdown = countdown,
            allowSnooze = snooze,
            remindAtEnd = remindAtEnd,
            eveningBriefing = eveningBriefing,
            batteryHint = batteryHint,
        )

    private fun household(
        place: Place = place(),
        notify: Boolean = true,
        offline: Boolean = false,
        language: Language = Language.EN,
        places: List<Place> = listOf(place),
        demo: Boolean = false,
    ) =
        Household(
            language = language,
            places = places,
            notify = notify,
            offline = offline,
            demo = demo,
        )

    private fun startAlert(state: Household = household()): Alert =
        state.alerts(alertAt).first { it.id.startsWith("0-") && it.at == alertAt }

    @Test
    fun defaultsLegacyPersistenceAndPerHomeTogglePreserveOtherSettings() {
        assertFalse(Place(Feed()).batteryHint)
        assertFalse(Device().batteryHintSupported)
        assertTrue(Device(batteryHintSupported = true).batteryHintSupported)

        val legacy = load(Device("""{"language":"TR","places":[{"feed":{}}]}"""))
        assertFalse(legacy.places.single().batteryHint)
        assertEquals(Language.TR, legacy.language)

        val first =
            place(
                    batteryHint = true,
                    style = ReminderStyle.SILENT,
                    remindAtEnd = true,
                    eveningBriefing = true,
                    countdown = true,
                    snooze = true,
                    name = "First",
                )
                .copy(
                    offsets = setOf(15, 5),
                    quietStart = 22 * 60,
                    quietEnd = 7 * 60,
                    pausedUntil = base - hour,
                    detailedChangeNotices = true,
                )
        val second = place(batteryHint = false, style = ReminderStyle.VIBRATE, name = "Second")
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
        assertEquals(state, Json.decodeFromString<Household>(Json.encodeToString(state)))
        assertTrue(restored.places[0].batteryHint)
        assertFalse(restored.places[1].batteryHint)
        assertTrue(restored.places[0].detailedChangeNotices)
        assertTrue(restored.places[0].remindAtEnd)
        assertTrue(restored.places[0].eveningBriefing)
        assertTrue(restored.places[0].showCountdown)
        assertTrue(restored.places[0].allowSnooze)
        assertEquals(ReminderStyle.SILENT, restored.places[0].reminderStyle)

        val disabled = state.withBatteryHint(0, false)
        assertEquals(first.copy(batteryHint = false), disabled.places[0])
        assertEquals(second, disabled.places[1])
        assertEquals(state.language, disabled.language)
        assertEquals(state.theme, disabled.theme)
        assertSame(disabled, disabled.withBatteryHint(0, false))
        assertSame(state, state.withBatteryHint(-1, false))
        assertSame(state, state.withBatteryHint(2, false))
        assertEquals(state, disabled.withBatteryHint(0, true))
        val enabled = disabled.withBatteryHint(1, true)
        assertEquals(first.copy(batteryHint = false), enabled.places[0])
        assertEquals(second.copy(batteryHint = true), enabled.places[1])
    }

    @Test
    fun thresholdChargingUnavailableAndLocalizedCopyAreBounded() {
        val state = household()
        val alert = startAlert(state)
        var reads = 0
        fun hint(read: BatteryReading?, at: Long = alertAt): String? =
            state.batteryPreparationHint(alert, at) {
                reads++
                read
            }

        assertEquals(en.batteryHintBody, hint(BatteryReading(39, false)))
        assertEquals(1, reads)
        assertNull(hint(BatteryReading(40, false)))
        assertNull(hint(BatteryReading(41, false)))
        assertNull(hint(BatteryReading(100, false)))
        assertEquals(en.batteryHintBody, hint(BatteryReading(0, false)))
        assertEquals(en.batteryHintBody, hint(BatteryReading(1, false)))
        assertNull(hint(BatteryReading(39, true)))
        assertNull(hint(BatteryReading(0, true)))
        assertNull(hint(BatteryReading(40, true)))
        assertNull(hint(BatteryReading(null, false)))
        assertNull(hint(BatteryReading(-1, false)))
        assertNull(hint(BatteryReading(101, false)))
        assertNull(hint(null))
        assertEquals(13, reads)

        for (language in Language.entries) {
            val words = Words(language)
            assertTrue(words.batteryHintTitle.isNotBlank())
            assertTrue(words.batteryHintNote.isNotBlank())
            assertTrue(words.batteryHintBody.isNotBlank())
            val localized = state.copy(language = language)
            var localizedReads = 0
            assertEquals(
                words.batteryHintBody,
                localized.batteryPreparationHint(alert, alertAt) {
                    localizedReads++
                    BatteryReading(39, false)
                },
            )
            assertEquals(1, localizedReads)
        }
        assertEquals(3, Language.entries.map { Words(it).batteryHintTitle }.toSet().size)
        assertEquals(3, Language.entries.map { Words(it).batteryHintNote }.toSet().size)
        assertEquals(3, Language.entries.map { Words(it).batteryHintBody }.toSet().size)
        assertTrue(en.batteryHintBody.contains("40%"))
        assertTrue(en.batteryHintBody.contains("Charge"))
        assertTrue(Words(Language.FA).batteryHintBody.contains("۴۰"))
        assertTrue(Words(Language.TR).batteryHintBody.contains("%40"))
    }

    @Test
    fun eligibilityReadsOnlyForOptedInFreshOnlinePreStartReminder() {
        val state = household(place = place(offsets = setOf(30)))
        val alert = startAlert(state)
        var reads = 0
        val readLow: () -> BatteryReading? = {
            reads++
            BatteryReading(39, false)
        }
        fun hint(
            target: Household = state,
            at: Long = alertAt,
            candidate: Alert = alert,
        ): String? = target.batteryPreparationHint(candidate, at, readLow)

        fun assertAllowed(
            target: Household,
            at: Long = alertAt,
            candidate: Alert = alert,
        ) {
            val before = reads
            assertEquals(en.batteryHintBody, hint(target, at, candidate))
            assertEquals(before + 1, reads)
        }

        fun assertSkipped(
            target: Household,
            at: Long = alertAt,
            candidate: Alert = alert,
        ) {
            val before = reads
            assertNull(hint(target, at, candidate))
            assertEquals(before, reads)
        }

        assertAllowed(state)
        assertSkipped(state.withBatteryHint(0, false))
        assertSkipped(state.copy(notify = false))
        assertSkipped(state.copy(offline = true))
        assertSkipped(state.copy(demo = true))
        assertSkipped(
            state.copy(places = listOf(place().copy(feed = Feed(schedule, SyncStatus.STALE)))),
        )
        assertSkipped(
            state.copy(places = listOf(place().copy(feed = Feed(schedule, SyncStatus.EXPIRED)))),
        )
        assertSkipped(
            state.copy(places = listOf(place().copy(feed = Feed(schedule, SyncStatus.UNKNOWN)))),
        )
        assertSkipped(
            state.copy(
                places =
                    listOf(
                        place()
                            .copy(
                                feed =
                                    Feed(
                                        schedule.copy(checkedAt = alertAt - STALE_MS),
                                        SyncStatus.FRESH,
                                    ),
                            ),
                    ),
            ),
        )
        assertAllowed(
            state.copy(
                places =
                    listOf(
                        place()
                            .copy(
                                feed =
                                    Feed(
                                        schedule.copy(checkedAt = alertAt - STALE_MS + 1),
                                        SyncStatus.FRESH,
                                    ),
                            ),
                    ),
            ),
        )
        assertSkipped(state.copy(places = listOf(place().copy(issue = FetchIssue.NETWORK))))
        assertSkipped(state.withQuietHours(0, 17 * 60, 18 * 60))
        assertSkipped(state.withPausedUntil(0, alertAt + 1))
        assertAllowed(state.withPausedUntil(0, alertAt))
        assertSkipped(state, at = start)
        assertSkipped(state, at = start + 1)
        assertAllowed(state, at = start - 1)
        assertAllowed(state, candidate = alert.copy(title = "99:99", body = "Tampered text"))
        assertSkipped(state, candidate = alert.copy(id = "9-${alert.id}"))
        assertSkipped(state, candidate = alert.copy(at = alert.at + 1))

        val moved =
            schedule.copy(
                revision = 2,
                outages = listOf(outage.copy(start = start + hour, end = end + hour)),
            )
        assertSkipped(
            state.copy(places = listOf(place().copy(feed = Feed(moved, SyncStatus.FRESH)))),
        )

        val atStartState = household(place = place(offsets = setOf(0)))
        val atStartAlert =
            atStartState.alerts(start - 1).single { it.id.startsWith("0-") && it.at == start }
        assertSkipped(atStartState, at = start - 1, candidate = atStartAlert)

        val otherOutage = Outage("other", start, end)
        val otherPlace =
            Place(
                Feed(Schedule(1, base, day, nextDay, listOf(otherOutage)), SyncStatus.FRESH),
                offsets = setOf(30),
                name = "Other",
                batteryHint = false,
            )
        val mixed = household(places = listOf(place(offsets = setOf(30)), otherPlace))
        val otherAlert = mixed.alerts(alertAt).first { it.id.startsWith("1-") && it.at == alertAt }
        assertAllowed(mixed)
        assertSkipped(mixed, candidate = otherAlert)
    }

    @Test
    fun skipsEndBriefingDemoTestAndPreservesCountdownSnoozeStyle() {
        var reads = 0
        val reader: () -> BatteryReading? = {
            reads++
            BatteryReading(39, false)
        }

        val endPlace = place(remindAtEnd = true, offsets = setOf(30))
        val endState = household(place = endPlace)
        val endReminder = endPlace.scheduledEndReminders(day).single { it.outage == outage }
        val endAlert = Alert("0-${endReminder.id}", endReminder.at, "End", "End body")
        assertTrue(endState.alerts(base).any { it.id == endAlert.id && it.at == endAlert.at })
        assertNull(endState.batteryPreparationHint(endAlert, day + 18 * hour + 30 * minute, reader))
        assertEquals(0, reads)

        val tomorrow = Outage("tomorrow", nextDay + 10 * hour, nextDay + 12 * hour)
        val briefingAt = eveningBriefingAt(briefingDay)
        val briefingSchedule =
            Schedule(1, day + 19 * hour, day, nextDay + 13 * hour, listOf(tomorrow))
        val briefingPlace =
            Place(
                Feed(briefingSchedule, SyncStatus.FRESH),
                offsets = setOf(30),
                eveningBriefing = true,
                batteryHint = true,
            )
        val briefingState = household(place = briefingPlace)
        val briefing = briefingPlace.scheduledBriefings(briefingAt).single { it.at == briefingAt }
        val briefingAlert = Alert("0-${briefing.id}", briefing.at, "Briefing", "Briefing body")
        assertTrue(briefingState.alerts(briefingAt).any { it.id == briefingAlert.id })
        assertNull(briefingState.batteryPreparationHint(briefingAlert, briefingAt, reader))
        assertEquals(0, reads)

        val demoState =
            Household(language = Language.EN)
                .simulate(base)
                .withBatteryHint(0, true)
                .copy(notify = true, testAt = base + minute)
        val testAlert = demoState.alerts(base).single { it.id == "demo-test" }
        assertNull(demoState.batteryPreparationHint(testAlert, base + minute, reader))
        val demoReminder = demoState.alerts(base).first { it.id.startsWith("0-") }
        assertNull(demoState.batteryPreparationHint(demoReminder, demoReminder.at, reader))
        assertEquals(0, reads)

        val state = household(place = place(offsets = setOf(30)))
        val alert = startAlert(state)
        assertNull(
            state.batteryPreparationHint(Alert("not-an-alert", alert.at, "", ""), alertAt, reader),
        )
        assertNull(
            state.batteryPreparationHint(Alert("9-${alert.id}", alert.at, "", ""), alertAt, reader),
        )
        assertEquals(0, reads)

        val configured =
            place(
                batteryHint = false,
                offsets = setOf(30, 5),
                style = ReminderStyle.VIBRATE,
                countdown = true,
                snooze = true,
            )
        val without = household(place = configured)
        val with = household(place = configured.copy(batteryHint = true))
        val baseAlert = startAlert(without)
        assertEquals(without.alerts(alertAt), with.alerts(alertAt))
        assertEquals(
            without.countdownTarget(baseAlert, alertAt),
            with.countdownTarget(baseAlert, alertAt),
        )
        val snooze = without.planSnooze(baseAlert, alertAt)
        assertNotNull(snooze)
        assertEquals(snooze, with.planSnooze(baseAlert, alertAt))
        assertEquals(ReminderStyle.VIBRATE, with.reminderStyleForAlert(baseAlert.id))
        assertFalse(with.alerts(alertAt).any { it.body.contains(en.batteryHintBody) })
        assertEquals(en.batteryHintBody, with.batteryPreparationHint(baseAlert, alertAt, reader))
        assertEquals(1, reads)
    }
}
