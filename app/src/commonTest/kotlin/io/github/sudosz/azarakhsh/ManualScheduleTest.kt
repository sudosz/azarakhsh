package io.github.sudosz.azarakhsh

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

class ManualScheduleTest {
    private val tehran = TimeZone.of("Asia/Tehran")
    private val now = dayStart(LocalDate(2026, 7, 11)) + 12 * HOUR

    @Test
    fun compactWeekdaysRetainIsoIdentifiersAndLocalizedOrder() {
        val fa = Words(Language.FA)
        val en = Words(Language.EN)
        val tr = Words(Language.TR)
        assertEquals(listOf(6, 7, 1, 2, 3, 4, 5), fa.manualWeekdayOrder)
        assertEquals(
            listOf("ش", "ی", "د", "س", "چ", "پ", "ج"),
            fa.manualWeekdayOrder.map(fa::manualWeekdayShort),
        )
        assertEquals(listOf(7, 1, 2, 3, 4, 5, 6), en.manualWeekdayOrder)
        assertEquals(
            listOf("Su", "Mo", "Tu", "We", "Th", "Fr", "Sa"),
            en.manualWeekdayOrder.map(en::manualWeekdayShort),
        )
        assertEquals((1..7).toList(), tr.manualWeekdayOrder)
        for (words in listOf(fa, en, tr)) {
            assertEquals((1..7).toSet(), words.manualWeekdayOrder.toSet())
            assertEquals(7, words.manualWeekdayOrder.map(words::manualWeekdayShort).toSet().size)
            assertTrue(words.manualWeekdayOrder.all { words.manualWeekdayShort(it).length <= 2 })
            assertTrue(
                words.manualWeekdayOrder.all {
                    words.manualWeekday(it) != words.manualWeekdayShort(it)
                },
            )
        }
        assertEquals("شنبه، یکشنبه، دوشنبه", fa.manualWeekdays(setOf(1, 6, 7)))
        assertEquals("Sunday, Monday, Saturday", en.manualWeekdays(setOf(1, 6, 7)))
        assertEquals("جمعه", fa.manualWeekday(5))
        assertEquals("Friday", en.manualWeekday(5))
    }

    @Test
    fun weeklyRulesExcludeFridayAndMergeMultipleRules() {
        val schedule =
            ManualSchedule(
                weekly =
                    listOf(
                        WeeklyInterval(setOf(1, 2, 3, 4, 6, 7), ManualInterval(10 * 60, 12 * 60)),
                        WeeklyInterval(setOf(1), ManualInterval(18 * 60, 19 * 60 + 30)),
                        WeeklyInterval(setOf(1), ManualInterval(11 * 60, 13 * 60)),
                    ),
            )
        assertTrue(schedule.isValid())

        val feed = schedule.manualFeed(now)
        assertEquals(SyncStatus.UNKNOWN, feed.status)
        val projection = feed.schedule ?: error("missing projection")
        assertEquals(dayStart(LocalDate(2026, 7, 10)), projection.from)
        assertEquals(dayStart(LocalDate(2026, 7, 28)), projection.until)
        assertTrue(projection.isValid())

        val outages = projection.outages
        assertEquals(outages.map { it.start }.sorted(), outages.map { it.start })
        assertEquals(outages.size, outages.map { it.id }.toSet().size)
        assertTrue(outages.all { it.id == "manual:${it.start}:${it.end}" })
        assertEquals(outages, schedule.manualFeed(now + HOUR).schedule?.outages)

        assertEquals(
            listOf(
                at("2026-07-13", 10) to at("2026-07-13", 13),
                at("2026-07-13", 18) to at("2026-07-13", 19, 30),
            ),
            dayWindows(outages, "2026-07-13"),
        )
        assertEquals(
            listOf(at("2026-07-14", 10) to at("2026-07-14", 12)),
            dayWindows(outages, "2026-07-14"),
        )
        assertTrue(dayWindows(outages, "2026-07-17").isEmpty())
        assertTrue(dayWindows(outages, "2026-07-24").isEmpty())
    }

