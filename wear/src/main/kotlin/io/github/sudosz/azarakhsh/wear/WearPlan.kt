package io.github.sudosz.azarakhsh.wear

internal const val WEAR_DATA_PATH = "/azarakhsh/summary"
internal const val WEAR_SUMMARY_LIMIT = 256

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

internal object WearReminderText {
    fun title(language: WearLanguage, kind: WearReminderKind, sample: Boolean): String {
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
        if (!sample) return base
        val prefix =
            when (language) {
                WearLanguage.FA -> "دادهٔ نمونه"
                WearLanguage.EN -> "Sample data"
                WearLanguage.TR -> "Örnek veri"
            }
        return "$prefix · $base"
    }

    fun body(language: WearLanguage, kind: WearReminderKind): String =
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
                    WearReminderKind.BRIEFING -> "Ayrıntılar için telefonunuzda Azarakhsh'ı açın."
                }
        }
}
