package io.github.sudosz.azarakhsh.wear

internal const val WEAR_DATA_PATH = "/azarakhsh/summary"
internal const val WEAR_SUMMARY_LIMIT = 256
internal const val WEAR_DISPLAY_VERSION = 1
internal const val WEAR_DISPLAY_MAX_HOME_NUMBER = 99

enum class WearDisplaySource(val code: Int) {
    NONE(0),
    PROVIDER(1),
    MANUAL(2);

    companion object {
        fun fromCode(code: Int): WearDisplaySource? = entries.firstOrNull { it.code == code }
    }
}

enum class WearDisplayStatus(val code: Int) {
    NO_SCHEDULE(0),
    EMPTY(1),
    OK(2),
    STALE(3),
    OFFLINE(4);

    companion object {
        fun fromCode(code: Int): WearDisplayStatus? = entries.firstOrNull { it.code == code }
    }
}

/**
 * Validated, non-PII structured display metadata from the phone's authoritative watch entry. When
 * absent or invalid on older/malformed payloads, the watch degrades to the legacy summary text.
 */
data class WearDisplayPayload(
    val language: WearLanguage,
    val sample: Boolean,
    val homeNumber: Int,
    val source: WearDisplaySource,
    val status: WearDisplayStatus,
    val checkedAt: Long,
    val validUntil: Long,
    val windowStart: Long,
    val windowEnd: Long,
) {
    val hasWindow: Boolean
        get() = windowStart > 0L && windowEnd > windowStart

    companion object {
        fun fromPayload(
            version: Int,
            language: String?,
            sample: Boolean,
            homeNumber: Int,
            source: Int,
            status: Int,
            checkedAt: Long,
            validUntil: Long,
            windowStart: Long,
            windowEnd: Long,
        ): WearDisplayPayload? {
            if (version != WEAR_DISPLAY_VERSION) return null
            val parsedLanguage = WearLanguage.fromCode(language) ?: return null
            if (homeNumber !in 0..WEAR_DISPLAY_MAX_HOME_NUMBER) return null
            val parsedSource = WearDisplaySource.fromCode(source) ?: return null
            val parsedStatus = WearDisplayStatus.fromCode(status) ?: return null
            if (checkedAt < 0L || validUntil < 0L) return null
            val noWindow = windowStart == 0L && windowEnd == 0L
            val validWindow = windowStart > 0L && windowEnd > windowStart
            if (!noWindow && !validWindow) return null
            when (parsedSource) {
                WearDisplaySource.NONE -> {
                    if (
                        parsedStatus != WearDisplayStatus.NO_SCHEDULE ||
                            checkedAt != 0L ||
                            validUntil != 0L ||
                            !noWindow
                    ) {
                        return null
                    }
                }
                WearDisplaySource.MANUAL -> {
                    if (checkedAt != 0L || validUntil != 0L) return null
                    if (parsedStatus == WearDisplayStatus.EMPTY && !noWindow) return null
                    if (parsedStatus == WearDisplayStatus.OK && !validWindow) return null
                    if (
                        parsedStatus != WearDisplayStatus.EMPTY &&
                            parsedStatus != WearDisplayStatus.OK
                    ) {
                        return null
                    }
                }
                WearDisplaySource.PROVIDER -> {
                    if (
                        (parsedStatus == WearDisplayStatus.EMPTY ||
                            parsedStatus == WearDisplayStatus.NO_SCHEDULE) && !noWindow
                    ) {
                        return null
                    }
                    if (parsedStatus == WearDisplayStatus.OK && !validWindow) return null
                }
            }
            return WearDisplayPayload(
                language = parsedLanguage,
                sample = sample,
                homeNumber = homeNumber,
                source = parsedSource,
                status = parsedStatus,
                checkedAt = checkedAt,
                validUntil = validUntil,
                windowStart = windowStart,
                windowEnd = windowEnd,
            )
        }
    }
}

enum class WearLanguage(val code: String) {
    FA("FA"),
    EN("EN"),
    TR("TR");

