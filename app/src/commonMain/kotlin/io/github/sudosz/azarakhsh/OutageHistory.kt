package io.github.sudosz.azarakhsh

import kotlinx.serialization.Serializable

/** Maximum number of private reports kept per home. */
internal const val OUTAGE_HISTORY_LIMIT = 50

/** How long after a scheduled window ends the user may record or correct an observation. */
internal const val OUTAGE_HISTORY_GRACE_MS = 24 * 3_600_000L

/** Minimal user-observed result; never derived from a schedule or any sensor. */
@Serializable
internal enum class ObservedOutageStatus {
    OUTAGE,
    NO_OUTAGE,
}

/** Bounded private record containing only the window/report timestamps and the observed status. */
@Serializable
internal data class OutageHistoryEntry(
    val start: Long,
    val end: Long,
    val status: ObservedOutageStatus,
    val recordedAt: Long,
)

/**
 * A scheduled window is reportable only while ongoing or for a bounded grace period after it ends.
 * The window is half-open [start, end), matching the schedule model.
 */
internal fun Outage.isReportableAt(now: Long): Boolean {
    if (!hasValidWindow()) return false
    if (formatIcsUtc(start) == null || formatIcsUtc(end) == null) return false
    if (now < start) return false
    if (now < end) return true
    if (end > Long.MAX_VALUE - OUTAGE_HISTORY_GRACE_MS) return false
    return now < end + OUTAGE_HISTORY_GRACE_MS
}

/**
 * Scheduled windows from the current schedule that are ongoing or recently completed at [now],
 * deduplicated by time range. Provider outage ids are only used to sort duplicate entries and are
 * never copied into history records.
 */
internal fun Place.reportableOutageWindows(now: Long): List<Outage> {
    if (useManual) return emptyList()
    val schedule = feed.schedule ?: return emptyList()
    if (!schedule.isValid()) return emptyList()
    return schedule.outages
        .asSequence()
        .filter { it.isReportableAt(now) }
        .sortedWith(compareBy<Outage> { it.start }.thenBy { it.end }.thenBy { it.id })
        .distinctBy { it.start to it.end }
        .toList()
}

internal fun Household.withOutageHistoryEnabled(index: Int, enabled: Boolean): Household {
    if (index !in places.indices) return this
    val place = places[index]
    if (!enabled) {
        if (!place.historyEnabled && place.history.isEmpty() && !place.chargingLossClue) return this
        return copy(
            places =
                places.mapIndexed { i, p ->
                    if (i == index) {
                        p.copy(
                            historyEnabled = false,
                            history = emptyList(),
                            chargingLossClue = false,
                        )
                    } else {
                        p
                    }
                },
        )
    }
    if (demo || offline || place.useManual || place.account == null || place.historyEnabled) {
        return this
    }
    return copy(
        places =
            places.mapIndexed { i, p ->
                if (i == index) {
                    p.copy(
                        historyEnabled = true,
                        history = emptyList(),
                        chargingLossClue = false,
                    )
                } else {
                    p
                }
            },
    )
}

/** Separate per-home opt-in for the local charging-loss clue; requires history enabled. */
internal fun Household.withChargingLossClue(index: Int, enabled: Boolean): Household {
    if (index !in places.indices) return this
    val place = places[index]
    if (!enabled) {
        if (!place.chargingLossClue) return this
        return copy(
            places =
                places.mapIndexed { i, p ->
                    if (i == index) p.copy(chargingLossClue = false) else p
                },
        )
    }
    if (
        demo ||
            offline ||
            place.useManual ||
            place.account == null ||
            !place.historyEnabled ||
            place.chargingLossClue
    ) {
        return this
    }
    return copy(
        places =
            places.mapIndexed { i, p ->
                if (i == index) p.copy(chargingLossClue = true) else p
            },
    )
}

/** True when turning history off for [index] would delete saved reports and must be confirmed. */
internal fun Household.outageHistoryDisableNeedsConfirmation(
    index: Int,
    enabled: Boolean,
): Boolean {
    if (enabled) return false
    val place = places.getOrNull(index) ?: return false
    return place.historyEnabled && place.history.isNotEmpty()
}

/** Clears saved reports for one home while leaving the explicit opt-in state unchanged. */
internal fun Household.clearOutageHistory(index: Int): Household {
    if (index !in places.indices) return this
    if (places[index].history.isEmpty()) return this
    return copy(
        places =
            places.mapIndexed { i, p ->
                if (i == index) p.copy(history = emptyList()) else p
            },
    )
}

/**
 * Records or corrects a user observation for one currently reportable scheduled window. Rejects
 * disabled, disconnected, demo, offline, invalid or no-longer-reportable selections without
 * changing state. The history list is sorted and capped at [OUTAGE_HISTORY_LIMIT] entries.
 */
internal fun Household.recordObservedOutage(
    index: Int,
    start: Long,
    end: Long,
    status: ObservedOutageStatus,
    now: Long,
): Household {
    if (index !in places.indices || demo || offline) return this
    val place = places[index]
    if (!place.historyEnabled || place.account == null || place.useManual) return this
    if (place.reportableOutageWindows(now).none { it.start == start && it.end == end }) return this
    val entry = OutageHistoryEntry(start, end, status, now)
    val updated =
        (place.history.filterNot { it.start == start && it.end == end } + entry)
            .sortedWith(compareBy<OutageHistoryEntry> { it.start }.thenBy { it.end })
            .takeLast(OUTAGE_HISTORY_LIMIT)
    if (updated == place.history) return this
    return copy(
        places =
            places.mapIndexed { i, p ->
                if (i == index) p.copy(history = updated) else p
            },
    )
}

