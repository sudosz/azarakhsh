package io.github.sudosz.azarakhsh

import kotlinx.serialization.Serializable

/** Maximum private ready acknowledgements kept locally. */
internal const val READY_ACK_LIMIT = 16

/** Escalation is only valid within the same five-minute window as the Tasker event. */
internal const val ESCALATION_MAX_LATENESS_MS = 5 * 60_000L

/** Immutable local acknowledgement for one home and one scheduled window. */
@Serializable
data class ReadyAck(
    val billId: String,
    val start: Long,
    val end: Long,
    val recordedAt: Long,
)

/** Shown home/window identity passed back when the user acknowledges readiness. */
data class EscalationWindow(
    val placeIndex: Int,
    val billId: String,
    val start: Long,
    val end: Long,
    val finalAt: Long,
    val reminderId: String,
)

internal enum class EscalationOutcome {
    NONE,
    ACKNOWLEDGED,
    ESCALATE,
}

internal data class EscalationDecision(
    val outcome: EscalationOutcome,
    val ack: ReadyAck? = null,
)

internal fun Household.withFinalEscalation(index: Int, enabled: Boolean): Household {
    if (index !in places.indices) return this
    val place = places[index]
    val nextAlarm = enabled && place.finalEscalation && place.finalAlarm
    if (place.finalEscalation == enabled && place.finalAlarm == nextAlarm) return this
    if (enabled && (demo || offline || place.account == null || place.useManual)) return this
    return copy(
        places =
            places.mapIndexed { i, p ->
                if (i == index) {
                    p.copy(finalEscalation = enabled, finalAlarm = nextAlarm)
                } else {
                    p
                }
            },
    )
}

/** Optional bounded insistent alert only for an already opted-in final escalation. */
internal fun Household.withFinalAlarm(index: Int, enabled: Boolean): Household {
    if (index !in places.indices) return this
    val place = places[index]
    if (enabled) {
        if (
            !place.finalEscalation ||
                place.useManual ||
                demo ||
                offline ||
                place.account == null ||
                place.finalAlarm
        ) {
            return this
        }
    } else if (!place.finalAlarm) {
        return this
    }
    return copy(
        places =
            places.mapIndexed { i, p ->
                if (i == index) p.copy(finalAlarm = enabled) else p
            },
    )
}

/**
 * Final planned positive-lead reminder for the window [start, end): the smallest positive offset,
 * with duplicate schedule entries collapsed to the lexicographically first outage id.
 */
internal fun Place.finalPositiveLeadReminder(start: Long, end: Long): Reminder? {
    val planned =
        plan(feed, Long.MIN_VALUE, offsets).filter {
            it.kind == ReminderKind.START &&
                it.minutes > 0 &&
                it.outage.start == start &&
                it.outage.end == end
        }
    val finalMinutes = planned.minOfOrNull { it.minutes } ?: return null
    return planned
        .filter { it.minutes == finalMinutes }
        .minWithOrNull(compareBy<Reminder> { it.outage.id }.thenBy { it.id })
}

private fun Household.escalationPlace(index: Int, now: Long): Place? {
    if (demo || offline || !notify) return null
    val place = places.getOrNull(index) ?: return null
    if (place.account == null || place.useManual || !place.finalEscalation || place.issue != null) {
        return null
    }
    if (place.feed.stale(now) || !place.reminderAllowed(now)) return null
    return place
}

/**
 * Next eligible upcoming window whose final positive-lead reminder is still in the future, so an
 * earlier "I'm ready" acknowledgement can refer to it explicitly.
 */
internal fun Household.pendingEscalationWindow(index: Int, now: Long): EscalationWindow? {
    val place = escalationPlace(index, now) ?: return null
    val billId = place.billId ?: place.account?.bill ?: return null
    val reminder =
        place
            .scheduledReminders(now)
            .asSequence()
            .filter {
                it.kind == ReminderKind.START &&
                    it.minutes > 0 &&
                    it.at > now &&
                    it.outage.start > now
            }
            .firstOrNull { candidate ->
                val final =
                    place.finalPositiveLeadReminder(candidate.outage.start, candidate.outage.end)
                final != null && final.id == candidate.id && final.at == candidate.at
            } ?: return null
    return EscalationWindow(
        placeIndex = index,
        billId = billId,
        start = reminder.outage.start,
        end = reminder.outage.end,
        finalAt = reminder.at,
        reminderId = reminder.id,
    )
}

