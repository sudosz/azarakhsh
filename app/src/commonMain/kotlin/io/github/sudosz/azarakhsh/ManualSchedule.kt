package io.github.sudosz.azarakhsh

import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.Serializable

internal const val MANUAL_SCHEDULE_VERSION = 1
internal const val MAX_MANUAL_WEEKLY_RULES = 256
internal const val MAX_MANUAL_DATED_RULES = 512
internal const val MAX_MANUAL_OVERRIDES = 512
internal const val MAX_MANUAL_OVERRIDE_INTERVALS = 64

private const val MINUTES_PER_DAY = 24 * 60
private val TEHRAN = TimeZone.of("Asia/Tehran")

/**
 * A local civil-time interval in Tehran. Minutes are measured from local midnight. A same-day
 * interval requires `startMinute < endMinute`; an [overnight] interval requires `endMinute <
 * startMinute` and ends on the following local date. `startMinute` is in `0 until 1440`, and
 * `endMinute` is in `0..1440` (1440 denotes local 24:00 for a same-day interval). Equal endpoints,
 * reversed flags and out-of-range minutes are invalid.
 */
@Serializable
internal data class ManualInterval(
    val startMinute: Int,
    val endMinute: Int,
    val overnight: Boolean = false,
)

/** Weekly interval on ISO weekdays Monday=1 through Sunday=7. */
@Serializable internal data class WeeklyInterval(val days: Set<Int>, val interval: ManualInterval)

/** One-off interval starting on the canonical ISO Gregorian [date] `yyyy-MM-dd`. */
@Serializable internal data class DatedInterval(val date: String, val interval: ManualInterval)

/**
 * Replaces intervals whose **start date** is [date]: an empty [intervals] list skips that date,
 * while a nonempty list suppresses weekly and dated rules for that start date and uses only
 * [intervals]. An overnight interval starting on an earlier date is not suppressed and remains
 * active into this date; overlapping windows are merged across rules and dates.
 */
@Serializable internal data class DayOverride(val date: String, val intervals: List<ManualInterval>)

/**
 * Versioned, self-contained manual outage rules, independent of [Place].
 *
 * Version 1 is the only supported schema version. Rules are bounded to [MAX_MANUAL_WEEKLY_RULES]
 * weekly entries, [MAX_MANUAL_DATED_RULES] dated entries, [MAX_MANUAL_OVERRIDES] overrides and
 * [MAX_MANUAL_OVERRIDE_INTERVALS] intervals per override. Exact duplicate weekly/dated/override
 * interval rules and duplicate override dates are invalid. Empty weekly days, malformed or
 * non-canonical dates, invalid intervals and dates whose Tehran local times fall in a daylight
 * saving gap are invalid. Identical projected windows are deduplicated and overlapping or touching
 * windows are merged.
 */
@Serializable
internal data class ManualSchedule(
    val version: Int = MANUAL_SCHEDULE_VERSION,
    val weekly: List<WeeklyInterval> = emptyList(),
    val dated: List<DatedInterval> = emptyList(),
    val overrides: List<DayOverride> = emptyList(),
)

/** Structural and date-time validity of the manual rules. */
internal fun ManualSchedule.isValid(): Boolean {
    if (version != MANUAL_SCHEDULE_VERSION) return false
    if (weekly.size > MAX_MANUAL_WEEKLY_RULES) return false
    if (dated.size > MAX_MANUAL_DATED_RULES) return false
    if (overrides.size > MAX_MANUAL_OVERRIDES) return false
    if (weekly.distinct().size != weekly.size) return false
    if (dated.distinct().size != dated.size) return false

    for (rule in weekly) {
        if (rule.days.isEmpty() || rule.days.size > 7) return false
        if (rule.days.any { it !in 1..7 }) return false
        if (!rule.interval.isValidInterval()) return false
    }

    for (rule in dated) {
        val date = parseCanonicalDate(rule.date) ?: return false
        if (!rule.interval.isValidInterval()) return false
        if (!rule.interval.existsOn(date)) return false
    }

    val overrideDates = HashSet<String>()
    for (override in overrides) {
        val date = parseCanonicalDate(override.date) ?: return false
        if (!overrideDates.add(override.date)) return false
        if (override.intervals.size > MAX_MANUAL_OVERRIDE_INTERVALS) return false
        if (override.intervals.distinct().size != override.intervals.size) return false
        for (interval in override.intervals) {
            if (!interval.isValidInterval()) return false
            if (!interval.existsOn(date)) return false
        }
    }
    return true
}

/**
 * Projects manual rules into a rolling [Feed] covering Tehran local yesterday through 15 days
 * ahead, plus the following day so an overnight interval starting on the last day is fully covered.
 * Start dates are yesterday through 15 days ahead inclusive; date strings are canonical ISO
 * Gregorian dates in Asia/Tehran. Nonexistent local times are rejected for dated rules and skipped
 * for projected weekly occurrences; valid ambiguous times resolve deterministically and round-trip
 * through Tehran local time.
 *
 * Identical projected windows are deduplicated and overlapping or touching windows are merged
 * across weekly, dated and overnight rules. Outage IDs are deterministic (`manual:<start>:<end>`)
 * and stable across projections. Invalid rules fail closed to `Feed(null, SyncStatus.UNKNOWN)`. The
 * returned feed uses [SyncStatus.UNKNOWN] so manual rules never claim provider freshness; callers
 * own manual provenance on [Place] and must account for `plan()` currently filtering UNKNOWN feeds.
 */
