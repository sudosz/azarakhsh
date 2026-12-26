package io.github.sudosz.azarakhsh

internal const val WATCH_REMINDER_LIMIT = 24
internal const val WATCH_REMINDER_VERSION = 1

internal enum class WatchReminderKind(val code: Int) {
    SOON(0),
    START(1),
    END(2),
    BRIEFING(3),
}

/** One watch reminder carries only its absolute time and generic kind, never a name or ID. */
internal data class WatchReminder(val at: Long, val kind: WatchReminderKind)

internal data class WatchReminderPlan(
    val enabled: Boolean,
    val language: Language,
    val sample: Boolean,
    val reminders: List<WatchReminder>,
)

/**
 * Builds the optional Wear OS plan from the same production reminders used for phone alerts. Quiet
 * hours and pauses are already applied per reminder time. Only future times are included, generic
 * duplicates collapse, and the list is sorted and bounded so the Data Layer payload stays small and
 * contains no home labels, provider IDs, accounts or tokens.
 */
internal fun Household.watchReminderPlan(now: Long): WatchReminderPlan {
    val base =
        WatchReminderPlan(
            enabled = false,
            language = language,
            sample = demo,
            reminders = emptyList(),
        )
    if (!watchReminders || !notify || places.isEmpty()) return base

    val starts = places.flatMap { place ->
        place.scheduledReminders(now).map { reminder ->
            WatchReminder(
                reminder.at,
                if (reminder.minutes > 0) WatchReminderKind.SOON else WatchReminderKind.START,
            )
        }
    }
    val ends = places.flatMap { place ->
        place.scheduledEndReminders(now).map { reminder ->
            WatchReminder(reminder.at, WatchReminderKind.END)
        }
    }
    val briefings = places.flatMap { place ->
        place.scheduledBriefings(now).map { reminder ->
            WatchReminder(reminder.at, WatchReminderKind.BRIEFING)
        }
    }
    val reminders =
        (starts + ends + briefings)
            .asSequence()
            .filter { it.at >= now }
            .sortedWith(compareBy<WatchReminder> { it.at }.thenBy { it.kind.code })
            .distinct()
            .take(WATCH_REMINDER_LIMIT)
            .toList()
    return base.copy(enabled = true, reminders = reminders)
}