/** Finds a valid earlier acknowledgement for [window], bound to its current home and window. */
internal fun Household.matchingReadyAck(
    window: EscalationWindow,
    acks: List<ReadyAck>,
): ReadyAck? {
    val place = places.getOrNull(window.placeIndex) ?: return null
    if (place.useManual) return null
    val account = place.account ?: return null
    if (!place.finalEscalation) return null
    val billId = place.billId ?: account.bill
    if (billId != window.billId) return null
    return acks.firstOrNull { ack ->
        ack.billId == window.billId &&
            ack.start == window.start &&
            ack.end == window.end &&
            ack.recordedAt < window.finalAt
    }
}

/**
 * Production eligibility for a final-reminder escalation. Only a posted, sorted-source, normal
 * scheduled pre-start reminder in a fresh opted-in connected home can escalate, and only when it is
 * the final positive-lead reminder for its window. Alert text is never consulted.
 */
internal fun Household.escalationDecision(
    alert: Alert,
    now: Long,
    source: TaskerPostSource,
    acks: List<ReadyAck>,
): EscalationDecision {
    if (source != TaskerPostSource.SCHEDULED_REMINDER) {
        return EscalationDecision(EscalationOutcome.NONE)
    }
    if (now < alert.at) return EscalationDecision(EscalationOutcome.NONE)
    if (now - alert.at >= ESCALATION_MAX_LATENESS_MS) {
        return EscalationDecision(EscalationOutcome.NONE)
    }
    val index =
        alert.id.substringBefore('-').toIntOrNull()
            ?: return EscalationDecision(EscalationOutcome.NONE)
    val place = escalationPlace(index, now) ?: return EscalationDecision(EscalationOutcome.NONE)
    val reminder =
        place.scheduledReminders(alert.at).firstOrNull {
            it.at == alert.at && "$index-${it.id}" == alert.id
        } ?: return EscalationDecision(EscalationOutcome.NONE)
    if (reminder.kind != ReminderKind.START || reminder.minutes <= 0) {
        return EscalationDecision(EscalationOutcome.NONE)
    }
    if (now >= reminder.outage.start) return EscalationDecision(EscalationOutcome.NONE)
    val final =
        place.finalPositiveLeadReminder(reminder.outage.start, reminder.outage.end)
            ?: return EscalationDecision(EscalationOutcome.NONE)
    if (final.id != reminder.id || final.at != reminder.at) {
        return EscalationDecision(EscalationOutcome.NONE)
    }
    val billId =
        place.billId ?: place.account?.bill ?: return EscalationDecision(EscalationOutcome.NONE)
    val window =
        EscalationWindow(
            placeIndex = index,
            billId = billId,
            start = reminder.outage.start,
            end = reminder.outage.end,
            finalAt = final.at,
            reminderId = final.id,
        )
    val ack = matchingReadyAck(window, acks)
    return if (ack != null) {
        EscalationDecision(EscalationOutcome.ACKNOWLEDGED, ack)
    } else {
        EscalationDecision(EscalationOutcome.ESCALATE)
    }
}

/**
 * Only an unacknowledged normal-style final reminder may use the dedicated channel, and only when
 * both the ordinary channel and the selected final channel are known to be audible.
 */
internal fun canUseFinalReminderChannel(
    decision: EscalationDecision,
    style: ReminderStyle,
    baseChannelAudible: Boolean,
    finalChannelAudible: Boolean,
): Boolean =
    decision.outcome == EscalationOutcome.ESCALATE &&
        style == ReminderStyle.NORMAL &&
        baseChannelAudible &&
        finalChannelAudible

internal const val FINAL_ALARM_MAX_TIMEOUT_MS = 60_000L

/** Bounded platform timeout for the optional final alarm: at most 60s and never past start. */
internal fun finalAlarmWindowTimeoutMs(now: Long, outageStart: Long): Long? {
    if (now >= outageStart) return null
    val remaining = outageStart - now
    if (remaining <= 0L) return null
    return minOf(FINAL_ALARM_MAX_TIMEOUT_MS, remaining)
}

/** True only when the platform actually kept a bounded timeout in 1..[requestedMs]. */
internal fun finalAlarmTimeoutVerified(requestedMs: Long?, appliedMs: Long): Boolean =
    requestedMs != null &&
        requestedMs in 1..FINAL_ALARM_MAX_TIMEOUT_MS &&
        appliedMs in 1..FINAL_ALARM_MAX_TIMEOUT_MS &&
        appliedMs <= requestedMs

/**
 * Returns the notification timeout only for an explicit per-home opt-in on an eligible final
 * escalation, supported API, audible normal channels, a DND-allowed moment and no countdown timer
 * that owns the notification timeout. Otherwise returns null so the existing escalation path is
 * kept without FLAG_INSISTENT.
 */