    companion object {
        fun fromCode(code: String?): WearLanguage? = entries.firstOrNull { it.code == code?.trim() }
    }
}

enum class WearReminderKind(val code: Int) {
    SOON(0),
    START(1),
    END(2),
    BRIEFING(3);

    companion object {
        fun fromCode(code: Int): WearReminderKind? = entries.firstOrNull { it.code == code }
    }
}

data class WearReminder(val at: Long, val kind: WearReminderKind)

data class WearReminderPlan(
    val enabled: Boolean = false,
    val language: WearLanguage = WearLanguage.EN,
    val sample: Boolean = false,
    val reminders: List<WearReminder> = emptyList(),
) {
    companion object {
        const val VERSION = 1
        const val LIMIT = 24
        val DISABLED = WearReminderPlan()

        /**
         * Validates the minimized Data Layer reminder section. Unknown versions, mismatched arrays,
         * excessive counts, invalid kinds/times, duplicates or non-ascending entries fail closed to
         * null so the watch keeps showing only the summary without scheduling untrusted reminders.
         */
        fun fromPayload(
            version: Int,
            enabled: Boolean,
            language: String?,
            sample: Boolean,
            times: LongArray?,
            kinds: List<Int>?,
        ): WearReminderPlan? {
            if (version != VERSION) return null
            val parsedLanguage = WearLanguage.fromCode(language)
            if (!enabled) {
                if ((times != null && times.isNotEmpty()) || !kinds.isNullOrEmpty()) return null
                return WearReminderPlan(
                    enabled = false,
                    language = parsedLanguage ?: WearLanguage.EN,
                    sample = sample,
                )
            }
            val lang = parsedLanguage ?: return null
            if (times == null || kinds == null || times.size != kinds.size) return null
            if (times.size > LIMIT) return null
            val reminders = ArrayList<WearReminder>(times.size)
            for (index in times.indices) {
                val at = times[index]
                val kind = WearReminderKind.fromCode(kinds[index]) ?: return null
                if (at <= 0L) return null
                val previous = reminders.lastOrNull()
                if (previous != null) {
                    if (at < previous.at) return null
                    if (at == previous.at && kind.code <= previous.kind.code) return null
                }
                reminders += WearReminder(at, kind)
            }
            return WearReminderPlan(
                enabled = true,
                language = lang,
                sample = sample,
                reminders = reminders,
            )
        }
    }
}

data class WatchState(
    val summary: String? = null,
    val timestamp: Long = 0L,
    val plan: WearReminderPlan = WearReminderPlan.DISABLED,
    val displayPayload: WearDisplayPayload? = null,
) {
    val hasMessage: Boolean
        get() = timestamp > 0L

    val hasSummary: Boolean
        get() = hasMessage && !summary.isNullOrBlank()

    fun merge(newer: WatchState): WatchState =
        when {
            !newer.hasMessage -> this
            !hasMessage || newer.timestamp >= timestamp -> newer
            else -> this
        }
}

internal fun isExactWearPath(path: String?): Boolean = path == WEAR_DATA_PATH

/**
 * Validates the untrusted Wear Data Layer boundary. Only a positive timestamp, bounded summary text
 * and a plan already validated by [WearReminderPlan.fromPayload] are accepted. Callers rely on the
 * Play Services Data Layer's package/signature isolation rather than sender node guesses.
 */
internal fun validateWearState(
    timestamp: Long,
    summary: String?,
    plan: WearReminderPlan,
): WatchState? {
    if (timestamp <= 0L) return null
    val text = summary ?: ""
    if (text.length > WEAR_SUMMARY_LIMIT) return null
    return WatchState(summary = text, timestamp = timestamp, plan = plan)
}

/**
 * Returns whether a Data Layer payload may replace the process-memory summary/cleared display.
 * Equal timestamps repopulate memory only after a fresh process starts (memory empty); replays
 * never replace an already displayed summary or cleared state.
 */
