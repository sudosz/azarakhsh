package io.github.sudosz.azarakhsh

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.datetime.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

interface Platform {
    fun read(): String?

    fun save(value: String)

    fun schedule(alerts: List<Alert>)

    fun enabled(): Boolean

    fun requestNotifications()

    fun test(title: String, body: String)

    val canConnect: Boolean
        get() = false

    val notificationsSupported: Boolean
        get() = true

    val reminderStylesSupported: Boolean
        get() = false

    val reminderCountdownSupported: Boolean
        get() = false

    val reminderSnoozeSupported: Boolean
        get() = false

    val batteryHintSupported: Boolean
        get() = false

    val watchRemindersSupported: Boolean
        get() = false

    val calendarExportSupported: Boolean
        get() = false

    fun exportCalendar(
        fileName: String,
        content: String,
        result: (CalendarExportResult) -> Unit,
    ) {
        result(CalendarExportResult.FAILED)
    }

    val calendarSyncSupported: Boolean
        get() = false

    fun calendarSyncBackend(): CalendarSyncBackend? = null

    val familyShareSupported: Boolean
        get() = false

    fun sharePlainText(subject: String, text: String): Boolean = false

    val telegramSendSupported: Boolean
        get() = false

    val outageHistorySupported: Boolean
        get() = false

    val chargingLossClueSupported: Boolean
        get() = false

    /**
     * Registers a local plugged signal only while observation is active. Returns a disposer, or
     * null when unsupported; [onReset] fires when observation pauses or loses lifecycle focus.
     */
    fun observePlugged(
        onPlugged: (Boolean) -> Unit,
        onReset: () -> Unit,
    ): (() -> Unit)? = null

    val taskerEventSupported: Boolean
        get() = false

    /** Sends the fixed local Tasker Intent Received broadcast; false when unsupported or failed. */
    fun sendTaskerEvent(): Boolean = false

    val finalEscalationSupported: Boolean
        get() = false

    /** Loads private local ready acknowledgements; empty when unsupported or unreadable. */
    fun readyAcknowledgements(): List<ReadyAck> = emptyList()

    /**
     * Records an earlier "I'm ready" acknowledgement only if [window] exactly matches the saved
     * home, schedule window and final reminder at click time.
     */
    fun acknowledgeReady(index: Int, window: EscalationWindow): Boolean = false

    val approximate: Boolean
        get() = false
}

data class Alert(val id: String, val at: Long, val title: String, val body: String)

@Serializable
internal data class Place(
    val feed: Feed,
    val offsets: Set<Int> = setOf(30, 5),
    val account: Account? = null,
    val lastBackgroundSync: Long? = null,
    val name: String = "",
    val issue: FetchIssue? = null,
    val billId: String? = account?.bill,
    val quietStart: Int? = null,
    val quietEnd: Int? = null,
    val pausedUntil: Long? = null,
    val reminderStyle: ReminderStyle = ReminderStyle.NORMAL,
    val showCountdown: Boolean = false,
    val showWindowCountdown: Boolean = false,
    val allowSnooze: Boolean = false,
    val remindAtEnd: Boolean = false,
    val eveningBriefing: Boolean = false,
    val detailedChangeNotices: Boolean = false,
    val batteryHint: Boolean = false,
    val historyEnabled: Boolean = false,
    val history: List<OutageHistoryEntry> = emptyList(),
    val chargingLossClue: Boolean = false,
    val taskerEvent: Boolean = false,
    val integrations: IntegrationSettings = IntegrationSettings(),
    val finalEscalation: Boolean = false,
    val finalAlarm: Boolean = false,
    val calendarSync: Boolean = false,
    val calendarSyncId: Long? = null,
    val calendarSyncName: String = "",
    val calendarSyncAccount: String = "",
    val calendarSyncAccountType: String = "",
    val calendarSyncOwner: String = "",
    val manualSchedule: ManualSchedule? = null,
    val useManual: Boolean = false,
    val manualReminders: Boolean = false,
)

internal fun Place.label(words: Words, index: Int): String {
    val custom = name.trim()
    if (custom.isNotEmpty()) return custom
    if (index > 0 && billId != null) return "${words.home} ${words.num(index + 1)}"
    return words.place(index)
}