internal fun Household.finalAlarmTimeoutMs(
    alert: Alert,
    now: Long,
    source: TaskerPostSource,
    style: ReminderStyle,
    decision: EscalationDecision,
    platformSupportsTimeout: Boolean,
    baseChannelAudible: Boolean,
    finalChannelAudible: Boolean,
    dndAllowsAlarm: Boolean,
): Long? {
    if (!platformSupportsTimeout || !dndAllowsAlarm) return null
    if (source != TaskerPostSource.SCHEDULED_REMINDER) return null
    if (now < alert.at || now - alert.at >= ESCALATION_MAX_LATENESS_MS) return null
    if (!canUseFinalReminderChannel(decision, style, baseChannelAudible, finalChannelAudible)) {
        return null
    }
    val index = alert.id.substringBefore('-').toIntOrNull() ?: return null
    val place = escalationPlace(index, now) ?: return null
    if (!place.finalAlarm) return null
    if (countdownTarget(alert, now) != null) return null
    val reminder =
        place.scheduledReminders(alert.at).firstOrNull {
            it.at == alert.at && "$index-${it.id}" == alert.id
        } ?: return null
    if (reminder.kind != ReminderKind.START || reminder.minutes <= 0) return null
    val final =
        place.finalPositiveLeadReminder(reminder.outage.start, reminder.outage.end) ?: return null
    if (final.id != reminder.id || final.at != reminder.at) return null
    return finalAlarmWindowTimeoutMs(now, reminder.outage.start)
}

/**
 * Checks whether an already-posted bounded final alarm notification may stay active at [now].
 * Returns false on missing/corrupt state, changed home count, opt-out, style/countdown/channel/DND
 * changes, ready acknowledgement, staleness, quiet hours, pause, expiry or lateness cutoff.
 */
internal fun Household?.finalAlarmStillValid(
    alertId: String?,
    alertAt: Long,
    postedPlaceCount: Int,
    now: Long,
    acks: List<ReadyAck>,
    platformSupportsTimeout: Boolean,
    baseChannelAudible: Boolean,
    finalChannelAudible: Boolean,
    dndAllowsAlarm: Boolean,
): Boolean {
    if (this == null || alertId.isNullOrBlank() || alertAt == Long.MIN_VALUE) return false
    if (postedPlaceCount <= 0 || places.size != postedPlaceCount) return false
    val alert = Alert(alertId, alertAt, "", "")
    val style = reminderStyleForAlert(alertId)
    val decision = escalationDecision(alert, now, TaskerPostSource.SCHEDULED_REMINDER, acks)
    return finalAlarmTimeoutMs(
        alert = alert,
        now = now,
        source = TaskerPostSource.SCHEDULED_REMINDER,
        style = style,
        decision = decision,
        platformSupportsTimeout = platformSupportsTimeout,
        baseChannelAudible = baseChannelAudible,
        finalChannelAudible = finalChannelAudible,
        dndAllowsAlarm = dndAllowsAlarm,
    ) != null
}

/**
 * An audible channel must be known, non-blocked, at least default importance (3..5) and have a
 * non-null sound. Low/min importance, null sound, blocked, absent or unknown settings are rejected.
 */
internal fun notificationChannelAudible(importance: Int?, hasSound: Boolean?): Boolean =
    importance != null && importance in 3..5 && hasSound == true

private fun ReadyAck.isBoundedAt(now: Long): Boolean =
    billId.isNotBlank() && start < end && start > now && recordedAt <= now && recordedAt < start

private fun Household.ackMatchesCurrent(ack: ReadyAck): Boolean = places.any { place ->
    val account = place.account ?: return@any false
    val billId = place.billId ?: account.bill
    if (billId != ack.billId || !place.finalEscalation) return@any false
    val final = place.finalPositiveLeadReminder(ack.start, ack.end) ?: return@any false
    place.reminderAllowed(final.at) && ack.recordedAt < final.at
}

/**
 * Drops obsolete, malformed or retargeted acknowledgements and keeps at most [READY_ACK_LIMIT].
 * Records whose home was removed, disconnected, opted out, or whose window/reminder is gone or
 * already started are not retained.
 */
internal fun Household.prunedReadyAcks(acks: List<ReadyAck>, now: Long): List<ReadyAck> =
    acks
        .asSequence()
        .filter { it.isBoundedAt(now) && ackMatchesCurrent(it) }
        .sortedWith(
            compareBy<ReadyAck> { it.recordedAt }
                .thenBy { it.billId }
                .thenBy { it.start }
                .thenBy { it.end },
        )
        .distinctBy { Triple(it.billId, it.start, it.end) }
        .toList()
        .takeLast(READY_ACK_LIMIT)

