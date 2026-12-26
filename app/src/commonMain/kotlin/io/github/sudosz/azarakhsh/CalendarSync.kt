package io.github.sudosz.azarakhsh

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

/** Privately generated marker written to every event this app creates and manages. */
internal const val CALENDAR_SYNC_IDENTITY_PREFIX = "azarakhsh://calendar-sync/"

/** A writable system calendar offered for explicit per-home selection. */
data class WritableCalendar(
    val id: Long,
    val displayName: String,
    val accountName: String = "",
    val accountType: String = "",
    val ownerAccount: String = "",
) {
    internal fun normalized(): WritableCalendar =
        copy(
            displayName = displayName.trim().take(120),
            accountName = accountName.trim().take(200),
            accountType = accountType.trim().take(120),
            ownerAccount = ownerAccount.trim().take(200),
        )
}

/** The only calendar event fields this app writes. */
data class CalendarEventDraft(
    val title: String,
    val description: String,
    val start: Long,
    val end: Long,
)

/** An event row as read back from the calendar provider. */
data class CalendarEventRecord(
    val calendarId: Long,
    val eventId: Long,
    val identity: String,
    val title: String,
    val description: String,
    val start: Long,
    val end: Long,
    /**
     * False when provider fields outside this app's schema or attached rows (reminders, attendees,
     * recurrence, location, timezone, all-day, access, status) changed or could not be verified.
     * Such rows are never modified or removed.
     */
    val providerDetailsUnchanged: Boolean = true,
)

sealed interface CalendarEventRead {
    data class Found(val event: CalendarEventRecord) : CalendarEventRead

    data object Absent : CalendarEventRead

    data object PermissionRequired : CalendarEventRead

    data object Failed : CalendarEventRead
}

sealed interface CalendarInsertResult {
    data class Inserted(val eventId: Long) : CalendarInsertResult

    data object PermissionRequired : CalendarInsertResult

    data object Failed : CalendarInsertResult
}

enum class CalendarWriteResult {
    OK,
    CHANGED,
    PERMISSION_REQUIRED,
    FAILED,
}

sealed interface CalendarMappingLoad {
    data class Loaded(val mapping: CalendarSyncMapping) : CalendarMappingLoad

    data object Corrupt : CalendarMappingLoad
}

/** App-owned mapping of home bill IDs to the calendar events this app created. */
@Serializable
data class CalendarSyncMapping(val homes: Map<String, HomeCalendarSync> = emptyMap()) {
    fun isValid(): Boolean = homes.all { (key, home) -> key.isNotBlank() && home.isValid() }
}

@Serializable
data class CalendarSuppressedWindow(val start: Long, val end: Long) {
    fun isValid(): Boolean = start < end
}

@Serializable
data class HomeCalendarSync(
    val calendarId: Long,
    val events: List<CalendarEventBinding> = emptyList(),
    val suppressed: List<CalendarSuppressedWindow> = emptyList(),
    val calendarName: String = "",
    val accountName: String = "",
    val accountType: String = "",
    val ownerAccount: String = "",
) {
    fun isValid(): Boolean {
        if (calendarId < 0) return false
        if (events.any { it.calendarId != calendarId || !it.isValid() }) return false
        if (suppressed.any { !it.isValid() }) return false
        val eventWindows = events.mapTo(HashSet()) { it.start to it.end }
        if (suppressed.any { (it.start to it.end) in eventWindows }) return false
        return events.mapTo(HashSet()) { it.eventId }.size == events.size &&
            events.mapTo(HashSet()) { it.identity }.size == events.size &&
            eventWindows.size == events.size &&
            suppressed.mapTo(HashSet()) { it.start to it.end }.size == suppressed.size
    }

    internal fun matchesDestination(calendar: WritableCalendar): Boolean =
        calendarId == calendar.id &&
            calendarName == calendar.displayName &&
            accountName == calendar.accountName &&
            accountType == calendar.accountType &&
            ownerAccount == calendar.ownerAccount
}

@Serializable
data class CalendarEventBinding(
    val calendarId: Long,
    val eventId: Long,
    val identity: String,
    val title: String,
    val description: String,
    val start: Long,
    val end: Long,
) {
    fun isValid(): Boolean =
        calendarId >= 0 &&
            eventId > 0 &&
            identity.startsWith(CALENDAR_SYNC_IDENTITY_PREFIX) &&
            identity.length > CALENDAR_SYNC_IDENTITY_PREFIX.length &&
            title.isNotBlank() &&
            description.isNotBlank() &&
            start < end

    fun record(): CalendarEventRecord =
        CalendarEventRecord(
            calendarId = calendarId,
            eventId = eventId,
            identity = identity,
            title = title,
            description = description,
            start = start,
            end = end,
        )
}