@Serializable
internal data class Household(
    val language: Language = Language.FA,
    val light: Boolean = false,
    val places: List<Place> = emptyList(),
    val demo: Boolean = false,
    val offline: Boolean = false,
    val notify: Boolean = false,
    val watchReminders: Boolean = false,
    val suppressWatchMirroring: Boolean = false,
    val testAt: Long? = null,
    val theme: ThemeMode = if (light) ThemeMode.LIGHT else ThemeMode.DARK,
) {
    fun reset() = Household(language = language, light = light, theme = theme)

    /**
     * Copy safe for plain local storage: no provider accounts, bill identifiers, saved home names
     * or integration secrets (webhook URLs, last sandbox payloads), and provider feeds marked
     * expired so credentials can never be replayed from disk.
     */
    fun withoutCredentials(): Household = credentialFree(preserveFeed = false)

    /** Credential-free copy; [preserveFeed] keeps feed freshness markers (demo display data). */
    internal fun credentialFree(preserveFeed: Boolean): Household =
        copy(
            places =
                places.map {
                    it.copy(
                        account = null,
                        billId = null,
                        name = "",
                        integrations = IntegrationSettings(),
                        feed =
                            if (preserveFeed) it.feed
                            else it.feed.copy(status = SyncStatus.EXPIRED),
                    )
                },
        )

    fun needsRefresh(now: Long): Boolean =
        !demo &&
            places.any { place ->
                if (place.account == null || place.useManual) return@any false
                val schedule = place.feed.schedule
                place.feed.status != SyncStatus.FRESH ||
                    place.issue != null ||
                    schedule == null ||
                    now - schedule.checkedAt >= REFRESH_MS ||
                    now >= schedule.until
            }

    fun alerts(now: Long): List<Alert> {
        if (!notify) return emptyList()
        val words = Words(language)
        val reminders = places.flatMapIndexed { index, place ->
            val manual = place.useManual
            val stale = if (manual) false else (place.feed.stale(now) || offline)
            place.scheduledAlerts(now).map { reminder ->
                val label = place.label(words, index)
                when (reminder.kind) {
                    ReminderKind.START -> {
                        if (manual) {
                            Alert(
                                "$index-${reminder.id}",
                                reminder.at,
                                "${words.manualTitle} · $label",
                                "${words.manualTitle} · ${words.window(reminder.outage)}",
                            )
                        } else {
                            val prefix = if (demo) words.sample else words.next
                            val note = if (stale) words.stale else words.next
                            Alert(
                                "$index-${reminder.id}",
                                reminder.at,
                                "$prefix · $label",
                                "$note · ${words.window(reminder.outage)}",
                            )
                        }
                    }
                    ReminderKind.END -> {
                        if (manual) {
                            Alert(
                                "$index-${reminder.id}",
                                reminder.at,
                                "${words.manualTitle} · ${words.scheduledWindowEnded} · $label",
                                words.manualEndReminderBody(reminder.outage),
                            )
                        } else {
                            val prefix =
                                if (demo) "${words.sample} · ${words.scheduledWindowEnded}"
                                else words.scheduledWindowEnded
                            val schedule = place.feed.schedule
                            val body =
                                if (schedule != null) {
                                    words.endReminderBody(
                                        reminder.outage,
                                        schedule.checkedAt,
                                        stale,
                                    )
                                } else {
                                    words.notRestoredProof
                                }
                            Alert("$index-${reminder.id}", reminder.at, "$prefix · $label", body)
                        }
                    }
                    ReminderKind.BRIEFING -> {
                        if (manual) {
                            Alert(
                                "$index-${reminder.id}",
                                reminder.at,
                                "${words.manualTitle} · ${words.tomorrowOutagesTitle} · $label",
                                "${words.manualTitle} · ${words.briefingBody(reminder.outages, stale = false)}",
                            )
                        } else {
                            val prefix =
                                if (demo) "${words.sample} · ${words.tomorrowOutagesTitle}"
                                else words.tomorrowOutagesTitle
                            Alert(
                                "$index-${reminder.id}",
                                reminder.at,
                                "$prefix · $label",
                                words.briefingBody(reminder.outages, stale),
                            )
                        }
                    }
                }
            }
        }
        val test = testAt?.takeIf { demo && it >= now } ?: return reminders.sortedBy { it.at }
        return (reminders + Alert("demo-test", test, words.sample, words.testBody)).sortedBy {
            it.at
        }
    }

    fun simulate(now: Long): Household {
        val first = (now / 60000 + 155) * 60000
        val tomorrow = dayStart(tehranDate(now).plus(1, DateTimeUnit.DAY))
        fun sample(stamp: Long, vararg starts: Long) =
            Place(
                Feed(
                    Schedule(
                        stamp,
                        stamp,
                        dayStart(tehranDate(now)),
                        tomorrow + 6 * 86400000,
                        starts.map { Outage("demo-$it", it, it + 7200000) },
                    ),
                    if (stamp == now) SyncStatus.FRESH else SyncStatus.STALE,
                ),
            )
        return reset()
            .copy(
                demo = true,
                places =
                    listOf(
                        sample(now, first, tomorrow + 2 * 86400000 + 18 * 3600000),
                        sample(now, tomorrow + 10 * 3600000),
                        sample(now - 86400000),
                    ),
            )
    }
}

