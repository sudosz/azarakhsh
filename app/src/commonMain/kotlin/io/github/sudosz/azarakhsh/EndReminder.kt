package io.github.sudosz.azarakhsh

internal const val END_REMINDER_SUFFIX = "end"

internal fun Household.withEndReminder(index: Int, enabled: Boolean): Household {
    if (index !in places.indices || places[index].remindAtEnd == enabled) return this
    return copy(
        places =
            places.mapIndexed { i, place ->
                if (i == index) place.copy(remindAtEnd = enabled) else place
            },
    )
}

/**
 * One reminder at each valid scheduled outage window's end, independent of start offsets. Duplicate
 * schedule entries for the same window collapse into one stable end reminder, and quiet hours and
 * pauses apply at the end time just like ordinary reminders.
 */
internal fun Place.scheduledEndReminders(now: Long): List<Reminder> {
    if (!remindAtEnd) return emptyList()
    if (useManual && !manualReminders) return emptyList()
    val feed = effectiveFeed(now)
    if (!useManual && (feed.status == SyncStatus.UNKNOWN || feed.status == SyncStatus.REVOKED)) {
        return emptyList()
    }
    val schedule = feed.schedule ?: return emptyList()
    if (schedule.from >= schedule.until) return emptyList()
    return schedule.outages
        .asSequence()
        .filter { it.hasValidWindow() && it.start >= schedule.from && it.end <= schedule.until }
        .map { outage ->
            Reminder(
                id = "${outage.id}:${outage.start}:${outage.end}:$END_REMINDER_SUFFIX",
                at = outage.end,
                outages = listOf(outage),
                minutes = 0,
                kind = ReminderKind.END,
            )
        }
        .filter { it.at >= now && reminderAllowed(it.at) }
        .sortedWith(
            compareBy<Reminder> { it.at }
                .thenBy { it.outage.start }
                .thenBy { it.outage.end }
                .thenBy { it.outage.id },
        )
        .distinctBy { it.outage.start to it.outage.end }
        .toList()
}

/** Shared planned-alert source for alert delivery and reminder health preview. */
internal fun Place.scheduledAlerts(now: Long): List<Reminder> {
    val starts = scheduledReminders(now)
    val extras = scheduledEndReminders(now) + scheduledBriefings(now)
    if (extras.isEmpty()) return starts
    return (starts + extras).sortedBy { it.at }
}

internal fun Words.endReminderBody(
    outage: Outage,
    checkedAt: Long,
    stale: Boolean,
): String {
    val checkedLabel = "$checked ${date(tehranDate(checkedAt))} ${time(checkedAt)}"
    return listOfNotNull(
            if (stale) this.stale else null,
            notRestoredProof,
            window(outage),
            checkedLabel,
        )
        .joinToString(" · ")
}

internal val Words.endReminderTitle
    get() =
        choose(
            "یادآوری پایان زمان‌بندی‌شده",
            "Scheduled-end reminder",
            "Planlanan bitiş hatırlatıcısı",
        )

internal val Words.endReminderNote
    get() =
        choose(
            "هنگام پایان پنجرهٔ خاموشی زمان‌بندی‌شده هم اعلان می‌دهد؛ نشانهٔ بازگشت واقعی برق نیست.",
            "Also notifies when a scheduled outage window ends. Not proof power is restored.",
            "Planlanan kesinti aralığı sona erdiğinde de bildirim gönderir; elektriğin geldiğinin kanıtı değildir.",
        )

internal val Words.scheduledWindowEnded
    get() =
        choose(
            "پنجرهٔ زمان‌بندی‌شده پایان یافت",
            "Scheduled window ended",
            "Planlanan aralık sona erdi",
        )

internal val Words.notRestoredProof
    get() =
        choose(
            "نشانهٔ بازگشت واقعی برق نیست",
            "Not proof power is restored",
            "Elektriğin geldiğinin kanıtı değil",
        )