/**
 * Platform calendar boundary. The Android implementation wraps CalendarContract behind runtime
 * permission checks and guarded provider operations; tests supply the same boundary with fakes.
 */
interface CalendarSyncBackend {
    fun hasCalendarPermission(): Boolean

    /** Must only be reached from an explicit user action, never from automatic reconciliation. */
    suspend fun requestCalendarPermission(): Boolean

    /** Returns all currently writable calendars, or null on failure or missing permission. */
    fun writableCalendars(): List<WritableCalendar>?

    fun readEvent(calendarId: Long, eventId: Long): CalendarEventRead

    fun insertEvent(
        calendarId: Long,
        draft: CalendarEventDraft,
        identity: String,
    ): CalendarInsertResult

    /**
     * Updates only if the provider row still matches [event] (identity and every field written by
     * this app); otherwise returns [CalendarWriteResult.CHANGED] without touching it.
     */
    fun updateEvent(event: CalendarEventRecord, draft: CalendarEventDraft): CalendarWriteResult

    /**
     * Deletes only if the provider row still matches [event] (identity and every field written by
     * this app); otherwise returns [CalendarWriteResult.CHANGED] without touching it.
     */
    fun deleteEvent(event: CalendarEventRecord): CalendarWriteResult

    fun loadMapping(): CalendarMappingLoad

    fun saveMapping(mapping: CalendarSyncMapping): Boolean

    fun newIdentity(): String
}

enum class CalendarSyncStatus {
    DISABLED,
    WAITING_FOR_FRESH,
    UP_TO_DATE,
    SYNCED,
    PERMISSION_REQUIRED,
    CALENDAR_UNAVAILABLE,
    MAPPING_UNAVAILABLE,
    FAILED,
}

data class CalendarSyncResult(
    val status: CalendarSyncStatus,
    val created: Int = 0,
    val updated: Int = 0,
    val removed: Int = 0,
)

internal fun Place.calendarSyncKey(): String? = account?.bill?.takeIf { it.isNotBlank() }

internal fun Place.matchesCalendarSelection(calendar: WritableCalendar): Boolean {
    val normalized = calendar.normalized()
    return calendarSyncId == normalized.id &&
        calendarSyncName == normalized.displayName &&
        calendarSyncAccount == normalized.accountName &&
        calendarSyncAccountType == normalized.accountType &&
        calendarSyncOwner == normalized.ownerAccount
}

internal fun Place.hasSameCalendarSelection(other: Place): Boolean =
    calendarSync == other.calendarSync &&
        calendarSyncId == other.calendarSyncId &&
        calendarSyncName == other.calendarSyncName &&
        calendarSyncAccount == other.calendarSyncAccount &&
        calendarSyncAccountType == other.calendarSyncAccountType &&
        calendarSyncOwner == other.calendarSyncOwner

internal fun Household.withCalendarSyncEnabled(
    index: Int,
    calendar: WritableCalendar,
): Household =
    withCalendarSyncEnabled(
        index,
        calendar.id,
        calendar.displayName,
        calendar.accountName,
        calendar.accountType,
        calendar.ownerAccount,
    )

/** Explicit per-home opt-in with a user-selected writable calendar; off by default. */
internal fun Household.withCalendarSyncEnabled(
    index: Int,
    calendarId: Long,
    calendarName: String,
    accountName: String = "",
    accountType: String = "",
    ownerAccount: String = "",
): Household {
    if (index !in places.indices) return this
    val place = places[index]
    if (demo || offline || place.account == null || place.useManual) return this
    val selected =
        WritableCalendar(calendarId, calendarName, accountName, accountType, ownerAccount)
            .normalized()
    if (selected.id < 0 || selected.displayName.isEmpty()) return this
    if (place.calendarSync && place.matchesCalendarSelection(selected)) return this
    return copy(
        places =
            places.mapIndexed { i, p ->
                if (i == index) {
                    p.copy(
                        calendarSync = true,
                        calendarSyncId = selected.id,
                        calendarSyncName = selected.displayName,
                        calendarSyncAccount = selected.accountName,
                        calendarSyncAccountType = selected.accountType,
                        calendarSyncOwner = selected.ownerAccount,
                    )
                } else {
                    p
                }
            },
    )
}

