package io.github.sudosz.azarakhsh

import kotlinx.serialization.Serializable

/** A scheduled outage window, half-open: [start, end), in Unix milliseconds. */
@Serializable data class Outage(val id: String, val start: Long, val end: Long)

/**
 * One authoritative schedule for a coverage window, half-open: [from, until). [checkedAt] is the
 * time of the last successful check, in Unix milliseconds.
 */
@Serializable
data class Schedule(
    val revision: Long,
    val checkedAt: Long,
    val from: Long,
    val until: Long,
    val outages: List<Outage>,
)

@Serializable
enum class SyncStatus {
    FRESH,
    STALE,
    UNKNOWN,
    EXPIRED,
    REVOKED,
}

@Serializable
data class Feed(val schedule: Schedule? = null, val status: SyncStatus = SyncStatus.UNKNOWN)

@Serializable
enum class ReminderKind {
    START,
    END,
    BRIEFING,
}

@Serializable
data class Reminder(
    val id: String,
    val at: Long,
    val outages: List<Outage>,
    val minutes: Int,
    val kind: ReminderKind = ReminderKind.START,
) {
    constructor(
        id: String,
        at: Long,
        outage: Outage,
        minutes: Int,
        kind: ReminderKind = ReminderKind.START,
    ) : this(id, at, listOf(outage), minutes, kind)

    val outage: Outage
        get() = outages.first()
}

/**
 * A sync result from the provider.
 *
 * A [Snapshot] with [complete] = true is authoritative for its whole coverage window: absence of an
 * outage there means cancellation. A partial snapshot ([complete] = false) only adds or replaces
 * outages and never cancels an outage by absence.
 */
@Serializable
sealed interface Update {
    @Serializable data class Snapshot(val schedule: Schedule, val complete: Boolean = true) : Update

    @Serializable data object Failed : Update

    @Serializable data object Expired : Update

    @Serializable data object Revoked : Update
}

private const val MILLIS_PER_MINUTE = 60_000L

/**
 * Plans future reminders at or after [now] from the cached schedule.
 *
 * Offsets are minutes before an outage starts; zero means "at start" and negative offsets are
 * ignored. Reminders from [SyncStatus.FRESH], [SyncStatus.STALE] and [SyncStatus.EXPIRED] feeds are
 * included so cached offline alerts survive refresh or session failures. [SyncStatus.UNKNOWN] and
 * [SyncStatus.REVOKED] feeds produce no reminders. Invalid schedules or outage windows outside the
 * schedule coverage are skipped. The result is ordered by reminder time and then by outage/minutes;
 * its ids are stable for the same outage window and offset.
 */
fun plan(feed: Feed, now: Long, offsets: Set<Int>): List<Reminder> {
    if (feed.status == SyncStatus.UNKNOWN || feed.status == SyncStatus.REVOKED) return emptyList()
    val schedule = feed.schedule ?: return emptyList()
    if (schedule.from >= schedule.until) return emptyList()
    if (offsets.isEmpty()) return emptyList()

    val usableOffsets = offsets.filter { it >= 0 }
    if (usableOffsets.isEmpty()) return emptyList()

    val reminders = ArrayList<Reminder>()
    for (outage in schedule.outages) {
        if (!outage.hasValidWindow() || outage.start < schedule.from || outage.end > schedule.until)
            continue
        for (minutes in usableOffsets) {
            val leadMillis = minutes.toLong() * MILLIS_PER_MINUTE
            // Avoid Long underflow for pathological timestamps near Long.MIN_VALUE.
            if (outage.start < Long.MIN_VALUE + leadMillis) continue
            val at = outage.start - leadMillis
            if (at < now) continue
            reminders +=
                Reminder(
                    id = "${outage.id}:${outage.start}:${outage.end}:$minutes",
                    at = at,
                    outages = listOf(outage),
                    minutes = minutes,
                    kind = ReminderKind.START,
                )
        }
    }

    return reminders
        .sortedWith(
            compareBy<Reminder> { it.at }
                .thenBy { it.outage.start }
                .thenBy { it.outage.end }
                .thenBy { it.outage.id }
                .thenBy { it.minutes },
        )
        .distinctBy { it.id }
}