internal fun acceptWearDisplay(
    memoryTimestamp: Long,
    persistedTimestamp: Long,
    incoming: WatchState,
): Boolean {
    if (!incoming.hasMessage) return false
    val ordered = maxOf(memoryTimestamp, persistedTimestamp)
    if (incoming.timestamp > ordered) return true
    return incoming.timestamp == ordered && memoryTimestamp <= 0L
}

/**
 * What the watch may persist: an ordering timestamp and a validated reminder plan. Summaries are
 * deliberately absent because they are displayed from process memory only, never written to disk.
 */
internal data class WearPersistedState(
    val timestamp: Long = 0L,
    val plan: WearReminderPlan = WearReminderPlan.DISABLED,
)

internal object WearPersistencePolicy {
    /**
     * Legacy/preference read policy: without watch opt-in any stored plan is ignored and wiped by
     * the caller; summaries are never part of persisted state.
     */
    fun read(
        consent: Boolean,
        timestamp: Long,
        storedPlan: WearReminderPlan?,
    ): WearPersistedState {
        val validTimestamp = if (timestamp > 0L) timestamp else 0L
        if (!consent || validTimestamp <= 0L) return WearPersistedState(validTimestamp)
        return WearPersistedState(validTimestamp, storedPlan ?: WearReminderPlan.DISABLED)
    }

    /**
     * Plain Data Layer events are strictly ordered and persisted only after watch opt-in. Equal or
     * older payloads are rejected so redelivery cannot restore consumed reminders or overwrite a
     * cleared tombstone.
     */
    fun apply(
        current: WearPersistedState,
        consent: Boolean,
        incoming: WatchState,
    ): WearPersistedState? {
        if (!consent || !incoming.hasMessage) return null
        if (incoming.timestamp <= 0L) return null
        if (current.timestamp > 0L && incoming.timestamp <= current.timestamp) return null
        return WearPersistedState(
            timestamp = incoming.timestamp,
            plan = if (incoming.plan.enabled) incoming.plan else WearReminderPlan.DISABLED,
        )
    }

    /**
     * Explicit consent enable reloads the authoritative latest Data Layer item: equal to a
     * revocation tombstone is allowed so a still-current plan can be restored, but older payloads
     * remain rejected. Without consent nothing is restored.
     */
    fun restoreLatestOnConsent(
        current: WearPersistedState,
        consent: Boolean,
        latest: WatchState,
    ): WearPersistedState? {
        if (!consent || !latest.hasMessage || latest.timestamp <= 0L) return null
        if (current.timestamp > 0L && latest.timestamp < current.timestamp) return null
        return WearPersistedState(
            timestamp = latest.timestamp,
            plan = if (latest.plan.enabled) latest.plan else WearReminderPlan.DISABLED,
        )
    }

    /** Revocation wipes the plan while retaining only the ordering timestamp tombstone. */
    fun revocation(current: WearPersistedState): WearPersistedState =
        if (current.timestamp > 0L) {
            WearPersistedState(current.timestamp, WearReminderPlan.DISABLED)
        } else {
            WearPersistedState()
        }

    /** Phone deletion clears the plan but keeps its timestamp tombstone against older replays. */
    fun cleared(current: WearPersistedState): WearPersistedState =
        if (current.timestamp > 0L) {
            WearPersistedState(current.timestamp, WearReminderPlan.DISABLED)
        } else {
            WearPersistedState()
        }
}

internal data class EventsResult(
    val newest: WatchState?,
    val deleted: Boolean,
)