internal const val STALE_MS = 3 * 3600000L
internal const val REFRESH_MS = 60 * 60 * 1000L

internal fun Feed.stale(now: Long) =
    status != SyncStatus.FRESH ||
        schedule == null ||
        now - schedule.checkedAt >= STALE_MS ||
        now >= schedule.until

internal fun nowMs() = Clock.System.now().toEpochMilliseconds()

/**
 * Encodes [value] for plain local storage: decoded first so malformed input fails loudly, then
 * re-encoded credential-free. Demo states keep their sample feeds (their freshness markers are part
 * of the demo display) while still shedding accounts, names and integration secrets.
 */
internal fun sanitizedHouseholdJson(value: String): String {
    val state = Json.decodeFromString<Household>(value)
    return Json.encodeToString(
        Household.serializer(),
        state.credentialFree(preserveFeed = state.demo),
    )
}

/** Outcome of reading persisted household state, keeping "nothing saved yet" apart from errors. */
internal sealed interface HouseholdRead {
    /** A household decoded from local storage. */
    data class Loaded(val value: Household) : HouseholdRead

    /** Local storage could not be read or decoded. Retry; never treat this as an empty state. */
    data object Failed : HouseholdRead

    /** Nothing saved yet: an empty household is the real first-run state. */
    data object Absent : HouseholdRead
}

/**
 * Reads persisted state with the absent/error distinction. [load] deliberately stays lenient for
 * background callers; interactive flows must use this so a failed read can never be persisted as an
 * empty household. A read that returns null is genuinely absent: platforms surface read failures by
 * throwing.
 */
internal fun readHousehold(platform: Platform): HouseholdRead {
    val raw =
        try {
            platform.read()
        } catch (_: Exception) {
            return HouseholdRead.Failed
        }
    if (raw == null) return HouseholdRead.Absent
    return try {
        HouseholdRead.Loaded(Json.decodeFromString<Household>(raw))
    } catch (_: Exception) {
        HouseholdRead.Failed
    }
}

/**
 * Base household for connecting a newly signed-in account: the loaded household, or the empty
 * first-run household when nothing is saved yet. Null when storage failed to read, so a failed read
 * can never become the basis of a fresh sign-in that persists over real saved data.
 */
internal fun HouseholdRead.orEmptyIfAbsent(): Household? =
    when (this) {
        is HouseholdRead.Loaded -> value
        HouseholdRead.Absent -> Household(theme = ThemeMode.SYSTEM)
        HouseholdRead.Failed -> null
    }

/**
 * Lenient for background callers, but fail closed on a read error: an unreadable store throws from
 * [Platform.read] and must never look like an empty household that a caller then persists over.
 */
internal fun load(platform: Platform): Household =
    platform.read()?.let { Json.decodeFromString<Household>(it) }
        ?: Household(theme = ThemeMode.SYSTEM)

internal fun save(platform: Platform, value: Household) {
    platform.save(Json.encodeToString(value))
    platform.schedule(value.alerts(nowMs()))
}

/** Outcome of an interactive save: the household is persisted; reminders may not be rescheduled. */
internal enum class SaveOutcome {
    SAVED,
    SCHEDULING_FAILED,
}

/**
 * Interactive-save variant of [save]: persistence is authoritative. A reminder-scheduling failure
 * is reported through [SaveOutcome] instead of failing the save, so stored data is never reported
 * as lost and the UI can warn explicitly. Background sync keeps [save]'s strict behavior so its
 * scheduling retries stay in place.
 */
