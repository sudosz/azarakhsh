package io.github.sudosz.azarakhsh

import kotlinx.serialization.Serializable

internal const val SNOOZE_DELAY_MS = 5 * 60_000L

@Serializable
internal data class SnoozeRecord(
    val alertId: String,
    val alertAt: Long,
    val targetStart: Long,
    val dueAt: Long,
    val pending: Boolean = true,
    val placeCount: Int = 1,
)

internal fun Household.withSnooze(index: Int, enabled: Boolean): Household {
    if (index !in places.indices || places[index].allowSnooze == enabled) return this
    return copy(
        places =
            places.mapIndexed { i, place ->
                if (i == index) place.copy(allowSnooze = enabled) else place
            },
    )
}

internal fun List<SnoozeRecord>.pruned(now: Long): List<SnoozeRecord> = filter {
    it.targetStart > now
}

internal fun List<SnoozeRecord>.consume(
    alertId: String,
    alertAt: Long,
    now: Long,
): List<SnoozeRecord> = map {
    if (it.alertId == alertId && it.alertAt == alertAt && it.pending) {
        it.copy(pending = false)
    } else {
        it
    }
}
    .pruned(now)

private fun Household.snoozeMatch(
    alertId: String,
    placeIndex: Int,
    place: Place,
    alertAt: Long,
): Reminder? =
    place.scheduledReminders(alertAt).firstOrNull {
        it.at == alertAt && "$placeIndex-${it.id}" == alertId
    }

private fun Place.hasPlannedReminderAt(at: Long): Boolean =
    scheduledReminders(at).any { it.at == at }

private fun Household.snoozePlace(
    alertId: String,
    alertAt: Long,
    targetStart: Long,
    dueAt: Long,
    placeCount: Int,
    now: Long,
): Place? {
    if (!notify || offline || places.size != placeCount) return null
    val index = alertId.substringBefore('-').toIntOrNull() ?: return null
    val place = places.getOrNull(index) ?: return null
    if (!place.allowSnooze || place.selectedFeedStale(now)) return null
    val reminder = snoozeMatch(alertId, index, place, alertAt) ?: return null
    val target = reminder.outage.start
    if (target <= now || target != targetStart) return null
    if (dueAt <= alertAt || dueAt >= target) return null
    if (!place.reminderAllowed(dueAt) || place.hasPlannedReminderAt(dueAt)) return null
    return place
}

/**
 * Plans a single five-minute snooze for [alert] from the current household state and existing
 * snooze [records], or returns null if the reminder is no longer eligible. Only the internal alert
 * id and scheduled time identify the reminder; title, body and provider text are never consulted. A
 * planned reminder already due at the snooze delivery time also suppresses the action so the
 * follow-up cannot duplicate it.
 */
internal fun Household.planSnooze(
    alert: Alert,
    now: Long,
    records: List<SnoozeRecord> = emptyList(),
): SnoozeRecord? {
    if (!notify || offline) return null
    if (records.any { it.alertId == alert.id }) return null
    val index = alert.id.substringBefore('-').toIntOrNull() ?: return null
    val place = places.getOrNull(index) ?: return null
    if (!place.allowSnooze || place.selectedFeedStale(now)) return null
    val reminder = snoozeMatch(alert.id, index, place, alert.at) ?: return null
    val target = reminder.outage.start
    if (target <= now || !place.reminderAllowed(now)) return null
    val dueAt =
        if (now > Long.MAX_VALUE - SNOOZE_DELAY_MS) Long.MAX_VALUE else now + SNOOZE_DELAY_MS
    if (dueAt <= now) return null
    val record = SnoozeRecord(alert.id, alert.at, target, dueAt, true, places.size)
    return record.takeIf {
        snoozePlace(
            it.alertId,
            it.alertAt,
            it.targetStart,
            it.dueAt,
            it.placeCount,
            now,
        ) != null
    }
}

internal fun Household.canOfferSnooze(alert: Alert, now: Long): Boolean =
    planSnooze(alert, now, emptyList()) != null

/**
 * Revalidates a pending snooze against the current household state at delivery time. Returns the
 * current alert text built from the persisted household, or null when the follow-up must be
 * dropped. Quiet hours, pauses, stale/offline data, opt-out, schedule revision, home removal and
 * start time are checked again here.
 */
internal fun Household.deliverSnooze(record: SnoozeRecord, now: Long): Alert? {
    if (!record.pending || now < record.dueAt) return null
    val place =
        snoozePlace(
            record.alertId,
            record.alertAt,
            record.targetStart,
            record.dueAt,
            record.placeCount,
            now,
        ) ?: return null
    if (!place.reminderAllowed(now)) return null
    return alerts(record.alertAt).firstOrNull {
        it.id == record.alertId && it.at == record.alertAt
    }
}

/**
 * Drops snooze records invalidated by the current persisted household: disconnect, muting, opting
 * out, home removal or reordering, schedule revision, stale/offline data, quiet hours, pauses,
 * expiry and due-time collisions. Consumed markers for still-valid reminders remain until their
 * start time so replay stays bounded; invalid records are removed so re-enabling or re-adding a
 * home cannot resurrect an old alarm.
 */
internal fun Household.reconcileSnoozes(
    records: List<SnoozeRecord>,
    now: Long,
): List<SnoozeRecord> = records.filter { record ->
    record.targetStart > now &&
        snoozePlace(
            record.alertId,
            record.alertAt,
            record.targetStart,
            record.dueAt,
            record.placeCount,
            now,
        ) != null
}

/** Records that may be rescheduled on boot: still eligible, pending and not yet overdue. */
internal fun Household.restorableSnoozes(
    records: List<SnoozeRecord>,
    now: Long,
): List<SnoozeRecord> = reconcileSnoozes(records, now).filter { it.pending && it.dueAt > now }

internal val Words.snoozeAction
    get() = choose("۵ دقیقه تعویق", "Snooze 5 min", "5 dk ertele")

internal val Words.snoozeTitle
    get() = choose("تعویق ۵ دقیقه‌ای", "5-minute snooze", "5 dakikalık erteleme")

internal val Words.snoozeNote
    get() =
        choose(
            "دکمهٔ «۵ دقیقه تعویق» را به یادآوری‌های زمان‌بندی‌شدهٔ این خانه اضافه می‌کند.",
            "Adds a Snooze 5 min action to this home’s scheduled reminders.",
            "Bu evin planlı hatırlatıcılarına 5 dk ertele düğmesi ekler.",
        )