internal data class WearWatchStoreState(
    val timestamp: Long = 0L,
    val summary: String? = null,
    val plan: WearReminderPlan = WearReminderPlan.DISABLED,
) {
    val hasMessage: Boolean
        get() = timestamp > 0L

    val hasSummary: Boolean
        get() = hasMessage && !summary.isNullOrBlank()

    /**
     * Applies only a strictly newer payload. Equal timestamps are treated as redelivery so a
     * consumed reminder cannot be restored by a duplicate Data Layer event.
     */
    fun apply(incoming: WatchState): WearWatchStoreState? {
        if (!incoming.hasMessage || incoming.timestamp <= timestamp) return null
        return WearWatchStoreState(
            timestamp = incoming.timestamp,
            summary = incoming.summary ?: "",
            plan = incoming.plan,
        )
    }

    fun active(now: Long): List<WearReminder> =
        if (!plan.enabled) emptyList() else plan.reminders.filter { it.at > now }

    fun prune(now: Long): WearWatchStoreState {
        if (!plan.enabled) return this
        val remaining = active(now)
        if (remaining.size == plan.reminders.size) return this
        return copy(plan = plan.copy(reminders = remaining))
    }

    /** Keeps a timestamp tombstone so delayed older payloads cannot resurrect deleted reminders. */
    fun cleared(): WearWatchStoreState =
        if (hasMessage) copy(summary = "", plan = WearReminderPlan.DISABLED) else this

    /**
     * Validates delivery against the actual stored plan and clock. Early broadcasts are ignored
     * without consuming; obsolete broadcasts at least [WEAR_DELIVERY_GRACE_MS] late are consumed
     * without posting; broadcasts less than five minutes late are delivered once. Only the matched
     * kind is removed so same-time distinct kinds survive for their own broadcasts.
     */
    fun deliver(at: Long, kind: WearReminderKind, now: Long): WearDeliveryDecision {
        if (!plan.enabled) return WearDeliveryDecision.Ignored
        val index = plan.reminders.indexOfFirst { it.at == at && it.kind == kind }
        if (index < 0) return WearDeliveryDecision.Ignored
        if (now < at) return WearDeliveryDecision.Early
        val reminder = plan.reminders[index]
        val remaining = plan.reminders.filterIndexed { i, _ -> i != index }
        val next = copy(plan = plan.copy(reminders = remaining))
        if (now - at >= WEAR_DELIVERY_GRACE_MS) {
            return WearDeliveryDecision.LateDropped(next)
        }
        return WearDeliveryDecision.Deliver(
            WearDueReminder(
                reminder = reminder,
                language = plan.language,
                sample = plan.sample,
                nextState = next,
            ),
        )
    }
}

internal const val WEAR_DELIVERY_GRACE_MS = 5 * 60_000L
internal const val WEAR_SNOOZE_DELAY_MS = 5 * 60_000L
internal const val WEAR_SNOOZE_LIMIT = WearReminderPlan.LIMIT

internal data class WearSnoozeNotice(
    val reminder: WearReminder,
    val planTimestamp: Long,
    val postedAt: Long,
)

internal data class WearSnoozeRecord(
    val reminder: WearReminder,
    val planTimestamp: Long,
    val dueAt: Long,
)

/**
 * Watch-local snooze bookkeeping. Notices remember only timely native notifications already posted
 * so their one-time action cannot be replayed; pending records remember one future five-minute
 * follow-up each. Both carry only generic kind/time values and are wiped on revocation or replan.
 */
internal data class WearSnoozeState(
    val notices: List<WearSnoozeNotice> = emptyList(),
    val pending: List<WearSnoozeRecord> = emptyList(),
) {
    companion object {
        val EMPTY = WearSnoozeState()
    }
}

internal sealed interface WearSnoozeDecision {
    data object Ignored : WearSnoozeDecision

    data class Scheduled(
        val record: WearSnoozeRecord,
        val nextState: WearSnoozeState,
    ) : WearSnoozeDecision
}

internal sealed interface WearSnoozeDeliveryDecision {
    data object Ignored : WearSnoozeDeliveryDecision

    data object Early : WearSnoozeDeliveryDecision

    data class LateDropped(val nextState: WearSnoozeState) : WearSnoozeDeliveryDecision

    data class Deliver(val due: WearSnoozedDue) : WearSnoozeDeliveryDecision
}

internal data class WearSnoozedDue(
    val reminder: WearReminder,
    val planTimestamp: Long,
    val dueAt: Long,
    val nextState: WearSnoozeState,
)

