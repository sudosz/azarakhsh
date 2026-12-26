package io.github.sudosz.azarakhsh

import kotlin.test.*
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

class ReminderStyleTest {
    private class Device(
        initial: String? = null,
        override val reminderStylesSupported: Boolean = false,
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

    private val bill = "1".repeat(13)
    private val hour = 60 * 60_000L
    private val minute = 60_000L
    private val day = dayStart(LocalDate(2026, 7, 11))
    private val nextDay = dayStart(LocalDate(2026, 7, 12))
    private val base = day + 16 * hour
    private val outage = Outage("home", day + 18 * hour, day + 19 * hour)
    private val schedule = Schedule(1, base, day, nextDay, listOf(outage))

    private fun place(style: ReminderStyle = ReminderStyle.NORMAL, name: String = "Home") =
        Place(
            Feed(schedule, SyncStatus.FRESH),
            offsets = setOf(30, 5),
            name = name,
            reminderStyle = style,
        )

    @Test
    fun defaultsAndLegacyDecodeToNormalAndStylesRoundTrip() {
        assertEquals(ReminderStyle.NORMAL, Place(Feed()).reminderStyle)

        val legacy = load(Device("""{"language":"EN","places":[{"feed":{},"offsets":[30,5]}]}"""))
        assertEquals(Language.EN, legacy.language)
        assertEquals(ReminderStyle.NORMAL, legacy.places.single().reminderStyle)

        val modern =
            Household(
                language = Language.TR,
                places =
                    listOf(
                        place(ReminderStyle.SILENT, "Quiet"),
                        place(ReminderStyle.VIBRATE, "Buzz"),
                    ),
                notify = true,
            )
        val device = Device()
        save(device, modern)
        val restored = load(device)
        assertEquals(modern, restored)
        assertEquals(ReminderStyle.SILENT, restored.places[0].reminderStyle)
        assertEquals(ReminderStyle.VIBRATE, restored.places[1].reminderStyle)

        val direct = Json.decodeFromString<Household>(Json.encodeToString(modern))
        assertEquals(modern, direct)
    }

    @Test
    fun perHomeRoutingSelectsEachHomesStyleAndKeepsTestAlertsNormal() {
        val styles = listOf(ReminderStyle.NORMAL, ReminderStyle.SILENT, ReminderStyle.VIBRATE)
        val state =
            Household(
                language = Language.EN,
                places = styles.mapIndexed { i, style -> place(style, "Home $i") },
                notify = true,
            )
        val alerts = state.alerts(base)
        assertTrue(alerts.isNotEmpty())
        styles.forEachIndexed { index, expected ->
            val reminders = state.places[index].scheduledReminders(base)
            assertEquals(2, reminders.size)
            reminders.forEach { reminder ->
                assertEquals(
                    expected,
                    state.reminderStyleForAlert("$index-${reminder.id}"),
                )
            }
        }
        assertEquals(ReminderStyle.NORMAL, state.reminderStyleForAlert("demo-test"))
        assertEquals(ReminderStyle.NORMAL, state.reminderStyleForAlert("9-missing"))
        assertEquals(ReminderStyle.NORMAL, state.reminderStyleForAlert("not-an-alert"))

        val demo =
            Household(language = Language.EN)
                .simulate(base)
                .withReminderStyle(0, ReminderStyle.VIBRATE)
                .copy(notify = true, testAt = base + minute)
        assertEquals(
            ReminderStyle.NORMAL,
            demo.reminderStyleForAlert(demo.alerts(base).single { it.id == "demo-test" }.id),
        )
    }

    @Test
    fun styleChangePreservesSettingsIsolationAndDoesNotEmbedStyleInAlerts() {
        val first =
            place(ReminderStyle.NORMAL, "First")
                .copy(
                    offsets = setOf(15, 5),
                    quietStart = 22 * 60,
                    quietEnd = 7 * 60,
                    pausedUntil = base - hour,
                )
        val second = place(ReminderStyle.NORMAL, "Second")
        val state =
            Household(
                language = Language.TR,
                light = true,
                places = listOf(first, second),
                demo = false,
                offline = false,
                notify = true,
                testAt = null,
                theme = ThemeMode.LIGHT,
            )
        val beforeAlerts = state.alerts(base)

        val changed = state.withReminderStyle(1, ReminderStyle.VIBRATE)
        assertEquals(first, changed.places[0])
        assertEquals(ReminderStyle.VIBRATE, changed.places[1].reminderStyle)
        assertEquals(second.copy(reminderStyle = ReminderStyle.VIBRATE), changed.places[1])
        assertEquals(Language.TR, changed.language)
        assertTrue(changed.light)
        assertEquals(ThemeMode.LIGHT, changed.theme)
        assertTrue(changed.notify)
        assertFalse(changed.offline)
        assertEquals(beforeAlerts, changed.alerts(base))
        changed.places[1].scheduledReminders(base).forEach { reminder ->
            assertEquals(
                ReminderStyle.VIBRATE,
                changed.reminderStyleForAlert("1-${reminder.id}"),
            )
        }
        changed.places[0].scheduledReminders(base).forEach { reminder ->
            assertEquals(
                ReminderStyle.NORMAL,
                changed.reminderStyleForAlert("0-${reminder.id}"),
            )
        }

        assertEquals(state, changed.withReminderStyle(1, ReminderStyle.NORMAL))
        assertEquals(changed, changed.withReminderStyle(1, ReminderStyle.VIBRATE))
        assertEquals(state, state.withReminderStyle(-1, ReminderStyle.SILENT))
        assertEquals(state, state.withReminderStyle(2, ReminderStyle.SILENT))

        val device = Device()
        save(device, changed)
        assertEquals(changed, load(device))
    }

    @Test
    fun acceptedSyncPreservesEachHomesStyle() = runTest {
        val device = Device()
        val state =
            Household(
                language = Language.EN,
                places =
                    listOf(
                        place(ReminderStyle.SILENT, "Connected")
                            .copy(account = Account("sample", bill)),
                        place(ReminderStyle.VIBRATE, "Offline"),
                    ),
                notify = true,
            )
        save(device, state)

        val newSchedule =
            Schedule(
                2,
                base,
                day,
                nextDay,
                listOf(Outage("new", day + 20 * hour, day + 21 * hour)),
            )
        syncWithFetcher(device) { _, _ -> FetchResult(Update.Snapshot(newSchedule)) }

        val restored = load(device)
        assertEquals(ReminderStyle.SILENT, restored.places[0].reminderStyle)
        assertEquals(ReminderStyle.VIBRATE, restored.places[1].reminderStyle)
        assertEquals(Language.EN, restored.language)
        assertTrue(restored.notify)
    }

    @Test
    fun lateRecoveryRecomputesCurrentStyleWithoutChangingQueuedAlerts() {
        val first = place(ReminderStyle.SILENT, "First")
        val second = place(ReminderStyle.NORMAL, "Second")
        val state =
            Household(
                language = Language.EN,
                places = listOf(first, second),
                notify = true,
            )
        val queued = state.alerts(base)
        assertEquals(4, queued.size)

        val changed =
            state
                .withReminderStyle(0, ReminderStyle.VIBRATE)
                .withReminderStyle(1, ReminderStyle.SILENT)
        assertEquals(state.alerts(base), changed.alerts(base))
        val dueAt = day + 17 * hour + 30 * minute + 1_000
        val due = changed.dueAlerts(queued, dueAt)
        assertEquals(2, due.size)
        assertEquals(queued.filter { it.at == day + 17 * hour + 30 * minute }, due)
        assertEquals(
            listOf(ReminderStyle.VIBRATE, ReminderStyle.SILENT),
            due.map { changed.reminderStyleForAlert(it.id) },
        )
    }

    @Test
    fun styleLabelsAreLocalizedAndPlatformDefaultIsUnsupported() {
        assertEquals("نوع یادآوری", Words(Language.FA).reminderStyleTitle)
        assertEquals("Reminder style", Words(Language.EN).reminderStyleTitle)
        assertEquals("Hatırlatma stili", Words(Language.TR).reminderStyleTitle)
        assertEquals(
            listOf("عادی", "بی‌صدا", "فقط لرزش"),
            ReminderStyle.entries.map(Words(Language.FA)::reminderStyleLabel),
        )
        assertEquals(
            listOf("Normal", "Silent", "Vibrate only"),
            ReminderStyle.entries.map(Words(Language.EN)::reminderStyleLabel),
        )
        assertEquals(
            listOf("Normal", "Sessiz", "Yalnızca titreşim"),
            ReminderStyle.entries.map(Words(Language.TR)::reminderStyleLabel),
        )
        assertTrue(Words(Language.FA).reminderStyleNote.isNotBlank())
        assertTrue(Words(Language.EN).reminderStyleNote.isNotBlank())
        assertTrue(Words(Language.TR).reminderStyleNote.isNotBlank())
        assertFalse(Device().reminderStylesSupported)
        assertTrue(Device(reminderStylesSupported = true).reminderStylesSupported)
    }
}
