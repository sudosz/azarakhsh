package io.github.sudosz.azarakhsh

import kotlin.test.*
import kotlinx.datetime.LocalDate
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

class WatchRemindersTest {
    private val minute = 60_000L
    private val hour = 60 * minute
    private val day = dayStart(LocalDate(2026, 7, 11))
    private val nextDay = dayStart(LocalDate(2026, 7, 12))
    private val now = day + 10 * hour

    private fun outage(id: String, start: Long, end: Long) = Outage(id, start, end)

    private fun place(
        outages: List<Outage>,
        offsets: Set<Int> = setOf(30, 5),
        name: String = "Private villa",
        reminderAtEnd: Boolean = false,
        briefing: Boolean = false,
        quietStart: Int? = null,
        quietEnd: Int? = null,
        pausedUntil: Long? = null,
        account: Account? = Account(token = "SECRET-TOKEN-123", bill = "1234567890123"),
    ) =
        Place(
            feed =
                Feed(
                    Schedule(
                        revision = 1,
                        checkedAt = now,
                        from = day,
                        until = day + 5 * 24 * hour,
                        outages = outages,
                    ),
                    SyncStatus.FRESH,
                ),
            offsets = offsets,
            name = name,
            account = account,
            remindAtEnd = reminderAtEnd,
            eveningBriefing = briefing,
            quietStart = quietStart,
            quietEnd = quietEnd,
            pausedUntil = pausedUntil,
        )

    private fun state(
        vararg places: Place,
        notify: Boolean = true,
        watch: Boolean = true,
        language: Language = Language.EN,
        demo: Boolean = false,
        testAt: Long? = null,
    ) =
        Household(
            language = language,
            places = places.toList(),
            demo = demo,
            notify = notify,
            watchReminders = watch,
            testAt = testAt,
        )

    @Test
    fun offByDefaultKeepsPlanDisabledAndSummaryCompatible() {
        val first = outage("private-id", day + 14 * hour, day + 15 * hour)
        val off = state(place(listOf(first)), watch = false)
        assertFalse(Household().watchReminders)
        val plan = off.watchReminderPlan(now)
        assertFalse(plan.enabled)
        assertTrue(plan.reminders.isEmpty())

        val summary = watchSummary(off, now)
        assertTrue(summary.contains("11 Jul 2026"), summary)
        assertEquals(summary, watchSummary(off.copy(watchReminders = true), now))

        val legacy = Json.decodeFromString<Household>("""{"language":"EN","notify":true}""")
        assertFalse(legacy.watchReminders)
        val encoded = Json.encodeToString(off)
        val decoded = Json.decodeFromString<Household>(encoded)
        assertFalse(decoded.watchReminders)
    }

    @Test
    fun planOrdersGenericKindsDeduplicatesAndStaysPrivate() {
        val outage1 = outage("provider-secret-id", day + 12 * hour, day + 13 * hour)
        val outage2 = outage("another-secret", nextDay + 10 * hour, nextDay + 11 * hour)
        val one =
            place(
                listOf(outage2, outage1),
                offsets = setOf(30, 5, 0),
                reminderAtEnd = true,
                briefing = true,
            )
        val duplicate = one.copy(account = Account(token = "OTHER", bill = "9999999999999"))
        val plan = state(one, duplicate).watchReminderPlan(now)

        assertTrue(plan.enabled)
        assertEquals(Language.EN, plan.language)
        assertFalse(plan.sample)
        assertEquals(
            listOf(
                WatchReminder(day + 11 * hour + 30 * minute, WatchReminderKind.SOON),
                WatchReminder(day + 11 * hour + 55 * minute, WatchReminderKind.SOON),
                WatchReminder(day + 12 * hour, WatchReminderKind.START),
                WatchReminder(day + 13 * hour, WatchReminderKind.END),
                WatchReminder(day + 20 * hour, WatchReminderKind.BRIEFING),
                WatchReminder(nextDay + 9 * hour + 30 * minute, WatchReminderKind.SOON),
                WatchReminder(nextDay + 9 * hour + 55 * minute, WatchReminderKind.SOON),
                WatchReminder(nextDay + 10 * hour, WatchReminderKind.START),
                WatchReminder(nextDay + 11 * hour, WatchReminderKind.END),
            ),
            plan.reminders,
        )
        assertEquals(plan.reminders.distinct(), plan.reminders)

        val rendered = plan.toString() + "\n" + watchSummary(state(one), now)
        assertFalse(rendered.contains("SECRET-TOKEN-123"), rendered)
        assertFalse(rendered.contains("1234567890123"), rendered)
        assertFalse(rendered.contains("provider-secret-id"), rendered)
        assertFalse(rendered.contains("another-secret"), rendered)
        // The existing summary keeps its compatibility rules (single home uses no private name).
        assertFalse(rendered.contains("Private villa"), rendered)
    }