internal object WearSnoozePolicy {
    fun isTimely(reminder: WearReminder, at: Long): Boolean =
        reminder.at > 0L && at >= reminder.at && at - reminder.at < WEAR_DELIVERY_GRACE_MS

    /**
     * Records eligibility only for a timely notification that was actually posted under the current
     * plan generation. Duplicate calls are idempotent and older-plan notices are pruned so a stale
     * snooze action cannot outlive a replan.
     */
    fun rememberNotice(
        state: WearSnoozeState,
        planEnabled: Boolean,
        planTimestamp: Long,
        reminder: WearReminder,
        postedAt: Long,
    ): WearSnoozeState? {
        if (!planEnabled || planTimestamp <= 0L) return null
        if (!isTimely(reminder, postedAt)) return null
        if (
            state.notices.any {
                it.reminder == reminder && it.planTimestamp == planTimestamp
            }
        ) {
            return state
        }
        val notices =
            (state.notices.filter {
                    it.planTimestamp == planTimestamp && isTimely(it.reminder, it.postedAt)
                } + WearSnoozeNotice(reminder, planTimestamp, postedAt))
                .sortedWith(
                    compareBy<WearSnoozeNotice> { it.postedAt }
                        .thenBy { it.reminder.at }
                        .thenBy { it.reminder.kind.code },
                )
                .takeLast(WEAR_SNOOZE_LIMIT)
        return state.copy(notices = notices)
    }

    /**
     * Consumes one matching notice and creates one five-minute follow-up from [now]. Missing
     * consent/permission/plan, a mismatched plan generation, a consumed action or a replay is
     * ignored without creating alarms.
     */
    fun schedule(
        state: WearSnoozeState,
        planEnabled: Boolean,
        planTimestamp: Long,
        consent: Boolean,
        notificationsEnabled: Boolean,
        reminder: WearReminder,
        actionPlanTimestamp: Long,
        now: Long,
    ): WearSnoozeDecision {
        if (!consent || !notificationsEnabled || !planEnabled || planTimestamp <= 0L) {
            return WearSnoozeDecision.Ignored
        }
        if (actionPlanTimestamp != planTimestamp || now <= 0L) {
            return WearSnoozeDecision.Ignored
        }
        val noticeIndex =
            state.notices.indexOfFirst {
                it.reminder == reminder &&
                    it.planTimestamp == planTimestamp &&
                    isTimely(it.reminder, it.postedAt)
            }
        if (noticeIndex < 0) return WearSnoozeDecision.Ignored
        if (state.pending.any { it.reminder == reminder && it.planTimestamp == planTimestamp }) {
            return WearSnoozeDecision.Ignored
        }
        if (state.pending.size >= WEAR_SNOOZE_LIMIT) return WearSnoozeDecision.Ignored
        val dueAt =
            if (now > Long.MAX_VALUE - WEAR_SNOOZE_DELAY_MS) {
                Long.MAX_VALUE
            } else {
                now + WEAR_SNOOZE_DELAY_MS
            }
        if (dueAt <= now) return WearSnoozeDecision.Ignored
        val record = WearSnoozeRecord(reminder, planTimestamp, dueAt)
        val pending =
            (state.pending + record)
                .sortedWith(
                    compareBy<WearSnoozeRecord> { it.dueAt }
                        .thenBy { it.reminder.at }
                        .thenBy { it.reminder.kind.code },
                )
                .takeLast(WEAR_SNOOZE_LIMIT)
        val next =
            state.copy(
                notices = state.notices.filterIndexed { index, _ -> index != noticeIndex },
                pending = pending,
            )
        return WearSnoozeDecision.Scheduled(record, next)
    }