internal fun saveInteractive(platform: Platform, value: Household): SaveOutcome {
    platform.save(Json.encodeToString(value))
    return try {
        platform.schedule(value.alerts(nowMs()))
        SaveOutcome.SAVED
    } catch (_: Exception) {
        SaveOutcome.SCHEDULING_FAILED
    }
}

fun connected(platform: Platform) =
    load(platform).let { state ->
        !state.demo && state.places.any { it.account != null && !it.useManual }
    }

fun pending(platform: Platform, now: Long) = load(platform).alerts(now)

// Android can batch an alarm past its trigger time. Only recover undelivered alerts
// still in the current plan, for less than the shortest selectable lead time.
internal fun Household.dueAlerts(queued: List<Alert>, now: Long): List<Alert> {
    val since = now - 5 * 60_000L + 1
    val due = queued.filter { it.at in since until now }
    if (due.isEmpty()) return emptyList()
    return alerts(since).filter { alert ->
        due.any { it.id == alert.id && it.at == alert.at }
    }
}

fun refresh(platform: Platform) = platform.schedule(pending(platform, nowMs()))

private val syncing = Mutex()

// Serialize the final read and write with foreground edits. Ktor suspends during network I/O.
suspend fun sync(platform: Platform, background: Boolean = false, onlyBill: String? = null) =
    withContext(Dispatchers.Main.immediate) {
        syncWith(platform, provider, background, onlyBill)
    }

internal suspend fun syncWith(
    platform: Platform,
    service: Provider,
    background: Boolean = false,
    onlyBill: String? = null,
) =
    syncWithFetcher(platform, background, onlyBill) { account, now ->
        service.fetchDetailed(account, now)
    }

