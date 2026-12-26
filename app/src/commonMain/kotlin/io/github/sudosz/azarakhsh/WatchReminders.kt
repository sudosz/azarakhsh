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

/**
 * Mirror suppression is a separate opt-in that is only valid while watch reminders are enabled.
 * Enabling watch reminders from off never enables suppression; opting out always clears it.
 */
internal fun Household.withWatchReminders(enabled: Boolean): Household {
    val suppression = watchReminders && enabled && suppressWatchMirroring
    if (watchReminders == enabled && suppressWatchMirroring == suppression) return this
    return copy(watchReminders = enabled, suppressWatchMirroring = suppression)
}

private const val WATCH_PUBLISHED_PLAN_VERSION = 1

/** Compact persistence for the last plan actually published to the watch; contains no PII. */
internal fun encodeWatchMirrorPlan(plan: WatchReminderPlan): String = buildString {
    append(WATCH_PUBLISHED_PLAN_VERSION)
    append('|')
    append(plan.language.name)
    append('|')
    append(if (plan.sample) '1' else '0')
    append('|')
    plan.reminders.forEachIndexed { index, reminder ->
        if (index > 0) append(',')
        append(reminder.at)
        append(':')
        append(reminder.kind.code)
    }
}

internal fun decodeWatchMirrorPlan(raw: String?): WatchReminderPlan? {
    if (raw.isNullOrEmpty()) return null
    val parts = raw.split('|')
    if (parts.size != 4) return null
    if (parts[0].toIntOrNull() != WATCH_PUBLISHED_PLAN_VERSION) return null
    val language = Language.entries.firstOrNull { it.name == parts[1] } ?: return null
    val sample =
        when (parts[2]) {
            "1" -> true
            "0" -> false
            else -> return null
        }
    val reminders = ArrayList<WatchReminder>()
    if (parts[3].isNotEmpty()) {
        for (entry in parts[3].split(',')) {
            if (reminders.size >= WATCH_REMINDER_LIMIT) return null
            val fields = entry.split(':')
            if (fields.size != 2) return null
            val at = fields[0].toLongOrNull() ?: return null
            if (at <= 0L) return null
            val code = fields[1].toIntOrNull() ?: return null
            val kind = WatchReminderKind.entries.firstOrNull { it.code == code } ?: return null
            val previous = reminders.lastOrNull()
            if (previous != null) {
                if (at < previous.at) return null
                if (at == previous.at && kind.code <= previous.kind.code) return null
            }
            reminders += WatchReminder(at, kind)
        }
    }
    return WatchReminderPlan(
        enabled = true,
        language = language,
        sample = sample,
        reminders = reminders,
    )
}

/**
 * Local suppression may persist a plan only while watch reminders, phone notifications and the
 * separate mirror-suppression opt-in are all enabled. Disabling any of them clears the stored plan.
 */
internal fun Household.watchMirrorPersistencePlan(
    publishedPlan: WatchReminderPlan?,
): WatchReminderPlan? {
    if (!watchReminders || !notify || !suppressWatchMirroring) return null
    return publishedPlan?.takeIf { it.enabled }
}

/**
 * Monotonic generation gate for asynchronous Data Layer publication callbacks. Callers hold their
 * process lock around [begin]/[prepare]/[complete] and the persisted store update. Starting any
 * publish invalidates older callbacks; only the current generation's successful completion may
 * return a plan to persist. Stale or failed callbacks return null without touching newer state.
 */
internal class WatchMirrorPublicationGate {
    private var generation = 0L
    private var pending: WatchReminderPlan? = null

    fun begin(): Long {
        generation += 1
        pending = null
        return generation
    }

    fun prepare(token: Long, plan: WatchReminderPlan?) {
        if (token != generation) return
        pending = plan?.takeIf { it.enabled }
    }

    fun complete(token: Long, success: Boolean): WatchReminderPlan? {
        if (token != generation) return null
        val plan = pending
        pending = null
        return if (success) plan else null
    }
}

/**
 * Suppresses Wear notification mirroring only for an eligible scheduled phone reminder that also
 * matches the last successful native watch plan in time and generic kind. Test, snooze follow-up,
 * unrelated, expired, quiet/paused, demo-test, failed-publication and out-of-plan notifications
 * stay mirrored. The phone notification itself is never hidden.
 */
internal fun Household.suppressWatchMirror(
    alert: Alert,
    source: TaskerPostSource,
    publishedPlan: WatchReminderPlan?,
): Boolean {
    if (source != TaskerPostSource.SCHEDULED_REMINDER) return false
    if (!notify || !watchReminders || !suppressWatchMirroring) return false
    val plan = publishedPlan ?: return false
    if (!plan.enabled || plan.sample != demo) return false
    val index = alert.id.substringBefore('-').toIntOrNull() ?: return false
    val reminderId = alert.id.substringAfter('-')
    if (reminderId.isEmpty()) return false
    val place = places.getOrNull(index) ?: return false
    val reminder =
        place.scheduledAlerts(alert.at).firstOrNull {
            it.at == alert.at && it.id == reminderId
        } ?: return false
    val kind =
        when (reminder.kind) {
            ReminderKind.START ->
                if (reminder.minutes > 0) WatchReminderKind.SOON else WatchReminderKind.START
            ReminderKind.END -> WatchReminderKind.END
            ReminderKind.BRIEFING -> WatchReminderKind.BRIEFING
        }
    return plan.reminders.any { it.at == alert.at && it.kind == kind }
}