    /**
     * Validates a snooze delivery alarm against the still-current plan generation. Early broadcasts
     * leave the record intact; a delivered or too-late broadcast consumes it exactly once so
     * duplicate alarms or redelivery cannot post twice.
     */
    fun deliver(
        state: WearSnoozeState,
        planEnabled: Boolean,
        planTimestamp: Long,
        consent: Boolean,
        notificationsEnabled: Boolean,
        reminder: WearReminder,
        actionPlanTimestamp: Long,
        actionDueAt: Long,
        now: Long,
    ): WearSnoozeDeliveryDecision {
        if (!consent || !notificationsEnabled || !planEnabled || planTimestamp <= 0L) {
            return WearSnoozeDeliveryDecision.Ignored
        }
        if (actionPlanTimestamp != planTimestamp || actionDueAt <= 0L) {
            return WearSnoozeDeliveryDecision.Ignored
        }
        val index =
            state.pending.indexOfFirst {
                it.reminder == reminder &&
                    it.planTimestamp == actionPlanTimestamp &&
                    it.dueAt == actionDueAt
            }
        if (index < 0) return WearSnoozeDeliveryDecision.Ignored
        if (now < actionDueAt) return WearSnoozeDeliveryDecision.Early
        val next = state.copy(pending = state.pending.filterIndexed { i, _ -> i != index })
        if (now - actionDueAt >= WEAR_DELIVERY_GRACE_MS) {
            return WearSnoozeDeliveryDecision.LateDropped(next)
        }
        return WearSnoozeDeliveryDecision.Deliver(
            WearSnoozedDue(reminder, actionPlanTimestamp, actionDueAt, next),
        )
    }

    /** Drops records/notices from older plans or with expired delivery times, keeping the rest. */
    fun reconcile(
        state: WearSnoozeState,
        planEnabled: Boolean,
        planTimestamp: Long,
        consent: Boolean,
        now: Long,
    ): WearSnoozeState {
        if (!consent || !planEnabled || planTimestamp <= 0L) return WearSnoozeState.EMPTY
        val notices =
            state.notices
                .filter {
                    it.planTimestamp == planTimestamp && isTimely(it.reminder, it.postedAt)
                }
                .sortedWith(
                    compareBy<WearSnoozeNotice> { it.postedAt }
                        .thenBy { it.reminder.at }
                        .thenBy { it.reminder.kind.code },
                )
                .takeLast(WEAR_SNOOZE_LIMIT)
        val pending =
            state.pending
                .filter { it.planTimestamp == planTimestamp && it.dueAt > now }
                .sortedWith(
                    compareBy<WearSnoozeRecord> { it.dueAt }
                        .thenBy { it.reminder.at }
                        .thenBy { it.reminder.kind.code },
                )
                .take(WEAR_SNOOZE_LIMIT)
        return WearSnoozeState(notices, pending)
    }
}

internal sealed interface WearDeliveryDecision {
    data object Ignored : WearDeliveryDecision

    data object Early : WearDeliveryDecision

    data class LateDropped(val nextState: WearWatchStoreState) : WearDeliveryDecision

    data class Deliver(val due: WearDueReminder) : WearDeliveryDecision
}

internal data class WearDueReminder(
    val reminder: WearReminder,
    val language: WearLanguage,
    val sample: Boolean,
    val nextState: WearWatchStoreState,
)

internal object WearReminderPolicy {
    fun shouldSchedule(
        watchConsent: Boolean,
        notificationsEnabled: Boolean,
        planEnabled: Boolean,
    ): Boolean = watchConsent && notificationsEnabled && planEnabled
}