    @Test
    fun datedRulesAndOverridesReplaceByStartDate() {
        val schedule =
            ManualSchedule(
                weekly =
                    listOf(
                        WeeklyInterval(setOf(1, 3), ManualInterval(8 * 60, 9 * 60)),
                        WeeklyInterval(setOf(2), ManualInterval(23 * 60, 60, overnight = true)),
                    ),
                dated = listOf(DatedInterval("2026-07-14", ManualInterval(7 * 60, 7 * 60 + 30))),
                overrides =
                    listOf(
                        DayOverride("2026-07-13", listOf(ManualInterval(6 * 60, 7 * 60))),
                        DayOverride("2026-07-14", listOf(ManualInterval(12 * 60, 13 * 60))),
                        DayOverride("2026-07-15", emptyList()),
                        DayOverride("2026-07-22", listOf(ManualInterval(5 * 60, 6 * 60))),
                    ),
            )
        assertTrue(schedule.isValid())

        val outages = windows(schedule)
        assertEquals(
            listOf(at("2026-07-13", 6) to at("2026-07-13", 7)),
            dayWindows(outages, "2026-07-13"),
        )
        assertEquals(
            listOf(at("2026-07-14", 12) to at("2026-07-14", 13)),
            dayWindows(outages, "2026-07-14"),
        )
        assertTrue(dayWindows(outages, "2026-07-15").isEmpty())
        assertEquals(
            listOf(at("2026-07-21", 23) to at("2026-07-22", 1)),
            dayWindows(outages, "2026-07-21"),
        )
        assertEquals(
            listOf(at("2026-07-22", 5) to at("2026-07-22", 6)),
            dayWindows(outages, "2026-07-22"),
        )
        assertTrue(
            outages.any {
                it.start == at("2026-07-21", 23) && it.end == at("2026-07-22", 1)
            },
        )
    }

    @Test
    fun overnightWindowsRespectRollingHorizonAndNextDayCoverage() {
        val schedule =
            ManualSchedule(
                dated =
                    listOf(
                        DatedInterval("2026-07-09", ManualInterval(0, 60)),
                        DatedInterval("2026-07-10", ManualInterval(1380, 120, overnight = true)),
                        DatedInterval("2026-07-26", ManualInterval(1380, 120, overnight = true)),
                        DatedInterval("2026-07-27", ManualInterval(0, 60)),
                    ),
            )
        assertTrue(schedule.isValid())

        val projection = schedule.manualFeed(now).schedule ?: error("missing projection")
        assertEquals(dayStart(LocalDate(2026, 7, 10)), projection.from)
        assertEquals(dayStart(LocalDate(2026, 7, 28)), projection.until)
        assertEquals(
            listOf(
                at("2026-07-10", 23) to at("2026-07-11", 2),
                at("2026-07-26", 23) to at("2026-07-27", 2),
            ),
            projection.outages.map { it.start to it.end },
        )
        assertTrue(projection.outages.all { it.end <= projection.until })

        val lateNightTehran = dayStart(LocalDate(2026, 7, 11)) + 30 * MINUTE
        val lateProjection = schedule.manualFeed(lateNightTehran).schedule ?: error("missing")
        assertEquals(dayStart(LocalDate(2026, 7, 10)), lateProjection.from)
        assertEquals(dayStart(LocalDate(2026, 7, 28)), lateProjection.until)
    }

    @Test
    fun deduplicatesIdenticalWindowsAndMergesOverlapsAndTouchingWindows() {
        val schedule =
            ManualSchedule(
                weekly =
                    listOf(
                        WeeklyInterval(setOf(1), ManualInterval(10 * 60, 12 * 60)),
                        WeeklyInterval(setOf(1, 2), ManualInterval(10 * 60, 12 * 60)),
                    ),
                dated =
                    listOf(
                        DatedInterval("2026-07-13", ManualInterval(11 * 60, 13 * 60)),
                        DatedInterval("2026-07-13", ManualInterval(13 * 60, 14 * 60)),
                    ),
            )
        assertTrue(schedule.isValid())
        val outages = windows(schedule)
        assertEquals(
            listOf(at("2026-07-13", 10) to at("2026-07-13", 14)),
            dayWindows(outages, "2026-07-13"),
        )
        assertEquals(
            listOf(at("2026-07-14", 10) to at("2026-07-14", 12)),
            dayWindows(outages, "2026-07-14"),
        )
        assertEquals(outages.size, outages.map { it.start to it.end }.toSet().size)
        assertEquals(outages.size, outages.map { it.id }.toSet().size)
    }