    @Test
    fun planSortsSameTimeByKindAndBoundsFutureCount() {
        val endAt = day + 14 * hour
        val before = outage("before", day + 13 * hour, endAt)
        val after = outage("after", endAt, day + 15 * hour)
        val sameTime =
            state(place(listOf(before, after), offsets = setOf(0), reminderAtEnd = true))
                .watchReminderPlan(now)
        val atEnd = sameTime.reminders.filter { it.at == endAt }
        assertEquals(
            listOf(WatchReminderKind.START, WatchReminderKind.END),
            atEnd.map { it.kind },
        )

        val many =
            (0 until 30).map { index ->
                val start = day + 12 * hour + index * hour
                outage("many-$index", start, start + 30 * minute)
            }
        val bounded = state(place(many, offsets = setOf(10))).watchReminderPlan(now)
        assertEquals(WATCH_REMINDER_LIMIT, bounded.reminders.size)
        assertEquals(
            WatchReminder(day + 12 * hour - 10 * minute, WatchReminderKind.SOON),
            bounded.reminders.first(),
        )
        assertEquals(
            WatchReminder(day + 35 * hour - 10 * minute, WatchReminderKind.SOON),
            bounded.reminders.last(),
        )
        assertEquals(
            bounded.reminders.sortedWith(
                compareBy<WatchReminder> { it.at }.thenBy { it.kind.code },
            ),
            bounded.reminders,
        )
    }

    @Test
    fun quietHoursAndPauseFilterEachWatchReminderTime() {
        val window = outage("quiet-window", day + 14 * hour, day + 15 * hour)
        val quiet =
            place(
                listOf(window),
                offsets = setOf(30, 5),
                reminderAtEnd = true,
                quietStart = 13 * 60,
                quietEnd = 14 * 60,
            )
        val quietPlan = state(quiet).watchReminderPlan(now)
        assertEquals(
            listOf(WatchReminder(day + 15 * hour, WatchReminderKind.END)),
            quietPlan.reminders,
        )

        val paused =
            place(
                listOf(window),
                offsets = setOf(30, 5),
                reminderAtEnd = true,
                pausedUntil = day + 14 * hour + 30 * minute,
            )
        val pausedPlan = state(paused).watchReminderPlan(now)
        assertEquals(
            listOf(WatchReminder(day + 15 * hour, WatchReminderKind.END)),
            pausedPlan.reminders,
        )

        val resumed = state(paused.copy(pausedUntil = day + 13 * hour)).watchReminderPlan(now)
        assertEquals(
            listOf(
                WatchReminder(day + 13 * hour + 30 * minute, WatchReminderKind.SOON),
                WatchReminder(day + 13 * hour + 55 * minute, WatchReminderKind.SOON),
                WatchReminder(day + 15 * hour, WatchReminderKind.END),
            ),
            resumed.reminders,
        )
        val quietExpired =
            state(quiet.copy(pausedUntil = null, quietStart = null, quietEnd = null))
                .watchReminderPlan(now)
        assertEquals(3, quietExpired.reminders.size)
    }

    @Test
    fun optInRequiresPhoneRemindersAndExcludesPastAndDemoTest() {
        val past = outage("past", day + 8 * hour, day + 9 * hour)
        val future = outage("future", day + 14 * hour, day + 15 * hour)
        val place = place(listOf(past, future))
        assertTrue(
            state(place, watch = false).watchReminderPlan(now).let {
                !it.enabled && it.reminders.isEmpty()
            },
        )
        assertTrue(
            state(place, notify = false).watchReminderPlan(now).let {
                !it.enabled && it.reminders.isEmpty()
            },
        )
        assertTrue(
            state().watchReminderPlan(now).let { !it.enabled && it.reminders.isEmpty() },
        )

        val enabledPlan = state(place).watchReminderPlan(now)
        assertTrue(enabledPlan.enabled)
        assertTrue(enabledPlan.reminders.all { it.at >= now })
        assertFalse(enabledPlan.reminders.any { it.at <= day + 9 * hour })

        val demoTestAt = now + minute
        val demo =
            state(place, demo = true, testAt = demoTestAt, language = Language.FA)
                .watchReminderPlan(now)
        assertTrue(demo.sample)
        assertEquals(Language.FA, demo.language)
        assertFalse(demo.reminders.any { it.at == demoTestAt })
    }

    @Test
    fun rescheduleAndPreferenceChangesProduceANewProductionPlan() {
        val original = outage("window", day + 14 * hour, day + 15 * hour)
        val moved = outage("window", day + 16 * hour, day + 17 * hour)
        val first = state(place(listOf(original))).watchReminderPlan(now)
        assertTrue(first.reminders.any { it.at == day + 14 * hour - 30 * minute })
        val rescheduled = state(place(listOf(moved))).watchReminderPlan(now)
        assertFalse(rescheduled.reminders.any { it.at == day + 14 * hour - 30 * minute })
        assertTrue(rescheduled.reminders.any { it.at == day + 16 * hour - 30 * minute })

        assertFalse(
            state(place(listOf(original)), watch = false).watchReminderPlan(now).enabled,
        )
        assertFalse(
            state(place(listOf(original)), notify = false).watchReminderPlan(now).enabled,
        )
        val persisted =
            Json.decodeFromString<Household>(
                Json.encodeToString(state(place(listOf(original)))),
            )
        assertTrue(persisted.watchReminders)
    }
}
