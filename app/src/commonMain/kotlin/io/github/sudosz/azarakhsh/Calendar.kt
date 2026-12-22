package io.github.sudosz.azarakhsh

import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.Serializable

private val TEHRAN = TimeZone.of("Asia/Tehran")

/** A date in the Solar Hijri (Jalali) calendar: [month] 1..12, [day] 1..31. */
@Serializable data class JalaliDate(val year: Int, val month: Int, val day: Int)

/**
 * Returns the calendar date in Asia/Tehran for [epochMillis], regardless of the device time zone.
 */
fun tehranDate(epochMillis: Long): LocalDate =
    Instant.fromEpochMilliseconds(epochMillis).toLocalDateTime(TEHRAN).date

/**
 * Returns the first instant of [date] in Asia/Tehran as Unix milliseconds. On a daylight-saving gap
 * this is the first valid instant of the day.
 */
fun dayStart(date: LocalDate): Long = date.atStartOfDayIn(TEHRAN).toEpochMilliseconds()

/**
 * Converts a Gregorian [LocalDate] to a Jalali date using Borkowski's algorithm.
 *
 * Supported Jalali years are -61..3177 (Gregorian 560-03-20 through 3799-03-19). Dates outside that
 * range throw [IllegalArgumentException].
 */
fun jalali(date: LocalDate): JalaliDate {
    val jdn =
        gregorianToJdn(date.year.toLong(), date.monthNumber.toLong(), date.dayOfMonth.toLong())
    return jdnToJalali(jdn)
}

// Borkowski's 33-year break table for the Persian calendar, in Jalali years.
private val JALALI_BREAKS =
    longArrayOf(
        -61,
        9,
        38,
        199,
        426,
        686,
        756,
        818,
        1111,
        1181,
        1210,
        1635,
        2060,
        2097,
        2192,
        2262,
        2324,
        2394,
        2456,
        3178,
    )
private const val MIN_JALALI_YEAR = -61L
private const val MAX_JALALI_YEAR = 3177L

private val FIRST_JALALI_JDN = jdnOfJalali(MIN_JALALI_YEAR, 1L, 1L)
private val LAST_JALALI_JDN =
    jdnOfJalali(
        MAX_JALALI_YEAR,
        12L,
        jalaliMonthLength(MAX_JALALI_YEAR, 12L),
    )

private data class JalCal(val leap: Long, val gy: Long, val march: Long)

/**
 * Returns the number of years since the last Jalali leap year (0 means the year is leap), the
 * Gregorian year of Farvardin 1, and the March day of Farvardin 1.
 */
private fun jalCal(jy: Long): JalCal {
    if (jy < MIN_JALALI_YEAR || jy > MAX_JALALI_YEAR) {
        throw IllegalArgumentException(
            "Jalali year $jy is outside $MIN_JALALI_YEAR..$MAX_JALALI_YEAR",
        )
    }
    val gy = jy + 621
    var leapJ = -14L
    var jp = JALALI_BREAKS[0]
    var jump = 0L
    for (i in 1 until JALALI_BREAKS.size) {
        val jm = JALALI_BREAKS[i]
        jump = jm - jp
        if (jy < jm) break
        leapJ += (jump / 33) * 8 + ((jump % 33) / 4)
        jp = jm
    }
    val n = jy - jp
    leapJ += (n / 33) * 8 + ((n % 33 + 3) / 4)
    if (jump % 33 == 4L && jump - n == 4L) leapJ += 1

    val leapG = gy / 4 - ((gy / 100 + 1) * 3) / 4 - 150
    val march = 20 + leapJ - leapG

    var adjusted = n
    if (jump - n < 6L) adjusted = n - jump + ((jump + 4L) / 33L) * 33L
    var leap = ((adjusted + 1) % 33 - 1) % 4
    if (leap == -1L) leap = 4L
    return JalCal(leap = leap, gy = gy, march = march)
}

private fun jalaliMonthLength(jy: Long, jm: Long): Long =
    when {
        jm <= 6 -> 31L
        jm <= 11 -> 30L
        jalCal(jy).leap == 0L -> 30L
        else -> 29L
    }

private fun jdnOfJalali(jy: Long, jm: Long, jd: Long): Long {
    val cal = jalCal(jy)
    return gregorianToJdn(cal.gy, 3L, cal.march) + (jm - 1L) * 31L - (jm / 7L) * (jm - 7L) + jd - 1L
}

private fun gregorianToJdn(gy: Long, gm: Long, gd: Long): Long {
    var d =
        ((gy + (gm - 8) / 6 + 100100) * 1461) / 4 + (153 * ((gm + 9) % 12) + 2) / 5 + gd - 34840408
    d = d - (((gy + 100100 + (gm - 8) / 6) / 100) * 3) / 4 + 752
    return d
}

private fun gregorianYearFromJdn(jdn: Long): Long {
    var j = 4 * jdn + 139361631
    j += (((4 * jdn + 183187720) / 146097) * 3) / 4 * 4 - 3908
    val i = ((j % 1461) / 4) * 5 + 308
    val gm = (i / 153) % 12 + 1
    return j / 1461 - 100100 + (8 - gm) / 6
}

private fun jdnToJalali(jdn: Long): JalaliDate {
    if (jdn < FIRST_JALALI_JDN || jdn > LAST_JALALI_JDN) {
        throw IllegalArgumentException("Gregorian date is outside the supported Jalali range")
    }

    val gy = gregorianYearFromJdn(jdn)
    var jy = minOf(gy - 621, MAX_JALALI_YEAR)
    val cal = jalCal(jy)
    val jdn1f = gregorianToJdn(cal.gy, 3L, cal.march)

    // Days since Farvardin 1 of the Jalali year.
    var k = jdn - jdn1f
    if (k >= 0) {
        if (k <= 185L) {
            return JalaliDate(
                year = jy.toInt(),
                month = (1L + k / 31L).toInt(),
                day = (k % 31L + 1L).toInt(),
            )
        }
        k -= 186L
    } else {
        // The date belongs to the previous Jalali year.
        jy -= 1L
        k += 179L
        if (cal.leap == 1L) k += 1L
    }
    return JalaliDate(
        year = jy.toInt(),
        month = (7L + k / 30L).toInt(),
        day = (k % 30L + 1L).toInt(),
    )
}