/** True only when [shown] still exactly matches the saved home, window and final reminder. */
internal fun Household.matchesShownEscalationWindow(
    index: Int,
    shown: EscalationWindow,
    now: Long,
): Boolean = shown.placeIndex == index && pendingEscalationWindow(index, now) == shown

/**
 * Records one immutable earlier acknowledgement for the eligible pending window of [index]. Returns
 * null when no such window exists or when [expected] no longer matches the saved home, window,
 * final reminder and time at click; otherwise returns the pruned updated list, leaving an existing
 * equivalent acknowledgement untouched.
 */
internal fun Household.recordReadyAck(
    index: Int,
    expected: EscalationWindow,
    acks: List<ReadyAck>,
    now: Long,
): List<ReadyAck>? {
    if (!matchesShownEscalationWindow(index, expected, now)) return null
    val kept = prunedReadyAcks(acks, now)
    if (matchingReadyAck(expected, kept) != null) return kept
    val candidate = ReadyAck(expected.billId, expected.start, expected.end, now)
    return prunedReadyAcks(kept + candidate, now)
}

/** Convenience for callers that just resolved the pending window from the same state. */
internal fun Household.recordReadyAck(
    index: Int,
    acks: List<ReadyAck>,
    now: Long,
): List<ReadyAck>? {
    val window = pendingEscalationWindow(index, now) ?: return null
    return recordReadyAck(index, window, acks, now)
}

/**
 * Removes an acknowledgement consumed by its final reminder delivery, then prunes obsolete records.
 * Removing the exact record makes a replayed acknowledgement inactive even before its window ends.
 */
internal fun Household.reconcileReadyAcks(
    acks: List<ReadyAck>,
    now: Long,
    consumed: ReadyAck? = null,
): List<ReadyAck> {
    val remaining = if (consumed == null) acks else acks.filterNot { it == consumed }
    return prunedReadyAcks(remaining, now)
}

internal val Words.finalEscalationTitle
    get() =
        choose(
            "افزایش یادآوری نهایی",
            "Final reminder escalation",
            "Son hatırlatıcı yükseltmesi",
        )

internal val Words.finalEscalationNote
    get() =
        choose(
            "برای خانه‌های متصل Android 8 به بالا، به‌صورت پیش‌فرض خاموش. آخرین یادآوری با زمان پیش‌آگاهی مثبت پیش از شروع زمان‌بندی‌شده می‌تواند از کانال شنیداری جداگانه استفاده کند. تنظیمات کانال و حالت مزاحم‌نشو رعایت می‌شود؛ کانال‌های بی‌صدا، لرزشی یا مسدود هرگز ارتقا نمی‌یابند. فقط یک اعلان: بدون تمام‌صفحه یا تکرار، و بدون مجوز تازه.",
            "For connected Android 8+ homes, off by default. The last reminder with a positive lead time before a scheduled start can use a separate audible channel. Channel settings and Do Not Disturb are respected; silent, vibrate, and blocked channels are never upgraded. One notification only: no full-screen or looping, and no extra permission.",
            "Bağlı Android 8+ evleri için varsayılan olarak kapalıdır. Planlı başlangıçtan önce pozitif ön süreli son hatırlatıcı ayrı bir sesli kanal kullanabilir. Kanal ayarlarına ve Rahatsız Etmeyin'e uyulur; sessiz, titreşimli veya engelli kanallar asla yükseltilmez. Tek bildirim: tam ekran veya döngü yok, yeni izin yok.",
        )

internal val Words.readyAction
    get() = choose("آماده‌ام", "I’m ready", "Hazırım")

internal val Words.readyNextWindow
    get() = choose("پنجرهٔ بعدی · {0}", "Next window · {0}", "Sonraki aralık · {0}")

internal val Words.readyAcknowledged
    get() =
        choose(
            "آماده‌بودن برای این پنجره ثبت شد؛ افزایش متوقف شد. یادآوری‌های عادی همچنان می‌رسند.",
            "Ready recorded for this window; escalation is suppressed. Ordinary reminders still arrive.",
            "Bu aralık için hazır kaydedildi; yükseltme durduruldu. Normal hatırlatıcılar yine gelir.",
        )

internal val Words.readyNone
    get() =
        choose(
            "یادآوری نهایی واجد شرایطی برای تأیید آمادگی وجود ندارد.",
            "No eligible upcoming final reminder to acknowledge.",
            "Onaylanacak uygun yaklaşan son hatırlatıcı yok.",
        )