    @Test
    fun editsAndCancelRemoveOldWindowsAndKeepUnchangedIdsAndPlanStable() {
        val original =
            ManualSchedule(
                weekly = listOf(WeeklyInterval(setOf(1), ManualInterval(10 * 60, 12 * 60))),
            )
        val edited =
            original.copy(
                overrides =
                    listOf(
                        DayOverride("2026-07-13", listOf(ManualInterval(15 * 60, 16 * 60))),
                    ),
            )
        val skipped = original.copy(overrides = listOf(DayOverride("2026-07-20", emptyList())))
        val cancelled = ManualSchedule()
        assertTrue(original.isValid())
        assertTrue(edited.isValid())
        assertTrue(skipped.isValid())
        assertTrue(cancelled.isValid())

        val originalWindows = windows(original)
        val editedWindows = windows(edited)
        val skippedWindows = windows(skipped)
        assertEquals(
            listOf(at("2026-07-13", 10) to at("2026-07-13", 12)),
            dayWindows(originalWindows, "2026-07-13"),
        )
        assertEquals(
            listOf(at("2026-07-13", 15) to at("2026-07-13", 16)),
            dayWindows(editedWindows, "2026-07-13"),
        )
        val original20 = originalWindows.single { tehranDate(it.start) == LocalDate(2026, 7, 20) }
        val edited20 = editedWindows.single { tehranDate(it.start) == LocalDate(2026, 7, 20) }
        assertEquals(original20, edited20)
        assertTrue(dayWindows(skippedWindows, "2026-07-20").isEmpty())
        assertEquals(
            dayWindows(originalWindows, "2026-07-13"),
            dayWindows(skippedWindows, "2026-07-13"),
        )
        assertTrue(windows(cancelled).isEmpty())

        val originalReminders =
            plan(original.manualFeed(now).copy(status = SyncStatus.STALE), now, setOf(0))
        val editedReminders =
            plan(edited.manualFeed(now).copy(status = SyncStatus.STALE), now, setOf(0))
        assertEquals(
            listOf(at("2026-07-13", 10), at("2026-07-20", 10)),
            originalReminders.map { it.at },
        )
        assertEquals(
            listOf(at("2026-07-13", 15), at("2026-07-20", 10)),
            editedReminders.map { it.at },
        )
        assertEquals(
            originalReminders.single { it.at == at("2026-07-20", 10) }.id,
            editedReminders.single { it.at == at("2026-07-20", 10) }.id,
        )
        assertTrue(
            plan(
                    cancelled.manualFeed(now).copy(status = SyncStatus.STALE),
                    now,
                    setOf(0),
                )
                .isEmpty(),
        )
    }

    @Test
    fun serializationRoundTripsRulesAndDefaults() {
        val schedule =
            ManualSchedule(
                weekly =
                    listOf(
                        WeeklyInterval(setOf(1, 5), ManualInterval(1380, 60, overnight = true)),
                    ),
                dated = listOf(DatedInterval("2026-07-14", ManualInterval(60, 120))),
                overrides =
                    listOf(
                        DayOverride("2026-07-15", listOf(ManualInterval(120, 180))),
                        DayOverride("2026-07-16", emptyList()),
                    ),
            )
        val encoded = Json.encodeToString(schedule)
        val decoded = Json.decodeFromString<ManualSchedule>(encoded)
        assertEquals(schedule, decoded)
        assertTrue(decoded.isValid())

        val defaults = Json.decodeFromString<ManualSchedule>("{}")
        assertEquals(ManualSchedule(), defaults)
        assertEquals(1, defaults.version)
        assertTrue(defaults.isValid())
    }

