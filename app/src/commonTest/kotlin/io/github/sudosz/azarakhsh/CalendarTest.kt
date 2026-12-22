package io.github.sudosz.azarakhsh

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlinx.datetime.LocalDate

class CalendarTest {
    @Test
    fun jalaliConvertsKnownModernDatesAndNowruzBoundaries() {
        assertEquals(JalaliDate(1395, 1, 23), jalali(LocalDate(2016, 4, 11)))
        assertEquals(JalaliDate(1378, 10, 11), jalali(LocalDate(2000, 1, 1)))
        assertEquals(JalaliDate(1357, 11, 22), jalali(LocalDate(1979, 2, 11)))
        assertEquals(JalaliDate(1400, 1, 1), jalali(LocalDate(2021, 3, 21)))

        assertEquals(JalaliDate(1402, 12, 29), jalali(LocalDate(2024, 3, 19)))
        assertEquals(JalaliDate(1403, 1, 1), jalali(LocalDate(2024, 3, 20)))
        assertEquals(JalaliDate(1403, 12, 30), jalali(LocalDate(2025, 3, 20)))
        assertEquals(JalaliDate(1404, 1, 1), jalali(LocalDate(2025, 3, 21)))
        assertEquals(JalaliDate(1404, 12, 29), jalali(LocalDate(2026, 3, 20)))
        assertEquals(JalaliDate(1405, 1, 1), jalali(LocalDate(2026, 3, 21)))
        assertEquals(JalaliDate(1405, 12, 29), jalali(LocalDate(2027, 3, 20)))
        assertEquals(JalaliDate(1406, 1, 1), jalali(LocalDate(2027, 3, 21)))
    }

    @Test
    fun jalaliConvertsMonthBoundariesAndTheDesignFixtureWeek() {
        // 20–26 Tir 1405 is 11–17 July 2026.
        assertEquals(JalaliDate(1405, 4, 20), jalali(LocalDate(2026, 7, 11)))
        assertEquals(JalaliDate(1405, 4, 26), jalali(LocalDate(2026, 7, 17)))

        // First six Jalali months have 31 days; the next ones have 30.
        assertEquals(JalaliDate(1405, 6, 31), jalali(LocalDate(2026, 9, 22)))
        assertEquals(JalaliDate(1405, 7, 1), jalali(LocalDate(2026, 9, 23)))

        assertEquals(JalaliDate(1405, 10, 1), jalali(LocalDate(2026, 12, 22)))
    }

    @Test
    fun jalaliSupportsRangeEndpointsAndRejectsDatesOutsideIt() {
        assertEquals(JalaliDate(-61, 1, 1), jalali(LocalDate(560, 3, 20)))
        assertEquals(JalaliDate(1395, 1, 23), jalali(LocalDate(2016, 4, 11)))
        assertEquals(JalaliDate(3177, 12, 29), jalali(LocalDate(3799, 3, 19)))

        assertFailsWith<IllegalArgumentException> { jalali(LocalDate(560, 3, 19)) }
        assertFailsWith<IllegalArgumentException> { jalali(LocalDate(3799, 3, 20)) }
    }

    @Test
    fun tehranDateChangesAtTehranMidnightNotUtcMidnight() {
        // 2026-07-11 00:00 in Asia/Tehran is 2026-07-10T20:30:00Z.
        val midnight = 1_783_715_400_000L
        assertEquals(LocalDate(2026, 7, 10), tehranDate(midnight - 1))
        assertEquals(LocalDate(2026, 7, 11), tehranDate(midnight))

        // 11:25 in Tehran on 11 July 2026 is 07:55Z.
        assertEquals(LocalDate(2026, 7, 11), tehranDate(1_783_756_500_000L))
    }

    @Test
    fun dayStartReturnsTehranMidnightAndRoundTripsThroughTehranDate() {
        assertEquals(1_783_715_400_000L, dayStart(LocalDate(2026, 7, 11)))

        val dates =
            listOf(
                LocalDate(2026, 3, 21),
                LocalDate(2026, 7, 11),
                LocalDate(2026, 12, 22),
                LocalDate(2027, 3, 21),
            )
        for (date in dates) {
            val start = dayStart(date)
            assertEquals(date, tehranDate(start))
            assertEquals(date, tehranDate(start + 24 * HOUR - 1))
            assertEquals(date, tehranDate(start + 12 * HOUR))
        }
    }

    @Test
    fun tehranHelpersHandleHistoricalDaylightSavingTransitions() {
        // Iran observed DST in 2021: 22 March began at 01:00 (+04:30), not 00:00.
        val springStart = 1_616_358_600_000L
        assertEquals(springStart, dayStart(LocalDate(2021, 3, 22)))
        assertEquals(LocalDate(2021, 3, 22), tehranDate(springStart))
        assertEquals(LocalDate(2021, 3, 21), tehranDate(springStart - 1))

        // 22 September 2021 was back on +03:30 after the overnight fall-back.
        val autumnStart = 1_632_256_200_000L
        assertEquals(autumnStart, dayStart(LocalDate(2021, 9, 22)))
        assertEquals(LocalDate(2021, 9, 22), tehranDate(autumnStart))
        assertEquals(LocalDate(2021, 9, 21), tehranDate(autumnStart - 1))
    }

    private companion object {
        const val HOUR = 3_600_000L
    }
}