/**
 * Reconciles a provider update with the previously cached feed.
 *
 * Rules:
 * - [Update.Revoked] clears the cached schedule and is terminal until the caller starts a new feed.
 * - [Update.Failed] keeps the cached schedule and marks it [SyncStatus.STALE] (or
 *   [SyncStatus.UNKNOWN] without a schedule). A prior [SyncStatus.EXPIRED] or [SyncStatus.REVOKED]
 *   state is preserved.
 * - [Update.Expired] keeps the cached schedule but marks the feed [SyncStatus.EXPIRED].
 * - A [Update.Snapshot] with invalid coverage/outage windows is ignored.
 * - A snapshot older than the cached revision is ignored; an equal or newer revision is accepted.
 *   Equal revisions refresh status and [Schedule.checkedAt] without changing revision ordering.
 * - A complete snapshot whose coverage starts and ends at or after the cached coverage (same or
 *   advancing) replaces the schedule, including cancellations.
 * - A partial snapshot, or a complete snapshot with regressing coverage, is merged. New outages
 *   replace cached outages with the same id; cached outages are never cancelled by absence in a
 *   partial snapshot, and a complete snapshot only supersedes cached outages overlapping its
 *   coverage while keeping outages wholly outside it. Coverage becomes the union of both windows.
 */
fun reconcile(previous: Feed, update: Update): Feed {
    if (previous.status == SyncStatus.REVOKED) return previous

    return when (update) {
        Update.Failed ->
            when {
                previous.status == SyncStatus.EXPIRED -> previous
                previous.schedule != null -> previous.copy(status = SyncStatus.STALE)
                else -> Feed(schedule = null, status = SyncStatus.UNKNOWN)
            }

        Update.Expired -> previous.copy(status = SyncStatus.EXPIRED)

        Update.Revoked -> Feed(schedule = null, status = SyncStatus.REVOKED)

        is Update.Snapshot -> reconcileSnapshot(previous, update)
    }
}

private fun reconcileSnapshot(previous: Feed, update: Update.Snapshot): Feed {
    val incoming = update.schedule
    if (!incoming.isValid()) return previous

    val cached = previous.schedule ?: return Feed(schedule = incoming, status = SyncStatus.FRESH)
    if (incoming.revision < cached.revision) return previous

    val merged =
        if (update.complete && isSameOrAdvancingCoverage(cached, incoming)) {
            incoming
        } else {
            mergeSchedules(cached, incoming, complete = update.complete)
        }
    return Feed(schedule = merged, status = SyncStatus.FRESH)
}

/** Same coverage or both coverage boundaries moving forward. */
private fun isSameOrAdvancingCoverage(cached: Schedule, incoming: Schedule): Boolean =
    incoming.from >= cached.from && incoming.until >= cached.until

private fun mergeSchedules(cached: Schedule, incoming: Schedule, complete: Boolean): Schedule {
    val incomingIds = incoming.outages.mapTo(HashSet()) { it.id }
    val kept =
        cached.outages.filter { old ->
            if (old.id in incomingIds) return@filter false
            if (!complete) return@filter true
            // A complete snapshot is authoritative only inside its own coverage.
            old.end <= incoming.from || old.start >= incoming.until
        }

    return Schedule(
        revision = incoming.revision,
        checkedAt = incoming.checkedAt,
        from = minOf(cached.from, incoming.from),
        until = maxOf(cached.until, incoming.until),
        outages = kept + incoming.outages,
    )
}

internal fun Outage.hasValidWindow(): Boolean = start < end

internal fun Schedule.isValid(): Boolean =
    from < until && outages.all { it.hasValidWindow() && it.start >= from && it.end <= until }