    @Test
    fun invalidRulesFailClosedAndValidationCoversMalformsDuplicatesAndBounds() {
        fun weekly(
            interval: ManualInterval,
            days: Set<Int> = setOf(1),
        ) = ManualSchedule(weekly = listOf(WeeklyInterval(days, interval)))

        assertTrue(ManualSchedule().isValid())
        assertFalse(ManualSchedule(version = 0).isValid())
        assertFalse(ManualSchedule(version = 2).isValid())
        assertTrue(weekly(ManualInterval(0, 1440)).isValid())
        assertTrue(weekly(ManualInterval(1380, 60, overnight = true)).isValid())
        assertFalse(weekly(ManualInterval(0, 0)).isValid())
        assertFalse(weekly(ManualInterval(30, 30, overnight = true)).isValid())
        assertFalse(weekly(ManualInterval(60, 30)).isValid())
        assertFalse(weekly(ManualInterval(30, 60, overnight = true)).isValid())
        assertFalse(weekly(ManualInterval(-1, 60)).isValid())
        assertFalse(weekly(ManualInterval(0, 1441)).isValid())
        assertFalse(weekly(ManualInterval(1440, 1440)).isValid())
        assertFalse(weekly(ManualInterval(0, 60), emptySet()).isValid())
        assertFalse(weekly(ManualInterval(0, 60), setOf(0)).isValid())
        assertFalse(weekly(ManualInterval(0, 60), setOf(8)).isValid())

        val duplicateWeekly =
            ManualSchedule(
                weekly =
                    listOf(
                        WeeklyInterval(setOf(1), ManualInterval(0, 60)),
                        WeeklyInterval(setOf(1), ManualInterval(0, 60)),
                    ),
            )
        val duplicateDated =
            ManualSchedule(
                dated =
                    listOf(
                        DatedInterval("2026-07-14", ManualInterval(0, 60)),
                        DatedInterval("2026-07-14", ManualInterval(0, 60)),
                    ),
            )
        val duplicateOverrideDates =
            ManualSchedule(
                overrides =
                    listOf(
                        DayOverride("2026-07-14", emptyList()),
                        DayOverride("2026-07-14", listOf(ManualInterval(0, 60))),
                    ),
            )
        val duplicateOverrideIntervals =
            ManualSchedule(
                overrides =
                    listOf(
                        DayOverride(
                            "2026-07-14",
                            listOf(ManualInterval(0, 60), ManualInterval(0, 60)),
                        ),
                    ),
            )
        assertFalse(duplicateWeekly.isValid())
        assertFalse(duplicateDated.isValid())
        assertFalse(duplicateOverrideDates.isValid())
        assertFalse(duplicateOverrideIntervals.isValid())
        assertTrue(
            ManualSchedule(overrides = listOf(DayOverride("2026-07-14", emptyList()))).isValid(),
        )

        for (badDate in
            listOf(
                "2026-7-14",
                "2026-07-32",
                "2026-02-30",
                "20260714",
                "2026-07-14T00:00",
                "0000-01-01",
                "10000-01-01",
            )) {
            assertFalse(
                ManualSchedule(
                        dated = listOf(DatedInterval(badDate, ManualInterval(60, 120))),
                    )
                    .isValid(),
                badDate,
            )
            assertFalse(
                ManualSchedule(overrides = listOf(DayOverride(badDate, emptyList()))).isValid(),
                badDate,
            )
        }

        val tooManyWeekly =
            ManualSchedule(
                weekly =
                    List(257) { index ->
                        WeeklyInterval(setOf(1), ManualInterval(index, index + 1))
                    },
            )
        val tooManyDated =
            ManualSchedule(
                dated =
                    List(513) { index ->
                        DatedInterval(
                            LocalDate(2026, 1, 1).plus(index, DateTimeUnit.DAY).toString(),
                            ManualInterval(60, 120),
                        )
                    },
            )
        val tooManyOverrides =
            ManualSchedule(
                overrides =
                    List(513) { index ->
                        DayOverride(
                            LocalDate(2026, 1, 1).plus(index, DateTimeUnit.DAY).toString(),
                            emptyList(),
                        )
                    },
            )
        val tooManyOverrideIntervals =
            ManualSchedule(
                overrides =
                    listOf(
                        DayOverride(
                            "2026-07-14",
                            List(65) { index -> ManualInterval(index * 10, index * 10 + 5) },
                        ),
                    ),
            )
        assertFalse(tooManyWeekly.isValid())
        assertFalse(tooManyDated.isValid())
        assertFalse(tooManyOverrides.isValid())
        assertFalse(tooManyOverrideIntervals.isValid())

        val invalidFeed = ManualSchedule(version = 2).manualFeed(now)
        assertEquals(SyncStatus.UNKNOWN, invalidFeed.status)
        assertEquals(null, invalidFeed.schedule)
    }