/** Deletes one saved report at any time, independent of the current schedule or grace period. */
internal fun Household.deleteObservedOutage(index: Int, start: Long, end: Long): Household {
    if (index !in places.indices) return this
    val place = places[index]
    if (place.history.none { it.start == start && it.end == end }) return this
    return copy(
        places =
            places.mapIndexed { i, p ->
                if (i == index) {
                    p.copy(history = p.history.filterNot { it.start == start && it.end == end })
                } else {
                    p
                }
            },
    )
}

internal fun Words.outageHistoryStatus(status: ObservedOutageStatus): String =
    when (status) {
        ObservedOutageStatus.OUTAGE -> outageHistoryOutage
        ObservedOutageStatus.NO_OUTAGE -> outageHistoryNoOutage
    }

internal val Words.outageHistoryTitle
    get() =
        choose(
            "سابقهٔ خاموشی · {0}",
            "Outage history · {0}",
            "Kesinti geçmişi · {0}",
        )

internal val Words.outageHistoryNote
    get() =
        choose(
            "فقط گزارش‌های خودتان؛ برنامه هرگز برق را تشخیص نمی‌دهد. فقط به‌صورت خصوصی روی این دستگاه ذخیره می‌شود؛ با خاموش‌کردن، پاک‌کردن، قطع اتصال یا انقضای نشست حذف می‌شود. هرگز به Wear، اشتراک‌گذاری یا تلگرام فرستاده نمی‌شود.",
            "Only your own reports; the schedule never detects power. Stored privately on this device; turning off, clearing, disconnecting, or session expiry deletes them. Never sent to Wear, sharing, or Telegram.",
            "Yalnızca kendi bildirimleriniz; program elektriği asla algılamaz. Bu cihazda özel olarak saklanır; kapatmak, temizlemek, bağlantıyı kesmek veya oturum süresinin dolması bunları siler. Wear'a, paylaşıma veya Telegram'a asla gönderilmez.",
        )

internal val Words.outageHistoryEnable
    get() =
        choose(
            "فعال‌کردن گزارش‌ها برای این خانه",
            "Enable reports for this home",
            "Bu ev için bildirimleri etkinleştir",
        )

internal val Words.outageHistoryWindows
    get() =
        choose(
            "پنجره‌های در جریان یا تازه پایان‌یافته",
            "Ongoing or recently completed windows",
            "Devam eden veya yeni biten aralıklar",
        )

internal val Words.outageHistoryNone
    get() =
        choose(
            "اکنون پنجرهٔ زمان‌بندی‌شدهٔ در جریان یا تازه پایان‌یافته‌ای برای گزارش نیست.",
            "No ongoing or recently completed scheduled windows to report right now.",
            "Şu anda bildirilecek devam eden veya yeni biten planlı aralık yok.",
        )

internal val Words.outageHistoryOutage
    get() = choose("برق قطع شد", "Power went out", "Elektrik kesildi")

internal val Words.outageHistoryNoOutage
    get() = choose("برق قطع نشد", "Power stayed on", "Elektrik kesilmedi")

internal val Words.outageHistoryReported
    get() = choose("ثبت‌شده: {0}", "Reported: {0}", "Bildirildi: {0}")

internal val Words.outageHistorySaved
    get() = choose("گزارش‌های ذخیره‌شده", "Saved reports", "Kayıtlı bildirimler")

internal val Words.outageHistoryClear
    get() = choose("پاک‌کردن سابقه", "Clear history", "Geçmişi temizle")

internal val Words.outageHistoryDisableTitle
    get() =
        choose(
            "خاموش‌کردن و حذف گزارش‌ها؟",
            "Turn off and delete reports?",
            "Kapatılsın ve bildirimler silinsin mi?",
        )

internal val Words.outageHistoryDisableText
    get() =
        choose(
            "با خاموش‌کردن، همهٔ گزارش‌های خصوصی این خانه از این دستگاه حذف می‌شوند. این کار برگشت‌پذیر نیست.",
            "Turning off deletes all private outage reports for this home from this device. This cannot be undone.",
            "Kapatmak, bu evin tüm özel kesinti bildirimlerini bu cihazdan siler. Bu işlem geri alınamaz.",
        )

internal val Words.outageHistoryDisableConfirm
    get() = choose("خاموش‌کردن و حذف", "Turn off and delete", "Kapat ve sil")

internal val Words.outageHistoryClearTitle
    get() =
        choose("سابقهٔ خاموشی پاک شود؟", "Clear outage history?", "Kesinti geçmişi temizlensin mi?")

internal val Words.outageHistoryClearText
    get() =
        choose(
            "همهٔ گزارش‌های خصوصی این خانه از این دستگاه حذف می‌شوند.",
            "All private reports for this home will be deleted from this device.",
            "Bu evin tüm özel bildirimleri bu cihazdan silinecek.",
        )