internal val Words.readyFailure
    get() =
        choose(
            "ثبت آماده‌بودن برای این یادآوری انجام نشد. ممکن است تغییر کرده باشد؛ یادآوری‌ها را تازه‌سازی یا دوباره باز کنید و دوباره تلاش کنید.",
            "Could not record readiness for this reminder. It may have changed; refresh or reopen Reminders and try again.",
            "Bu hatırlatıcı için hazır bilgisi kaydedilemedi. Değişmiş olabilir; Hatırlatıcıları yenileyin veya yeniden açıp tekrar deneyin.",
        )

internal val Words.finalAlarmTitle
    get() = choose("زنگ محدود افزایش نهایی", "Bounded final alarm", "Sınırlı son alarm")

internal val Words.finalAlarmStopAction
    get() = choose("توقف زنگ", "Stop alarm", "Alarmı durdur")

internal val Words.finalAlarmCountdownConflict
    get() =
        choose(
            "«شمارش معکوس تا شروع» روشن است؛ تا زمانی که روشن باشد، زنگ محدود غیرفعال می‌ماند و فقط اعلان عادی افزایش نهایی ارسال می‌شود.",
            "Countdown to start is on; while it is enabled, the bounded alarm stays inactive and only the ordinary final escalation notification is sent.",
            "Başlangıca geri sayım açık; açık olduğu sürece sınırlı alarm devre dışı kalır ve yalnızca olağan son yükseltme bildirimi gönderilir.",
        )

internal val Words.finalAlarmNote
    get() =
        choose(
            "به‌صورت پیش‌فرض خاموش. فقط برای افزایش نهایی واجد شرایط، صدای اعلان را تا ۶۰ ثانیه (یا تا شروع خاموشی زمان‌بندی‌شده) تکرار می‌کند و تنظیمات کانال و حالت مزاحم‌نشو را رعایت می‌کند. کانال بی‌صدا، لرزشی، مسدود یا نامعتبر، یا روشن‌بودن شمارش معکوس تا شروع، همان اعلان عادی را نگه می‌دارد. فقط یک اعلان؛ بدون تمام‌صفحه، سرویس پس‌زمینه یا مجوز تازه. پس از پایان زمان، با بستن اعلان، دکمهٔ «توقف زنگ»، یا زدن «آماده‌ام» پیش از رسیدن یادآوری متوقف می‌شود.",
            "Off by default. Repeats the final escalation sound for up to 60 seconds (or until the scheduled outage starts), respecting channel settings and Do Not Disturb. Silent, vibrate, blocked or unavailable channels, or an active countdown to start, keep the ordinary notification. One notification only; no full-screen, background service or new permission. Stops after timeout, when dismissed, with Stop alarm, or if you tap I’m ready before it arrives.",
            "Varsayılan olarak kapalıdır. Yalnızca uygun son yükseltmede bildirim sesini en fazla 60 saniye (veya planlı kesinti başlayana kadar) tekrarlar; kanal ayarlarına ve Rahatsız Etmeyin'e uyulur. Sessiz, titreşimli, engelli veya kullanılamayan kanallar ya da açık olan başlangıca geri sayım, olağan bildirimi korur. Tek bildirim; tam ekran, arka plan hizmeti veya yeni izin yok. Süre dolduğunda, bildirim kapatıldığında, Alarmı durdur ile veya gelmeden önce Hazırım seçildiğinde durur.",
        )

internal val Words.finalEscalationLimits
    get() =
        choose(
            "«آماده‌ام» فقط افزایش همان پنجره را متوقف می‌کند؛ یادآوری‌های عادی همچنان می‌رسند و پنجره‌ها یا خانه‌های دیگر تحت تأثیر نیستند. تنظیمات دستگاه یا حالت مزاحم‌نشو ممکن است اعلان را بی‌صدا یا با تأخیر کند؛ نشانهٔ نمایش نیست.",
            "“I’m ready” suppresses only escalation for that one window; ordinary reminders still arrive, and other windows or homes are unaffected. Device settings or Do Not Disturb may still silence or delay alerts; not proof of display.",
            "“Hazırım” yalnızca o aralığın yükseltmesini durdurur; normal hatırlatıcılar yine gelir, diğer aralıklar ve evler etkilenmez. Cihaz ayarları veya Rahatsız Etmeyin bildirimi yine sessize alabilir ya da geciktirebilir; gösterildiğinin kanıtı değildir.",
        )