    @Test
    fun tehranDstGapRejectsDatedTimesSkipsWeeklyOccurrenceAndFallBackRoundTrips() {
        val springNow = dayStart(LocalDate(2021, 3, 21)) + 12 * HOUR
        val everyMonday =
            ManualSchedule(weekly = listOf(WeeklyInterval(setOf(1), ManualInterval(0, 60))))
        assertTrue(everyMonday.isValid())
        val springWindows = windows(everyMonday, springNow)
        assertEquals(
            listOf(LocalDate(2021, 3, 29), LocalDate(2021, 4, 5)),
            springWindows.map { tehranDate(it.start) },
        )
        for (outage in springWindows) {
            val start = Instant.fromEpochMilliseconds(outage.start).toLocalDateTime(tehran)
            val end = Instant.fromEpochMilliseconds(outage.end).toLocalDateTime(tehran)
            assertEquals(start.date, tehranDate(outage.start))
            assertEquals(0, start.hour)
            assertEquals(0, start.minute)
            assertEquals(start.date, end.date)
            assertEquals(1, end.hour)
            assertEquals(0, end.minute)
            assertEquals(
                outage.start,
                LocalDateTime(start.date, LocalTime(0, 0)).toInstant(tehran).toEpochMilliseconds(),
            )
        }
        assertFalse(
            ManualSchedule(
                    dated = listOf(DatedInterval("2021-03-22", ManualInterval(0, 60))),
                )
                .isValid(),
        )
        assertFalse(
            ManualSchedule(
                    overrides =
                        listOf(
                            DayOverride("2021-03-22", listOf(ManualInterval(0, 60))),
                        ),
                )
                .isValid(),
        )

        val fallSchedule =
            ManualSchedule(
                dated =
                    listOf(
                        DatedInterval("2021-09-21", ManualInterval(23 * 60, 23 * 60 + 30)),
                    ),
            )
        assertTrue(fallSchedule.isValid())
        val fallNow = dayStart(LocalDate(2021, 9, 21)) + 12 * HOUR
        val fallWindows = windows(fallSchedule, fallNow)
        assertEquals(1, fallWindows.size)
        val fallStart =
            Instant.fromEpochMilliseconds(fallWindows.single().start).toLocalDateTime(tehran)
        val fallEnd =
            Instant.fromEpochMilliseconds(fallWindows.single().end).toLocalDateTime(tehran)
        assertEquals(LocalDate(2021, 9, 21), fallStart.date)
        assertEquals(23, fallStart.hour)
        assertEquals(0, fallStart.minute)
        assertEquals(LocalDate(2021, 9, 21), fallEnd.date)
        assertEquals(23, fallEnd.hour)
        assertEquals(30, fallEnd.minute)
        assertEquals(30 * MINUTE, fallWindows.single().end - fallWindows.single().start)
    }

    @Test
    fun planProducesStableUniqueRemindersFromManualWindowsWhenStatusAccepted() {
        val schedule =
            ManualSchedule(
                weekly = listOf(WeeklyInterval(setOf(1), ManualInterval(10 * 60, 12 * 60))),
            )
        val feed = schedule.manualFeed(now)
        assertEquals(SyncStatus.UNKNOWN, feed.status)

        val accepted = feed.copy(status = SyncStatus.STALE)
        val reminders = plan(accepted, now, setOf(0, 30))
        assertEquals(
            listOf(
                at("2026-07-13", 9, 30),
                at("2026-07-13", 10),
                at("2026-07-20", 9, 30),
                at("2026-07-20", 10),
            ),
            reminders.map { it.at },
        )
        assertEquals(reminders.size, reminders.map { it.id }.toSet().size)
        assertTrue(reminders.all { it.outage.id.startsWith("manual:") })
        assertEquals(reminders.map { it.id }.toSet().size, reminders.map { it.id }.size)

        val laterAccepted = schedule.manualFeed(now + 2 * HOUR).copy(status = SyncStatus.STALE)
        val later = plan(laterAccepted, now + 2 * HOUR, setOf(0, 30))
        assertEquals(reminders.map { it.id }, later.map { it.id })
        assertEquals(reminders.map { it.at }, later.map { it.at })
    }

    private fun windows(schedule: ManualSchedule, at: Long = now): List<Outage> =
        schedule.manualFeed(at).schedule?.outages ?: error("missing projection")

    private fun dayWindows(outages: List<Outage>, date: String): List<Pair<Long, Long>> =
        outages.filter { tehranDate(it.start) == LocalDate.parse(date) }.map { it.start to it.end }

    private fun at(date: String, hour: Int, minute: Int = 0): Long =
        dayStart(LocalDate.parse(date)) + hour * HOUR + minute * MINUTE

    private companion object {
        const val MINUTE = 60_000L
        const val HOUR = 60 * MINUTE
    }
}
