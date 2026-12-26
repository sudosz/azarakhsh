package io.github.sudosz.azarakhsh

import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant

internal const val BRIEFING_REMINDER_PREFIX = "briefing:"
private const val BRIEFING_HOUR = 20
private val BRIEFING_ZONE = TimeZone.of("Asia/Tehran")

internal fun eveningBriefingAt(date: LocalDate): Long =
    LocalDateTime(date, LocalTime(BRIEFING_HOUR, 0)).toInstant(BRIEFING_ZONE).toEpochMilliseconds()

internal fun Household.withEveningBriefing(index: Int, enabled: Boolean): Household {
    if (index !in places.indices || places[index].eveningBriefing == enabled) return this
    return copy(
        places =
            places.mapIndexed { i, place ->
                if (i == index) place.copy(eveningBriefing = enabled) else place
            },
    )
}

/**
 * One briefing per Tehran evening at 20:00 when the following Tehran day has valid scheduled outage
 * starts. Each briefing covers only outages starting that next day, sorted by start/end/id and
 * deduplicated by window. Start offsets and the scheduled-end option do not affect it, and quiet
 * hours and pauses apply at the briefing time.
 */
internal fun Place.scheduledBriefings(now: Long): List<Reminder> {
    if (!eveningBriefing) return emptyList()
    if (useManual && !manualReminders) return emptyList()
    val selected = effectiveFeed(now)
    if (
        !useManual &&
            (selected.status == SyncStatus.UNKNOWN || selected.status == SyncStatus.REVOKED)
    ) {
        return emptyList()
    }
    val schedule = selected.schedule ?: return emptyList()
    if (schedule.from >= schedule.until) return emptyList()
    return schedule.outages
        .filter { it.hasValidWindow() && it.start >= schedule.from && it.end <= schedule.until }
        .groupBy { tehranDate(it.start) }
        .mapNotNull { (startDate, sameStartDate) ->
            val at = eveningBriefingAt(startDate.plus(-1, DateTimeUnit.DAY))
            if (at < now || !reminderAllowed(at)) return@mapNotNull null
            val windows =
                sameStartDate
                    .sortedWith(
                        compareBy<Outage> { it.start }.thenBy { it.end }.thenBy { it.id },
                    )
                    .distinctBy { it.start to it.end }
            Reminder(
                id = "$BRIEFING_REMINDER_PREFIX$at",
                at = at,
                outages = windows,
                minutes = 0,
                kind = ReminderKind.BRIEFING,
            )
        }
        .sortedBy { it.at }
}

internal fun Words.briefingWindow(outage: Outage): String =
    if (tehranDate(outage.start) == tehranDate(outage.end)) {
        window(outage)
    } else {
        "${window(outage)} (${briefingEnds} ${date(tehranDate(outage.end))})"
    }

internal fun Words.briefingBody(outages: List<Outage>, stale: Boolean): String =
    listOfNotNull(
            if (stale) this.stale else null,
            briefingCount(outages.size),
            outages.joinToString(" · ") { briefingWindow(it) },
        )
        .joinToString(" · ")

internal fun Words.briefingCount(count: Int): String =
    choose(
        "فردا: ${num(count)} خاموشی زمان‌بندی‌شده",
        if (count == 1) "Tomorrow: 1 scheduled outage" else "Tomorrow: $count scheduled outages",
        "Yarın: $count planlı kesinti",
    )

internal val Words.eveningBriefingTitle
    get() = choose("خلاصهٔ شبانه", "Evening briefing", "Akşam özeti")

internal val Words.eveningBriefingNote
    get() =
        choose(
            "هر شب ساعت ۲۰:۰۰ به وقت تهران، اگر فردا خاموشی زمان‌بندی‌شده باشد یک اعلان می‌دهد.",
            "One alert at 20:00 Tehran time when tomorrow has scheduled outages.",
            "Yarın planlı kesinti varsa Tahran saatiyle 20:00'da tek bildirim gönderir.",
        )

internal val Words.tomorrowOutagesTitle
    get() =
        choose(
            "خاموشی‌های زمان‌بندی‌شدهٔ فردا",
            "Tomorrow’s scheduled outages",
            "Yarının planlı kesintileri",
        )

internal val Words.briefingEnds
    get() = choose("پایان", "ends", "bitiş")
