package io.github.sudosz.azarakhsh.wear

/** Navigation is display-only and must not change reminder consent or scheduling. */
internal enum class WearPage {
    GLANCE,
    REMINDERS,
    HELP;

    fun back(): WearPage =
        when (this) {
            GLANCE -> GLANCE
            REMINDERS -> GLANCE
            HELP -> REMINDERS
        }
}

internal data class WearDisplay(val headline: String, val detail: String?)

internal data class WearInsets(val horizontalDp: Float, val topDp: Float, val bottomDp: Float)

internal const val WEAR_ACTION_BUTTON_DP = 48f
internal const val WEAR_ACTION_GAP_DP = 12f
internal const val WEAR_ACTION_PAIR_WIDTH_DP = WEAR_ACTION_BUTTON_DP * 2f + WEAR_ACTION_GAP_DP

/**
 * Places the two 48dp reminder controls side by side whenever the safe content box fits them with
 * balanced spacing; falls back to vertical stacking only when the available width is too narrow.
 */
internal fun shouldUseHorizontalActionRow(contentWidthDp: Float): Boolean =
    contentWidthDp.isFinite() && contentWidthDp >= WEAR_ACTION_PAIR_WIDTH_DP

/**
 * Keeps page content inside the inscribed safe box of round displays while reserving curved
 * TimeText clearance as system font scale increases. Non-round displays use compact side margins.
 */
internal fun wearSafeInsets(
    widthDp: Float,
    heightDp: Float,
    isRound: Boolean,
    fontScale: Float,
): WearInsets {
    val safeWidth = widthDp.coerceAtLeast(0f)
    val safeHeight = heightDp.coerceAtLeast(0f)
    val scale = if (fontScale.isFinite()) fontScale.coerceAtLeast(1f) else 1f
    val timeTextClearance = 4f + 22f * scale
    val topCap = safeHeight * 0.32f
    val topForTimeText = minOf(timeTextClearance, topCap)
    if (!isRound) {
        return WearInsets(
            horizontalDp = safeWidth * 0.08f,
            topDp = maxOf(safeHeight * 0.12f, topForTimeText),
            bottomDp = safeHeight * 0.08f,
        )
    }
    // Inscribed square inset is (1 - 1 / sqrt(2)) / 2 ~= 0.14645 of diameter; 0.15 keeps margin.
    val roundH = safeWidth * 0.15f
    val roundV = safeHeight * 0.15f
    return WearInsets(
        horizontalDp = roundH,
        topDp = maxOf(roundV, topForTimeText),
        bottomDp = roundV,
    )
}

/**
 * The phone already sends a localized, privacy-reduced summary. Present its first nonblank line
 * prominently and keep every other line as secondary information. Never parse a localized time
 * string or infer an outage countdown from reminder times.
 */
internal fun WatchState.display(): WearDisplay? {
    if (!hasSummary) return null
    val lines =
        summary.orEmpty().lineSequence().map(String::trim).filter(String::isNotEmpty).toList()
    val headline = lines.firstOrNull() ?: return null
    return WearDisplay(headline, lines.drop(1).joinToString("\n").ifEmpty { null })
}