internal suspend fun syncWithFetcher(
    platform: Platform,
    background: Boolean = false,
    onlyBill: String? = null,
    clock: () -> Long = { nowMs() },
    fetch: suspend (Account, Long) -> FetchResult,
) = syncing.withLock {
    val initial = load(platform)
    if (initial.demo || !platform.canConnect) return@withLock
    val targets =
        initial.places
            .mapNotNull { place ->
                if (place.useManual) return@mapNotNull null
                val account = place.account ?: return@mapNotNull null
                if (onlyBill != null && account.bill != onlyBill) return@mapNotNull null
                account
            }
            .distinctBy { it.bill to it.token }
    if (targets.isEmpty()) return@withLock

    val results = LinkedHashMap<Pair<String, String>, FetchResult>()
    for (account in targets) {
        val key = account.bill to account.token
        results[key] =
            try {
                fetch(account, clock())
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                FetchResult(update = Update.Failed, issue = FetchIssue.NETWORK)
            }
        if (results[key]?.issue == FetchIssue.RATE_LIMIT) break
    }
    val completedAt = clock()

    // Re-read after the network round trips so disconnect and preference changes win.
    val state = load(platform)
    if (state.demo || state.places.isEmpty()) return@withLock
    val words = Words(state.language)
    val messages = mutableListOf<ChangeMessage>()
    var hasGenericChange = false
    val places =
        state.places.mapIndexedNotNull { index, place ->
            if (place.useManual) return@mapIndexedNotNull place
            val account = place.account ?: return@mapIndexedNotNull place
            val key = account.bill to account.token
            val result = results[key] ?: return@mapIndexedNotNull place
            if (
                initial.places.none {
                    !it.useManual &&
                        it.account?.bill == account.bill &&
                        it.account.token == account.token
                }
            ) {
                return@mapIndexedNotNull place
            }

            val issue = result.issue
            val update = result.update
            var feed =
                reconcile(
                    place.feed,
                    if (issue == FetchIssue.PARTIAL && update is Update.Snapshot) {
                        update.copy(complete = false)
                    } else {
                        update
                    },
                )
            if (feed.status == SyncStatus.REVOKED) return@mapIndexedNotNull null
            if (issue == FetchIssue.PARTIAL) feed = feed.copy(status = SyncStatus.STALE)
            val changed =
                feed.status == SyncStatus.FRESH &&
                    feed.schedule?.outages.orEmpty().toSet() !=
                        place.feed.schedule?.outages.orEmpty().toSet()
            if (place.detailedChangeNotices) {
                val change =
                    acceptedCompleteSchedules(place.feed, update, issue, feed, completedAt)?.let {
                        (before, after) ->
                        scheduleChange(before, after, completedAt)
                    }
                if (change != null && place.reminderAllowed(completedAt)) {
                    messages +=
                        ChangeMessage(
                            words.changePlace(index),
                            words.scheduleChangeText(change),
                        )
                }
            } else if (changed) {
                hasGenericChange = true
            }
            val backgroundStamp =
                if (
                    background &&
                        issue == null &&
                        update is Update.Snapshot &&
                        feed !== place.feed &&
                        feed.status == SyncStatus.FRESH
                ) {
                    update.schedule.checkedAt
                } else {
                    place.lastBackgroundSync
                }
            val remainingAccount = account.takeUnless { feed.status == SyncStatus.EXPIRED }
            place.copy(
                feed = feed,
                account = remainingAccount,
                integrations =
                    if (remainingAccount == null) IntegrationSettings() else place.integrations,
                billId = account.bill,
                issue = issue,
                lastBackgroundSync = backgroundStamp,
                historyEnabled = place.historyEnabled && remainingAccount != null,
                history = if (remainingAccount == null) emptyList() else place.history,
                chargingLossClue =
                    place.chargingLossClue && place.historyEnabled && remainingAccount != null,
            )
        }
    val savedState = state.copy(places = places)
    save(platform, savedState)
    if ((messages.isNotEmpty() || hasGenericChange) && state.notify && platform.enabled()) {
        when {
            messages.isEmpty() -> platform.test(words.changeAlert, words.changed)
            messages.size == 1 && !hasGenericChange -> {
                val only = messages.single()
                platform.test("${words.changeAlert} · ${only.label}", only.detail)
            }
            else -> {
                val lines =
                    messages.map { "${it.label} · ${it.detail}" } +
                        if (hasGenericChange) listOf(words.changed) else emptyList()
                platform.test(words.changeAlert, lines.joinToString("\n"))
            }
        }
    }
    if (platform.calendarSyncSupported) {
        val backend = platform.calendarSyncBackend()
        if (backend != null) {
            try {
                reconcileCalendarSync(
                    savedState,
                    completedAt,
                    backend,
                    currentHousehold = { load(platform) },
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // Calendar sync is optional and never blocks or fails a schedule refresh.
            }
        }
    }
}

private data class ChangeMessage(val label: String, val detail: String)

internal data class WatchEntry(
    val index: Int,
    val place: Place,
    val next: Outage?,
    val hasSchedule: Boolean,
)

internal fun Household.watchEntry(now: Long): WatchEntry? {
    if (places.isEmpty()) return null
    val entries = places.mapIndexed { index, place ->
        val schedule = place.effectiveFeed(now).schedule
        val next = schedule?.outages?.filter { it.end > now }?.minByOrNull { it.start }
        WatchEntry(index, place, next, schedule != null)
    }
    val upcoming =
        entries
            .mapNotNull { entry -> entry.next?.let { entry to it } }
            .minByOrNull { it.second.start }
    return upcoming?.first ?: entries.firstOrNull { it.hasSchedule } ?: entries.first()
}

internal fun Household.watchHome(now: Long): Place? = watchEntry(now)?.place

/**
 * Privacy-reduced watch summary: with multiple homes it uses only a localized generic home number
 * and never includes saved home names, accounts, tokens, bills or provider IDs.
 */
fun watchSummary(platform: Platform): String = watchSummary(load(platform), nowMs())

internal fun watchSummary(state: Household, now: Long): String {
    if (state.places.isEmpty()) return ""
    val words = Words(state.language)
    val chosen = state.watchEntry(now) ?: return ""
    val manual = chosen.place.useManual
    val feed = chosen.place.effectiveFeed(now)
    val schedule = feed.schedule ?: return words.noSchedule
    val stale = !manual && (state.offline || feed.stale(now))
    val window = chosen.next?.let { words.date(tehranDate(it.start)) + " " + words.window(it) }
    val sample = if (state.demo) words.sample + " · " else ""
    val label = if (state.places.size > 1) words.changePlace(chosen.index) + " · " else ""
    val status =
        when {
            manual -> words.manualTitle
            stale -> words.stale
            else -> words.checked
        }
    val statusTime = if (manual) "" else " " + words.time(schedule.checkedAt)
    return sample +
        label +
        (window ?: if (stale) words.noSchedule else words.empty) +
        "\n" +
        status +
        statusTime
}
