package io.github.sudosz.azarakhsh

/** Identity of the selected opted-in home's currently active fresh scheduled window. */
internal data class ChargingLossWindow(
    val placeIndex: Int,
    val billId: String?,
    val revision: Long,
    val start: Long,
    val end: Long,
)

/** Ephemeral UI-only state; never serialized, stored, logged or sent. */
internal data class ChargingLossState(
    val window: ChargingLossWindow? = null,
    val lastPlugged: Boolean? = null,
    val clueVisible: Boolean = false,
    val dismissed: Boolean = false,
)

/** Converts Android's EXTRA_PLUGGED value; absent or unknown readings are ignored. */
internal fun pluggedFromExtra(extraPlugged: Int): Boolean? =
    if (extraPlugged < 0) null else extraPlugged != 0

/**
 * Finds the currently active [start, end) window only for the selected connected home with history
 * enabled, using a fresh, valid schedule. Returns null for stale, offline, demo, disconnected,
 * opted-out, invalid or inactive states.
 */
internal fun Household.activeChargingLossWindow(index: Int, now: Long): ChargingLossWindow? {
    if (demo || offline) return null
    val place = places.getOrNull(index) ?: return null
    val account = place.account ?: return null
    if (place.useManual) return null
    if (!place.historyEnabled || !place.chargingLossClue) return null
    if (place.issue != null || place.feed.stale(now)) return null
    val schedule = place.feed.schedule ?: return null
    if (!schedule.isValid()) return null
    val active =
        schedule.outages
            .asSequence()
            .filter { it.hasValidWindow() && it.start <= now && now < it.end }
            .minWithOrNull(compareBy<Outage> { it.start }.thenBy { it.end }.thenBy { it.id })
            ?: return null
    return ChargingLossWindow(
        placeIndex = index,
        billId = place.billId ?: account.bill,
        revision = schedule.revision,
        start = active.start,
        end = active.end,
    )
}

/**
 * Resets all ephemeral state whenever the selected home, window, revision or eligibility changes.
 */
internal fun ChargingLossState.syncChargingLossWindow(
    window: ChargingLossWindow?,
): ChargingLossState =
    when {
        window == null -> if (this == ChargingLossState()) this else ChargingLossState()
        window != this.window -> ChargingLossState(window = window)
        else -> this
    }

/**
 * Feeds one local plugged signal. Only a plugged-to-unplugged transition observed while active in
 * the same window can show the clue; initial readings and repeated signals never trigger. A
 * dismissed clue stays hidden for that window context.
 */
internal fun ChargingLossState.onPluggedSignal(
    window: ChargingLossWindow?,
    plugged: Boolean,
): ChargingLossState {
    val synced = syncChargingLossWindow(window)
    if (synced.window == null) return synced
    val transition = synced.lastPlugged == true && !plugged
    return synced.copy(
        lastPlugged = plugged,
        clueVisible = if (transition && !synced.dismissed) true else synced.clueVisible,
    )
}

/**
 * Recomputes the eligible active window at the actual signal time so a window that ended or went
 * stale between screen ticks cannot raise a clue.
 */
internal fun ChargingLossState.onPluggedSignal(
    household: Household,
    placeIndex: Int,
    now: Long,
    plugged: Boolean,
): ChargingLossState = onPluggedSignal(household.activeChargingLossWindow(placeIndex, now), plugged)

/**
 * Registers the platform plug observer only when the per-home clue opt-in and window are eligible.
 */
internal fun Platform.watchChargingLossClue(
    household: Household,
    placeIndex: Int,
    now: Long,
    onPlugged: (Boolean) -> Unit,
    onReset: () -> Unit,
): (() -> Unit)? =
    if (chargingLossClueSupported && household.activeChargingLossWindow(placeIndex, now) != null) {
        observePlugged(onPlugged, onReset)
    } else {
        null
    }

internal fun ChargingLossState.dismissChargingLossClue(): ChargingLossState =
    if (!clueVisible) this else copy(clueVisible = false, dismissed = true)

internal fun ChargingLossState.resetChargingLoss(
    window: ChargingLossWindow? = null,
): ChargingLossState = ChargingLossState(window = window)

internal val Words.outageHistoryClueEnable
    get() =
        choose(
            "نشانهٔ قطع شارژ برای این خانه",
            "Charging-loss clue for this home",
            "Bu ev için şarj kesintisi ipucu",
        )

internal val Words.outageHistoryClueNote
    get() =
        choose(
            "تا وقتی این نشانه فعال است و این صفحه باز است، در یک پنجرهٔ زمان‌بندی‌شدهٔ فعال سیگنال محلی شارژ برای نشانهٔ جدا شدن کابل بررسی می‌شود. چیزی ذخیره، ثبت یا ارسال نمی‌شود و هیچ نتیجه‌ای خودکار ثبت نمی‌شود.",
            "While this clue is enabled and this screen is open, the local charging signal is watched during an active scheduled window for a cable-unplug clue. Nothing is stored, logged, or sent, and nothing is recorded automatically.",
            "Bu ipucu etkinken ve bu ekran açıkken, etkin bir planlı aralıkta kablo çıkarma ipucu için yerel şarj sinyali kontrol edilir. Hiçbir şey saklanmaz, günlüğe yazılmaz veya gönderilmez ve otomatik olarak hiçbir şey kaydedilmez.",
        )

internal val Words.outageHistoryCluePrompt
    get() =
        choose(
            "ممکن است کابل شارژ جدا شده باشد. این فقط یک نشانه است، نه اثبات قطع برق. نتیجهٔ مشاهده‌شده را با دکمه‌های زیر ثبت کنید.",
            "The charging cable may have been unplugged. This is only a clue, not proof that power went out. Record what you observed with the buttons below.",
            "Şarj kablosu çıkarılmış olabilir. Bu yalnızca bir ipucudur; elektrik kesildiğinin kanıtı değildir. Gözlemlediğinizi aşağıdaki düğmelerle kaydedin.",
        )

internal val Words.outageHistoryClueDismiss
    get() = choose("بستن", "Dismiss", "Kapat")