internal fun encodeWearPlan(plan: WearReminderPlan): String = buildString {
    append(WearReminderPlan.VERSION)
    append('|')
    append(if (plan.enabled) '1' else '0')
    append('|')
    append(plan.language.code)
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

internal fun decodeWearPlan(raw: String): WearReminderPlan? {
    val parts = raw.split('|')
    if (parts.size != 5) return null
    val version = parts[0].toIntOrNull() ?: return null
    val enabled = parts[1].flagOrNull() ?: return null
    val language = parts[2]
    val sample = parts[3].flagOrNull() ?: return null
    val entries = parts[4]
    val times = ArrayList<Long>()
    val kinds = ArrayList<Int>()
    if (entries.isNotEmpty()) {
        for (entry in entries.split(',')) {
            val pair = entry.split(':')
            if (pair.size != 2) return null
            val at = pair[0].toLongOrNull() ?: return null
            val kind = pair[1].toIntOrNull() ?: return null
            times += at
            kinds += kind
        }
    }
    return WearReminderPlan.fromPayload(
        version = version,
        enabled = enabled,
        language = language,
        sample = sample,
        times = times.toLongArray(),
        kinds = kinds,
    )
}

private fun String.flagOrNull(): Boolean? =
    when (this) {
        "1" -> true
        "0" -> false
        else -> null
    }

internal fun encodeWearSnoozeState(state: WearSnoozeState): String = buildString {
    append(1)
    append('|')
    state.notices.forEachIndexed { index, notice ->
        if (index > 0) append(';')
        append(notice.reminder.at)
        append(':')
        append(notice.reminder.kind.code)
        append(':')
        append(notice.planTimestamp)
        append(':')
        append(notice.postedAt)
    }
    append('|')
    state.pending.forEachIndexed { index, record ->
        if (index > 0) append(';')
        append(record.reminder.at)
        append(':')
        append(record.reminder.kind.code)
        append(':')
        append(record.planTimestamp)
        append(':')
        append(record.dueAt)
    }
}

internal fun decodeWearSnoozeState(raw: String?): WearSnoozeState {
    if (raw.isNullOrEmpty()) return WearSnoozeState.EMPTY
    val parts = raw.split('|')
    if (parts.size != 3 || parts[0] != "1") return WearSnoozeState.EMPTY
    val noticeEntries = parseSnoozeEntries(parts[1]) ?: return WearSnoozeState.EMPTY
    val pendingEntries = parseSnoozeEntries(parts[2]) ?: return WearSnoozeState.EMPTY
    if (noticeEntries.size > WEAR_SNOOZE_LIMIT || pendingEntries.size > WEAR_SNOOZE_LIMIT) {
        return WearSnoozeState.EMPTY
    }
    val notices = ArrayList<WearSnoozeNotice>(noticeEntries.size)
    for ((at, kind, planTimestamp, fourth) in noticeEntries) {
        if (planTimestamp <= 0L) return WearSnoozeState.EMPTY
        notices += WearSnoozeNotice(WearReminder(at, kind), planTimestamp, fourth)
    }
    if (
        notices.any { !WearSnoozePolicy.isTimely(it.reminder, it.postedAt) } ||
            notices.map { it.reminder to it.planTimestamp }.toSet().size != notices.size
    ) {
        return WearSnoozeState.EMPTY
    }
    val pending = ArrayList<WearSnoozeRecord>(pendingEntries.size)
    for ((at, kind, planTimestamp, fourth) in pendingEntries) {
        if (planTimestamp <= 0L || fourth <= 0L) return WearSnoozeState.EMPTY
        pending += WearSnoozeRecord(WearReminder(at, kind), planTimestamp, fourth)
    }
    if (
        pending.map { Triple(it.reminder, it.planTimestamp, it.dueAt) }.toSet().size != pending.size
    ) {
        return WearSnoozeState.EMPTY
    }
    return WearSnoozeState(notices, pending)
}

private data class ParsedSnoozeEntry(
    val at: Long,
    val kind: WearReminderKind,
    val planTimestamp: Long,
    val fourth: Long,
)

private fun parseSnoozeEntries(raw: String): List<ParsedSnoozeEntry>? {
    if (raw.isEmpty()) return emptyList()
    val entries = raw.split(';')
    if (entries.size > WEAR_SNOOZE_LIMIT) return null
    val parsed = ArrayList<ParsedSnoozeEntry>(entries.size)
    for (entry in entries) {
        val fields = entry.split(':')
        if (fields.size != 4) return null
        val at = fields[0].toLongOrNull() ?: return null
        if (at <= 0L) return null
        val kind = fields[1].toIntOrNull()?.let { WearReminderKind.fromCode(it) } ?: return null
        val planTimestamp = fields[2].toLongOrNull() ?: return null
        val fourth = fields[3].toLongOrNull() ?: return null
        if (fourth <= 0L) return null
        parsed += ParsedSnoozeEntry(at, kind, planTimestamp, fourth)
    }
    return parsed
}

internal object WearReminderText {
    fun snoozeAction(language: WearLanguage): String =
        when (language) {
            WearLanguage.FA -> "۵ دقیقه تعویق"
            WearLanguage.EN -> "Snooze 5 min"
            WearLanguage.TR -> "5 dk ertele"
        }

    fun snoozedLabel(language: WearLanguage): String =
        when (language) {
            WearLanguage.FA -> "تعویق‌شده"
            WearLanguage.EN -> "Snoozed"
            WearLanguage.TR -> "Ertelendi"
        }

    fun title(
        language: WearLanguage,
        kind: WearReminderKind,
        sample: Boolean,
        snoozed: Boolean = false,
    ): String {
        val base =
            when (language) {
                WearLanguage.FA ->
                    when (kind) {
                        WearReminderKind.SOON -> "خاموشی زمان‌بندی‌شده به‌زودی"
                        WearReminderKind.START -> "آغاز خاموشی زمان‌بندی‌شده"
                        WearReminderKind.END -> "پایان پنجرهٔ خاموشی"
                        WearReminderKind.BRIEFING -> "خاموشی‌های زمان‌بندی‌شدهٔ فردا"
                    }
                WearLanguage.EN ->
                    when (kind) {
                        WearReminderKind.SOON -> "Scheduled outage soon"
                        WearReminderKind.START -> "Scheduled outage starting"
                        WearReminderKind.END -> "Scheduled window ended"
                        WearReminderKind.BRIEFING -> "Scheduled outages tomorrow"
                    }
                WearLanguage.TR ->
                    when (kind) {
                        WearReminderKind.SOON -> "Planlı kesinti yaklaşıyor"
                        WearReminderKind.START -> "Planlı kesinti başlıyor"
                        WearReminderKind.END -> "Planlanan aralık sona erdi"
                        WearReminderKind.BRIEFING -> "Yarının planlı kesintileri"
                    }
            }
        val marked = if (snoozed) "${snoozedLabel(language)} · $base" else base
        if (!sample) return marked
        val prefix =
            when (language) {
                WearLanguage.FA -> "دادهٔ نمونه"
                WearLanguage.EN -> "Sample data"
                WearLanguage.TR -> "Örnek veri"
            }
        return "$prefix · $marked"
    }

    fun body(
        language: WearLanguage,
        kind: WearReminderKind,
        snoozed: Boolean = false,
    ): String {
        val base =
            when (language) {
                WearLanguage.FA ->
                    when (kind) {
                        WearReminderKind.SOON -> "پنجرهٔ خاموشی برنامه‌ریزی‌شده نزدیک است."
                        WearReminderKind.START -> "پنجرهٔ خاموشی برنامه‌ریزی‌شده اکنون آغاز می‌شود."
                        WearReminderKind.END -> "نشانهٔ بازگشت واقعی برق نیست."
                        WearReminderKind.BRIEFING -> "برای جزئیات، آذرخش را در گوشی باز کنید."
                    }
                WearLanguage.EN ->
                    when (kind) {
                        WearReminderKind.SOON -> "A planned outage window is coming up."
                        WearReminderKind.START -> "A planned outage window is starting now."
                        WearReminderKind.END -> "Not proof power is restored."
                        WearReminderKind.BRIEFING -> "Open Azarakhsh on your phone for details."
                    }
                WearLanguage.TR ->
                    when (kind) {
                        WearReminderKind.SOON -> "Planlı kesinti aralığı yaklaşıyor."
                        WearReminderKind.START -> "Planlı kesinti aralığı şimdi başlıyor."
                        WearReminderKind.END -> "Elektriğin geldiğinin kanıtı değil."
                        WearReminderKind.BRIEFING ->
                            "Ayrıntılar için telefonunuzda Azarakhsh'ı açın."
                    }
            }
        return if (snoozed) "${snoozedLabel(language)} · $base" else base
    }
}