internal fun ManualSchedule.manualFeed(now: Long): Feed {
    if (!isValid()) return Feed(schedule = null, status = SyncStatus.UNKNOWN)
    val today =
        runCatching { tehranDate(now) }.getOrNull()
            ?: return Feed(schedule = null, status = SyncStatus.UNKNOWN)
    val projection =
        runCatching {
            val first = today.plus(-1, DateTimeUnit.DAY)
            val last = today.plus(15, DateTimeUnit.DAY)
            val overridesByDate = overrides.associate { it.date to it.intervals }
            val datedByDate = dated.groupBy { it.date }
            val windows = ArrayList<Pair<Long, Long>>()
            for (offset in -1..15) {
                val date = today.plus(offset, DateTimeUnit.DAY)
                val key = date.toString()
                val intervals =
                    overridesByDate[key]
                        ?: buildList {
                            datedByDate[key]?.forEach { add(it.interval) }
                            val isoDay = date.dayOfWeek.ordinal + 1
                            weekly.forEach { rule ->
                                if (isoDay in rule.days) add(rule.interval)
                            }
                        }
                for (interval in intervals) {
                    val start = localInstant(date, interval.startMinute) ?: continue
                    val endDate = if (interval.overnight) date.plus(1, DateTimeUnit.DAY) else date
                    val end = localInstant(endDate, interval.endMinute) ?: continue
                    if (end > start) windows += start to end
                }
            }
            val merged = mergeManualWindows(windows)
            val outages = merged.map { (start, end) ->
                Outage(id = "manual:$start:$end", start = start, end = end)
            }
            val from = dayStart(first)
            val until =
                maxOf(
                    dayStart(last.plus(2, DateTimeUnit.DAY)),
                    outages.maxOfOrNull { it.end } ?: Long.MIN_VALUE,
                )
            Schedule(
                revision = MANUAL_SCHEDULE_VERSION.toLong(),
                checkedAt = now,
                from = from,
                until = until,
                outages = outages,
            )
        }
            .getOrNull() ?: return Feed(schedule = null, status = SyncStatus.UNKNOWN)
    return Feed(schedule = projection, status = SyncStatus.UNKNOWN)
}

private fun ManualInterval.isValidInterval(): Boolean {
    if (startMinute !in 0 until MINUTES_PER_DAY) return false
    if (endMinute !in 0..MINUTES_PER_DAY) return false
    return if (overnight) endMinute < startMinute else endMinute > startMinute
}

private fun parseCanonicalDate(raw: String): LocalDate? {
    if (raw.length != 10) return null
    val date = runCatching { LocalDate.parse(raw) }.getOrNull() ?: return null
    if (date.year !in 1..9999 || date.toString() != raw) return null
    return date
}

private fun ManualInterval.existsOn(date: LocalDate): Boolean {
    val start = localInstant(date, startMinute) ?: return false
    val endDate = if (overnight) date.plus(1, DateTimeUnit.DAY) else date
    val end = localInstant(endDate, endMinute) ?: return false
    return end > start
}

/**
 * Resolves a Tehran local civil minute-of-day to epoch milliseconds. A daylight-saving gap makes
 * the local time nonexistent; this is detected by requiring an exact local round-trip.
 */
private fun localInstant(date: LocalDate, minute: Int): Long? {
    if (minute !in 0..MINUTES_PER_DAY) return null
    val dayOffset = minute / MINUTES_PER_DAY
    val minuteOfDay = minute % MINUTES_PER_DAY
    val localDate = if (dayOffset == 0) date else date.plus(dayOffset, DateTimeUnit.DAY)
    val hour = minuteOfDay / 60
    val minutePart = minuteOfDay % 60
    val local = LocalDateTime(localDate, LocalTime(hour, minutePart))
    val instant = runCatching { local.toInstant(TEHRAN) }.getOrNull() ?: return null
    val roundTrip = instant.toLocalDateTime(TEHRAN)
    if (roundTrip.date != localDate || roundTrip.hour != hour || roundTrip.minute != minutePart) {
        return null
    }
    return instant.toEpochMilliseconds()
}

private fun mergeManualWindows(windows: List<Pair<Long, Long>>): List<Pair<Long, Long>> {
    if (windows.isEmpty()) return emptyList()
    val sorted = windows.sortedWith(compareBy({ it.first }, { it.second }))
    val merged = ArrayList<Pair<Long, Long>>()
    var start = sorted.first().first
    var end = sorted.first().second
    for (index in 1 until sorted.size) {
        val (nextStart, nextEnd) = sorted[index]
        if (nextStart <= end) {
            if (nextEnd > end) end = nextEnd
        } else {
            merged += start to end
            start = nextStart
            end = nextEnd
        }
    }
    merged += start to end
    return merged
}