/** Opting out never touches calendar events or their sealed ownership mapping. */
internal fun Household.withCalendarSyncDisabled(index: Int): Household {
    if (index !in places.indices) return this
    val place = places[index]
    if (
        !place.calendarSync &&
            place.calendarSyncId == null &&
            place.calendarSyncName.isEmpty() &&
            place.calendarSyncAccount.isEmpty() &&
            place.calendarSyncAccountType.isEmpty() &&
            place.calendarSyncOwner.isEmpty()
    ) {
        return this
    }
    return copy(
        places =
            places.mapIndexed { i, p ->
                if (i == index) {
                    p.copy(
                        calendarSync = false,
                        calendarSyncId = null,
                        calendarSyncName = "",
                        calendarSyncAccount = "",
                        calendarSyncAccountType = "",
                        calendarSyncOwner = "",
                    )
                } else {
                    p
                }
            },
    )
}

/**
 * Fresh, valid, formattable upcoming or active windows for one home. An empty list means a fresh
 * authoritative schedule with no upcoming window; null means stale, partial, offline, invalid or
 * otherwise not safe to reconcile. Independent from the one-time ICS snapshot.
 */
internal fun Household.freshUpcomingOutageWindows(
    placeIndex: Int,
    now: Long,
): List<UpcomingOutageWindow>? {
    val place = places.getOrNull(placeIndex) ?: return null
    if (place.useManual) return null
    if (offline || place.issue != null) return null
    if (place.feed.stale(now)) return null
    val schedule = place.feed.schedule ?: return null
    if (!schedule.isValid()) return null
    for (outage in schedule.outages) {
        if (outage.end <= now) continue
        if (
            !outage.hasValidWindow() || outage.start < schedule.from || outage.end > schedule.until
        ) {
            continue
        }
        if (formatIcsUtc(outage.start) == null || formatIcsUtc(outage.end) == null) return null
    }
    return upcomingOutageWindows(placeIndex, now) ?: emptyList()
}

/** Requests calendar permission, but only when called from an explicit user action. */
internal suspend fun requestCalendarAccess(backend: CalendarSyncBackend): Boolean {
    if (backend.hasCalendarPermission()) return true
    val granted =
        try {
            backend.requestCalendarPermission()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            false
        }
    return granted && backend.hasCalendarPermission()
}

internal suspend fun listWritableCalendars(
    backend: CalendarSyncBackend,
): List<WritableCalendar>? {
    if (!backend.hasCalendarPermission()) return null
    // Default keeps this commonMain file portable to every target while staying off the UI thread.
    return withContext(Dispatchers.Default) {
        try {
            backend.writableCalendars()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
    }
}

private val calendarSyncMutex = Mutex()

private data class DesiredWindow(
    val start: Long,
    val end: Long,
    val title: String,
    val description: String,
)

private sealed interface BindingCheck {
    val binding: CalendarEventBinding

    data class Verified(
        override val binding: CalendarEventBinding,
        val record: CalendarEventRecord,
    ) : BindingCheck

    data class Edited(override val binding: CalendarEventBinding) : BindingCheck

    data class Relinquished(override val binding: CalendarEventBinding) : BindingCheck
}

private data class PlannedUpdate(val state: BindingCheck.Verified, val draft: CalendarEventDraft)

/**
 * Production reconciliation entry point used by automatic fresh-schedule updates and explicit user
 * actions. It never requests runtime permission. Only app-created events present in the sealed
 * mapping are considered; every update/removal requires matching identity and unchanged content.
 * Stale, incomplete, offline, demo or failed schedules make no calendar changes.
 */
internal suspend fun reconcileCalendarSync(
    household: Household,
    now: Long,
    backend: CalendarSyncBackend,
    onlyIndex: Int? = null,
    currentHousehold: (suspend () -> Household?)? = null,
): CalendarSyncResult =
    withContext(Dispatchers.Default) {
        calendarSyncMutex.withLock {
            try {
                if (onlyIndex != null) {
                    reconcileHome(household, onlyIndex, now, backend, currentHousehold)
                } else {
                    reconcileAllHomes(household, now, backend, currentHousehold)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                CalendarSyncResult(CalendarSyncStatus.FAILED)
            }
        }
    }

private suspend fun reconcileAllHomes(
    household: Household,
    now: Long,
    backend: CalendarSyncBackend,
    currentHousehold: (suspend () -> Household?)?,
): CalendarSyncResult {
    var anyEnabled = false
    var combined: CalendarSyncResult? = null
    for (index in household.places.indices) {
        val place = household.places[index]
        if (!place.calendarSync || place.useManual) continue
        anyEnabled = true
        val result = reconcileHome(household, index, now, backend, currentHousehold)
        combined = if (combined == null) result else combineResults(combined, result)
    }
    return combined ?: CalendarSyncResult(CalendarSyncStatus.DISABLED)
}

private enum class ConsentState {
    ALLOWED,
    DISABLED,
    DESTINATION_CHANGED,
    WAITING,
    FAILED,
}

private fun ConsentState.status(): CalendarSyncStatus =
    when (this) {
        ConsentState.ALLOWED -> CalendarSyncStatus.UP_TO_DATE
        ConsentState.DISABLED -> CalendarSyncStatus.DISABLED
        ConsentState.DESTINATION_CHANGED -> CalendarSyncStatus.FAILED
        ConsentState.WAITING -> CalendarSyncStatus.WAITING_FOR_FRESH
        ConsentState.FAILED -> CalendarSyncStatus.FAILED
    }

/**
 * Re-reads currently saved consent and destination after the reconciliation mutex is held so a
 * stale snapshot cannot write after opt-out, disconnect or a calendar selection change.
 */
private suspend fun revalidateSavedHome(
    snapshot: Household,
    index: Int,
    currentHousehold: (suspend () -> Household?)?,
): ConsentState {
    if (currentHousehold == null) return ConsentState.ALLOWED
    val snapshotPlace = snapshot.places.getOrNull(index) ?: return ConsentState.DISABLED
    val key = snapshotPlace.calendarSyncKey() ?: return ConsentState.DISABLED
    val current =
        try {
            currentHousehold()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return ConsentState.FAILED
        } ?: return ConsentState.FAILED
    if (current.demo) return ConsentState.DISABLED
    val currentPlace =
        current.places.firstOrNull { it.calendarSyncKey() == key } ?: return ConsentState.DISABLED
    if (!currentPlace.calendarSync) return ConsentState.DISABLED
    val currentSelection = currentPlace.calendarSyncSelection() ?: return ConsentState.DISABLED
    val snapshotSelection = snapshotPlace.calendarSyncSelection() ?: return ConsentState.DISABLED
    if (currentSelection != snapshotSelection) return ConsentState.DESTINATION_CHANGED
    if (current.offline) return ConsentState.WAITING
    return ConsentState.ALLOWED
}

private fun Place.calendarSyncSelection(): WritableCalendar? {
    val id = calendarSyncId ?: return null
    return WritableCalendar(
            id,
            calendarSyncName,
            calendarSyncAccount,
            calendarSyncAccountType,
            calendarSyncOwner,
        )
        .normalized()
}

private fun combineResults(
    first: CalendarSyncResult,
    second: CalendarSyncResult,
): CalendarSyncResult {
    val status =
        if (statusRank(second.status) > statusRank(first.status)) second.status else first.status
    return CalendarSyncResult(
        status = status,
        created = first.created + second.created,
        updated = first.updated + second.updated,
        removed = first.removed + second.removed,
    )
}

private fun statusRank(status: CalendarSyncStatus): Int =
    when (status) {
        CalendarSyncStatus.DISABLED -> 0
        CalendarSyncStatus.UP_TO_DATE -> 1
        CalendarSyncStatus.WAITING_FOR_FRESH -> 2
        CalendarSyncStatus.SYNCED -> 3
        CalendarSyncStatus.CALENDAR_UNAVAILABLE -> 4
        CalendarSyncStatus.PERMISSION_REQUIRED -> 5
        CalendarSyncStatus.MAPPING_UNAVAILABLE -> 6
        CalendarSyncStatus.FAILED -> 7
    }

private suspend fun reconcileHome(
    household: Household,
    index: Int,
    now: Long,
    backend: CalendarSyncBackend,
    currentHousehold: (suspend () -> Household?)?,
): CalendarSyncResult {
    val place = household.places.getOrNull(index) ?: return disabled()
    if (!place.calendarSync || place.useManual) return disabled()
    val calendarId = place.calendarSyncId ?: return disabled()
    val key = place.calendarSyncKey() ?: return disabled()
    val placeSelection = place.calendarSyncSelection() ?: return disabled()
    if (household.demo) return disabled()
    val initialConsent = revalidateSavedHome(household, index, currentHousehold)
    if (initialConsent != ConsentState.ALLOWED) {
        return CalendarSyncResult(initialConsent.status())
    }
    val windows =
        household.freshUpcomingOutageWindows(index, now)
            ?: return CalendarSyncResult(CalendarSyncStatus.WAITING_FOR_FRESH)
    val schedule =
        place.feed.schedule ?: return CalendarSyncResult(CalendarSyncStatus.WAITING_FOR_FRESH)
    if (!backend.hasCalendarPermission()) {
        return CalendarSyncResult(CalendarSyncStatus.PERMISSION_REQUIRED)
    }
    val writable =
        try {
            backend.writableCalendars()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
    if (writable == null) {
        return CalendarSyncResult(
            if (!backend.hasCalendarPermission()) CalendarSyncStatus.PERMISSION_REQUIRED
            else CalendarSyncStatus.FAILED,
        )
    }
    val selected =
        writable.firstOrNull { it.id == calendarId }?.normalized()
            ?: return CalendarSyncResult(CalendarSyncStatus.CALENDAR_UNAVAILABLE)
    if (!place.matchesCalendarSelection(selected) || placeSelection != selected) {
        return CalendarSyncResult(CalendarSyncStatus.CALENDAR_UNAVAILABLE)
    }
    val loaded =
        try {
            backend.loadMapping()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            CalendarMappingLoad.Corrupt
        }
    val mapping =
        when (loaded) {
            is CalendarMappingLoad.Loaded ->
                loaded.mapping.takeIf { it.isValid() }
                    ?: return CalendarSyncResult(CalendarSyncStatus.MAPPING_UNAVAILABLE)
            CalendarMappingLoad.Corrupt ->
                return CalendarSyncResult(CalendarSyncStatus.MAPPING_UNAVAILABLE)
        }

    val words = Words(household.language)
    val title = words.calendarEventSummary(false)
    val description = words.calendarSyncEventDescription
    val desired = windows.map { DesiredWindow(it.start, it.end, title, description) }

    val storedHome = mapping.homes[key]
    val selectionReplaced = storedHome != null && !storedHome.matchesDestination(selected)
    val storedBindings =
        if (storedHome != null && !selectionReplaced) storedHome.events else emptyList()
    val suppressions =
        if (storedHome != null && !selectionReplaced) storedHome.suppressed.toMutableList()
        else mutableListOf()
    var suppressionsChanged = false
    val activeSuppressions = suppressions.filter { suppression ->
        if (suppression.end <= now) {
            suppressionsChanged = true
            false
        } else {
            true
        }
    }
    if (activeSuppressions.size != suppressions.size) {
        suppressions.clear()
        suppressions.addAll(activeSuppressions)
    }

    // Past rows and future rows outside authoritative schedule coverage are never read or
    // mutated. Past bindings are retired from the mapping only; out-of-range future bindings stay.
    // Covered rows are verified before deciding any mutation; a read failure stops all writes.
    val checked = ArrayList<BindingCheck>(storedBindings.size)
    val drops = ArrayList<CalendarEventBinding>()
    for (binding in storedBindings) {
        if (binding.end <= now) {
            drops += binding
            continue
        }
        if (binding.start < schedule.from || binding.end > schedule.until) continue
        when (val read = backend.readEvent(binding.calendarId, binding.eventId)) {
            CalendarEventRead.PermissionRequired ->
                return CalendarSyncResult(CalendarSyncStatus.PERMISSION_REQUIRED)
            CalendarEventRead.Failed -> return CalendarSyncResult(CalendarSyncStatus.FAILED)
            CalendarEventRead.Absent -> checked += BindingCheck.Relinquished(binding)
            is CalendarEventRead.Found -> {
                val record = read.event
                val identityMatches =
                    record.calendarId == binding.calendarId &&
                        record.eventId == binding.eventId &&
                        record.identity == binding.identity
                if (!identityMatches) {
                    checked += BindingCheck.Relinquished(binding)
                } else if (
                    record.title == binding.title &&
                        record.description == binding.description &&
                        record.start == binding.start &&
                        record.end == binding.end &&
                        record.providerDetailsUnchanged
                ) {
                    checked += BindingCheck.Verified(binding, record)
                } else {
                    // Same app-created identity but content or unmanaged provider fields changed.
                    checked += BindingCheck.Edited(binding)
                }
            }
        }
    }

    val used = BooleanArray(checked.size)
    val updates = ArrayList<PlannedUpdate>()
    val deletes = ArrayList<BindingCheck.Verified>()
    val inserts = ArrayList<DesiredWindow>()

    fun addSuppression(start: Long, end: Long) {
        if (suppressions.none { it.start == start && it.end == end }) {
            suppressions += CalendarSuppressedWindow(start, end)
            suppressionsChanged = true
        }
    }

    for (window in desired) {
        val match =
            checked.indices.firstOrNull { index ->
                !used[index] &&
                    checked[index].binding.start == window.start &&
                    checked[index].binding.end == window.end
            } ?: -1
        if (match < 0) {
            if (suppressions.any { it.start == window.start && it.end == window.end }) {
                // Respect a prior user deletion or stripped identity; never recreate a duplicate.
                continue
            }
            inserts += window
            continue
        }
        used[match] = true
        when (val state = checked[match]) {
            is BindingCheck.Verified -> {
                val draft =
                    CalendarEventDraft(window.title, window.description, window.start, window.end)
                if (
                    state.binding.title != draft.title ||
                        state.binding.description != draft.description ||
                        state.binding.start != draft.start ||
                        state.binding.end != draft.end
                ) {
                    updates += PlannedUpdate(state, draft)
                }
            }
            is BindingCheck.Edited -> {
                // Leave the user-edited event alone and keep suppressing a duplicate for this
                // exact window while the fresh schedule still contains it.
            }
            is BindingCheck.Relinquished -> {
                drops += state.binding
                addSuppression(window.start, window.end)
            }
        }
    }
    for (i in checked.indices) {
        if (used[i]) continue
        val state = checked[i]
        when (state) {
            is BindingCheck.Verified -> deletes += state
            is BindingCheck.Edited -> drops += state.binding
            is BindingCheck.Relinquished -> {
                drops += state.binding
                addSuppression(state.binding.start, state.binding.end)
            }
        }
    }

    val events = storedBindings.toMutableList()
    var currentMapping = mapping
    var created = 0
    var updated = 0
    var removed = 0

    fun replaceHome(newEvents: List<CalendarEventBinding>): Boolean {
        val homes = currentMapping.homes.toMutableMap()
        if (newEvents.isEmpty() && suppressions.isEmpty()) {
            homes.remove(key)
        } else {
            homes[key] =
                HomeCalendarSync(
                    calendarId = calendarId,
                    events = newEvents,
                    suppressed = suppressions.toList(),
                    calendarName = selected.displayName,
                    accountName = selected.accountName,
                    accountType = selected.accountType,
                    ownerAccount = selected.ownerAccount,
                )
        }
        val candidate = CalendarSyncMapping(homes.toMap())
        if (!candidate.isValid()) return false
        val saved =
            try {
                backend.saveMapping(candidate)
            } catch (_: Exception) {
                false
            }
        if (!saved) return false
        currentMapping = candidate
        return true
    }

    fun result(status: CalendarSyncStatus) =
        CalendarSyncResult(status, created = created, updated = updated, removed = removed)

    // Re-read saved consent/destination again after provider reads and immediately before the
    // first mapping or provider write, so stale work cannot write after opt-out or reselection.
    val writeConsent = revalidateSavedHome(household, index, currentHousehold)
    if (writeConsent != ConsentState.ALLOWED) return result(writeConsent.status())

    if (drops.isNotEmpty() || suppressionsChanged) {
        val droppedIds = drops.mapTo(HashSet()) { it.eventId }
        val remaining = events.filterNot { it.eventId in droppedIds }
        if (!replaceHome(remaining)) return result(CalendarSyncStatus.FAILED)
        events.clear()
        events.addAll(remaining)
    }

    for (state in deletes) {
        val binding = state.binding
        when (backend.deleteEvent(state.record)) {
            CalendarWriteResult.OK -> {
                val remaining = events.filterNot { it.eventId == binding.eventId }
                removed++
                if (!replaceHome(remaining)) return result(CalendarSyncStatus.FAILED)
                events.clear()
                events.addAll(remaining)
            }
            CalendarWriteResult.CHANGED -> {
                // The row changed between verification and removal. Never touch it; relinquish it.
                val remaining = events.filterNot { it.eventId == binding.eventId }
                if (!replaceHome(remaining)) return result(CalendarSyncStatus.FAILED)
                events.clear()
                events.addAll(remaining)
            }
            CalendarWriteResult.PERMISSION_REQUIRED ->
                return result(CalendarSyncStatus.PERMISSION_REQUIRED)
            CalendarWriteResult.FAILED -> return result(CalendarSyncStatus.FAILED)
        }
    }

    for (plan in updates) {
        val binding = plan.state.binding
        val draft = plan.draft
        when (backend.updateEvent(plan.state.record, draft)) {
            CalendarWriteResult.OK -> {
                val newBinding =
                    binding.copy(
                        title = draft.title,
                        description = draft.description,
                        start = draft.start,
                        end = draft.end,
                    )
                val remaining = events.map { if (it.eventId == binding.eventId) newBinding else it }
                updated++
                if (!replaceHome(remaining)) {
                    // Best-effort rollback of our own just-updated unchanged row.
                    val updatedRecord =
                        plan.state.record.copy(
                            title = draft.title,
                            description = draft.description,
                            start = draft.start,
                            end = draft.end,
                        )
                    runCatching {
                        backend.updateEvent(
                            updatedRecord,
                            CalendarEventDraft(
                                binding.title,
                                binding.description,
                                binding.start,
                                binding.end,
                            ),
                        )
                    }
                    return result(CalendarSyncStatus.FAILED)
                }
                events.clear()
                events.addAll(remaining)
            }
            CalendarWriteResult.CHANGED -> return result(CalendarSyncStatus.FAILED)
            CalendarWriteResult.PERMISSION_REQUIRED ->
                return result(CalendarSyncStatus.PERMISSION_REQUIRED)
            CalendarWriteResult.FAILED -> return result(CalendarSyncStatus.FAILED)
        }
    }

    for (window in inserts) {
        val identity =
            try {
                backend.newIdentity()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                return result(CalendarSyncStatus.FAILED)
            }
        if (
            !identity.startsWith(CALENDAR_SYNC_IDENTITY_PREFIX) ||
                identity.length <= CALENDAR_SYNC_IDENTITY_PREFIX.length ||
                currentMapping.homes.values.any { home ->
                    home.events.any { it.identity == identity }
                }
        ) {
            return result(CalendarSyncStatus.FAILED)
        }
        val draft = CalendarEventDraft(window.title, window.description, window.start, window.end)
        when (val inserted = backend.insertEvent(calendarId, draft, identity)) {
            is CalendarInsertResult.Inserted -> {
                val eventId = inserted.eventId
                if (eventId <= 0 || events.any { it.eventId == eventId }) {
                    return result(CalendarSyncStatus.FAILED)
                }
                val binding =
                    CalendarEventBinding(
                        calendarId = calendarId,
                        eventId = eventId,
                        identity = identity,
                        title = draft.title,
                        description = draft.description,
                        start = draft.start,
                        end = draft.end,
                    )
                val remaining = events + binding
                created++
                if (!replaceHome(remaining)) {
                    // No mapping was persisted: remove only our just-created row if unchanged.
                    runCatching { backend.deleteEvent(binding.record()) }
                    return result(CalendarSyncStatus.FAILED)
                }
                events.add(binding)
            }
            CalendarInsertResult.PermissionRequired ->
                return result(CalendarSyncStatus.PERMISSION_REQUIRED)
            CalendarInsertResult.Failed -> return result(CalendarSyncStatus.FAILED)
        }
    }

    if (selectionReplaced && currentMapping == mapping) {
        if (!replaceHome(events)) return result(CalendarSyncStatus.FAILED)
    }

    return result(
        if (created + updated + removed > 0) CalendarSyncStatus.SYNCED
        else CalendarSyncStatus.UP_TO_DATE,
    )
}

private fun disabled() = CalendarSyncResult(CalendarSyncStatus.DISABLED)

internal fun Words.calendarSyncStatusText(status: CalendarSyncStatus): String =
    when (status) {
        CalendarSyncStatus.DISABLED -> calendarSyncOffLeft
        CalendarSyncStatus.WAITING_FOR_FRESH -> calendarSyncWaiting
        CalendarSyncStatus.UP_TO_DATE -> calendarSyncUpToDate
        CalendarSyncStatus.SYNCED -> calendarSyncSynced
        CalendarSyncStatus.PERMISSION_REQUIRED -> calendarSyncPermission
        CalendarSyncStatus.CALENDAR_UNAVAILABLE -> calendarSyncUnavailable
        CalendarSyncStatus.MAPPING_UNAVAILABLE -> calendarSyncMappingUnavailable
        CalendarSyncStatus.FAILED -> calendarSyncFailed
    }

internal val Words.calendarSyncTitle
    get() = choose("همگام‌سازی تقویم · {0}", "Calendar sync · {0}", "Takvim eşitleme · {0}")

internal val Words.calendarSyncNote
    get() =
        choose(
            "خاموشی‌های تازه و پیش‌روی این خانه را به تقویمی که انتخاب می‌کنید اضافه می‌کند. رویدادها فقط زمان‌های عمومی خاموشی را دارند: بدون نام خانه، شناسهٔ قبض، توکن یا حساب. برنامه فقط رویدادهایی را که خودش ساخته به‌روز یا حذف می‌کند و رویدادهای ویرایش‌شده یا دیگر رویدادها را دست نمی‌زند. خاموش‌کردن همگام‌سازی، رویدادهای موجود را در تقویم باقی می‌گذارد. اجازهٔ تقویم فقط هنگام انتخاب تقویم خواسته می‌شود.",
            "Adds this home’s fresh upcoming outages to a calendar you choose. Events contain only generic outage times—no home name, bill ID, token or account. The app updates or removes only events it created and leaves edited or other events alone. Turning sync off leaves existing events in place. Calendar permission is requested only when you choose.",
            "Bu evin güncel ve yaklaşan kesintilerini seçtiğiniz takvime ekler. Etkinlikler yalnızca genel kesinti saatlerini içerir: ev adı, fatura no., belirteç veya hesap içermez. Uygulama yalnızca kendi oluşturduğu etkinlikleri günceller veya kaldırır; düzenlenen veya başka etkinliklere dokunmaz. Eşitlemeyi kapatmak mevcut etkinlikleri takvimde bırakır. Takvim izni yalnızca takvim seçtiğinizde istenir.",
        )

internal val Words.calendarSyncChoose
    get() = choose("انتخاب تقویم", "Choose calendar", "Takvim seç")

internal val Words.calendarSyncChooseTitle
    get() =
        choose(
            "یک تقویم قابل‌نویس انتخاب کنید",
            "Choose a writable calendar",
            "Yazılabilir bir takvim seçin",
        )

internal val Words.calendarSyncNoWritable
    get() =
        choose(
            "هیچ تقویم قابل‌نویسی پیدا نشد.",
            "No writable calendar found.",
            "Yazılabilir takvim bulunamadı.",
        )

internal val Words.calendarSyncSelected
    get() = choose("تقویم: {0}", "Calendar: {0}", "Takvim: {0}")

internal val Words.calendarSyncEnableLabel
    get() =
        choose(
            "همگام‌سازی این خانه با تقویم",
            "Sync this home to the calendar",
            "Bu evi takvimle eşitle",
        )

internal val Words.calendarSyncNow
    get() = choose("همگام‌سازی اکنون", "Sync now", "Şimdi eşitle")

internal val Words.calendarSyncSynced
    get() = choose("تقویم به‌روز شد.", "Calendar updated.", "Takvim güncellendi.")

internal val Words.calendarSyncUpToDate
    get() = choose("تقویم به‌روز است.", "Calendar is up to date.", "Takvim güncel.")

internal val Words.calendarSyncWaiting
    get() =
        choose(
            "برنامهٔ تازه لازم است؛ رویدادی تغییر نکرد.",
            "Needs a fresh schedule; no events were changed.",
            "Güncel program gerekli; hiçbir etkinlik değiştirilmedi.",
        )

internal val Words.calendarSyncPermission
    get() =
        choose(
            "اجازهٔ تقویم لازم است؛ رویدادی تغییر نکرد.",
            "Calendar permission is needed. No events were changed.",
            "Takvim izni gerekli; hiçbir etkinlik değiştirilmedi.",
        )

internal val Words.calendarSyncUnavailable
    get() =
        choose(
            "تقویم انتخاب‌شده در دسترس نیست یا فقط‌خواندنی است؛ رویدادی تغییر نکرد.",
            "Selected calendar is unavailable or read-only. No events were changed.",
            "Seçilen takvim kullanılamıyor veya salt okunur; hiçbir etkinlik değiştirilmedi.",
        )

internal val Words.calendarSyncMappingUnavailable
    get() =
        choose(
            "مالکیت ذخیره‌شدهٔ رویدادها خوانده نشد؛ رویدادی تغییر نکرد.",
            "Couldn’t read saved event ownership. No events were changed.",
            "Kayıtlı etkinlik sahipliği okunamadı; hiçbir etkinlik değiştirilmedi.",
        )

internal val Words.calendarSyncFailed
    get() =
        choose(
            "همگام‌سازی تقویم انجام نشد. دوباره تلاش کنید.",
            "Calendar sync failed. Try again.",
            "Takvim eşitleme başarısız. Tekrar deneyin.",
        )

internal val Words.calendarSyncOffLeft
    get() =
        choose(
            "همگام‌سازی تقویم خاموش است. رویدادهای موجود در تقویم باقی ماندند.",
            "Calendar sync is off. Existing events were left in your calendar.",
            "Takvim eşitleme kapalı. Mevcut etkinlikler takvimde bırakıldı.",
        )

internal val Words.calendarSyncEventDescription
    get() =
        choose(
            "پنجرهٔ خاموشی برنامه‌ریزی‌شده از آخرین برنامهٔ تازه. مدیریت‌شده توسط آذرخش؛ رویدادهای ویرایش‌شده دست‌نخورده می‌مانند.",
            "Planned outage window from the latest fresh schedule. Managed by Azarakhsh; edited events are left untouched.",
            "Son güncel programdan planlı kesinti aralığı. Azarakhsh tarafından yönetilir; düzenlenen etkinliklere dokunulmaz.",
        )
