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

internal const val WEAR_STALE_AFTER_MS = 3 * 60 * 60 * 1000L
internal const val WEAR_NEAR_OUTAGE_MS = 60 * 60_000L
internal const val WEAR_TILE_MAX_ENTRIES = 16
private const val MINUTE_MS = 60_000L
private const val HOUR_MS = 60 * MINUTE_MS

internal enum class WearFreshness {
    FRESH,
    STALE,
    OFFLINE,
    MANUAL,
    NONE,
}

internal enum class WearOutagePhase {
    NONE,
    EMPTY,
    UPCOMING,
    NEAR,
    ACTIVE,
    ENDED,
}

internal data class WearGlanceModel(
    val homeNumber: Int,
    val sample: Boolean,
    val source: WearDisplaySource,
    val freshness: WearFreshness,
    val phase: WearOutagePhase,
    val windowStart: Long,
    val windowEnd: Long,
    val checkedAt: Long,
    val syncTimestamp: Long,
    val remainingMs: Long,
    val language: WearLanguage,
)

/**
 * Derives an honest watch glance state strictly from validated structured metadata. Returns null
 * when the phone did not supply valid structured fields so callers fall back to raw summary text
 * without inventing an outage countdown.
 */
internal fun WatchState.glanceModel(now: Long): WearGlanceModel? {
    if (!hasMessage) return null
    val payload = displayPayload ?: return null
    val freshness =
        when (payload.source) {
            WearDisplaySource.NONE -> WearFreshness.NONE
            WearDisplaySource.MANUAL -> WearFreshness.MANUAL
            WearDisplaySource.PROVIDER ->
                when {
                    payload.status == WearDisplayStatus.OFFLINE -> WearFreshness.OFFLINE
                    payload.status == WearDisplayStatus.STALE -> WearFreshness.STALE
                    payload.checkedAt <= 0L -> WearFreshness.STALE
                    now - payload.checkedAt >= WEAR_STALE_AFTER_MS -> WearFreshness.STALE
                    payload.validUntil > 0L && now >= payload.validUntil -> WearFreshness.STALE
                    now - timestamp >= WEAR_STALE_AFTER_MS -> WearFreshness.STALE
                    else -> WearFreshness.FRESH
                }
        }
    val phase: WearOutagePhase
    val remainingMs: Long
    when {
        payload.source == WearDisplaySource.NONE -> {
            phase = WearOutagePhase.NONE
            remainingMs = 0L
        }
        payload.status == WearDisplayStatus.NO_SCHEDULE && !payload.hasWindow -> {
            phase = WearOutagePhase.NONE
            remainingMs = 0L
        }
        !payload.hasWindow -> {
            phase =
                if (payload.status == WearDisplayStatus.EMPTY) {
                    WearOutagePhase.EMPTY
                } else {
                    WearOutagePhase.NONE
                }
            remainingMs = 0L
        }
        now < payload.windowStart -> {
            remainingMs = payload.windowStart - now
            phase =
                if (remainingMs <= WEAR_NEAR_OUTAGE_MS) {
                    WearOutagePhase.NEAR
                } else {
                    WearOutagePhase.UPCOMING
                }
        }
        now < payload.windowEnd -> {
            remainingMs = payload.windowEnd - now
            phase = WearOutagePhase.ACTIVE
        }
        else -> {
            remainingMs = 0L
            phase = WearOutagePhase.ENDED
        }
    }
    return WearGlanceModel(
        homeNumber = payload.homeNumber,
        sample = payload.sample,
        source = payload.source,
        freshness = freshness,
        phase = phase,
        windowStart = payload.windowStart,
        windowEnd = payload.windowEnd,
        checkedAt = payload.checkedAt,
        syncTimestamp = timestamp,
        remainingMs = remainingMs,
        language = payload.language,
    )
}

internal fun WatchState.hasLiveCountdown(now: Long): Boolean =
    when (glanceModel(now)?.phase) {
        WearOutagePhase.UPCOMING,
        WearOutagePhase.NEAR,
        WearOutagePhase.ACTIVE -> true
        else -> false
    }

internal fun formatCountdown(
    remainingMs: Long,
    language: WearLanguage,
    includeSeconds: Boolean = true,
): String {
    val safeMs = remainingMs.coerceAtLeast(0L)
    val raw =
        if (includeSeconds) {
            val totalSeconds = if (safeMs == 0L) 0L else (safeMs - 1L) / 1000L + 1L
            val days = totalSeconds / 86_400L
            val hours = (totalSeconds % 86_400L) / 3_600L
            val minutes = (totalSeconds % 3_600L) / 60L
            val seconds = totalSeconds % 60L
            when {
                days >= 1L ->
                    when (language) {
                        WearLanguage.FA -> "$days روز $hours س"
                        WearLanguage.TR -> "${days}g ${hours}sa"
                        WearLanguage.EN -> "${days}d ${hours}h"
                    }
                hours >= 1L -> "$hours:${pad2(minutes)}:${pad2(seconds)}"
                else -> "${pad2(minutes)}:${pad2(seconds)}"
            }
        } else {
            val totalMinutes = if (safeMs == 0L) 0L else (safeMs - 1L) / MINUTE_MS + 1L
            val days = totalMinutes / 1_440L
            val hours = (totalMinutes % 1_440L) / 60L
            val minutes = totalMinutes % 60L
            when {
                days >= 1L ->
                    when (language) {
                        WearLanguage.FA -> "$days روز $hours س"
                        WearLanguage.TR -> "${days}g ${hours}sa"
                        WearLanguage.EN -> "${days}d ${hours}h"
                    }
                hours >= 1L ->
                    when (language) {
                        WearLanguage.FA -> "$hours س $minutes د"
                        WearLanguage.TR -> "${hours}sa ${minutes}dk"
                        WearLanguage.EN -> "${hours}h ${minutes}m"
                    }
                else ->
                    when (language) {
                        WearLanguage.FA -> "$minutes دقیقه"
                        WearLanguage.TR -> "$minutes dk"
                        WearLanguage.EN -> "$minutes min"
                    }
            }
        }
    return if (language == WearLanguage.FA) toPersianDigits(raw) else raw
}

private fun pad2(value: Long): String = value.toString().padStart(2, '0')

internal fun toPersianDigits(input: String): String = buildString(input.length) {
    for (ch in input) {
        append(if (ch in '0'..'9') ('۰'.code + (ch - '0')).toChar() else ch)
    }
}

internal data class TileTimelineSegment(val startMs: Long, val endMs: Long, val sampleAtMs: Long)

/**
 * Builds bounded, contiguous validity segments for Wear OS Tiles so phase changes (upcoming -> near
 * -> active -> ended) and nearby minutes switch cleanly without excessive timeline size or polling.
 */
internal fun buildTileTimeline(state: WatchState, now: Long): List<TileTimelineSegment> {
    val model = state.glanceModel(now)
    val fallbackEnd = now + HOUR_MS
    if (model == null || model.windowStart <= 0L || model.phase == WearOutagePhase.ENDED) {
        return listOf(TileTimelineSegment(now, fallbackEnd, now))
    }
    val horizon = maxOf(fallbackEnd, model.windowEnd + HOUR_MS)
    val cuts = sortedSetOf<Long>()
    cuts += now
    val nearAt = model.windowStart - WEAR_NEAR_OUTAGE_MS
    if (nearAt > now) cuts += nearAt
    if (model.windowStart > now) cuts += model.windowStart
    if (model.windowEnd > now) cuts += model.windowEnd
    // Add minute ticks near the transition boundary while staying within the bounded entry cap.
    val stepLimit = WEAR_TILE_MAX_ENTRIES - 2
    val target = if (now < model.windowStart) model.windowStart else model.windowEnd
    if (target - now <= WEAR_NEAR_OUTAGE_MS) {
        var added = 0
        var tick = ((now / MINUTE_MS) + 1L) * MINUTE_MS
        while (tick < target && added < stepLimit && cuts.size < WEAR_TILE_MAX_ENTRIES) {
            cuts += tick
            tick += MINUTE_MS
            added += 1
        }
    }
    cuts += horizon
    val points = cuts.toList()
    val segments = ArrayList<TileTimelineSegment>(WEAR_TILE_MAX_ENTRIES)
    for (index in 0 until points.lastIndex) {
        val start = points[index]
        val end = points[index + 1]
        if (end <= start) continue
        if (segments.size == WEAR_TILE_MAX_ENTRIES - 1) {
            segments += TileTimelineSegment(start, points.last(), start)
            break
        }
        segments += TileTimelineSegment(start, end, start)
    }
    return segments.ifEmpty { listOf(TileTimelineSegment(now, fallbackEnd, now)) }
}

internal fun tileFreshnessIntervalMs(state: WatchState, now: Long): Long =
    when (state.glanceModel(now)?.phase) {
        WearOutagePhase.NEAR,
        WearOutagePhase.ACTIVE -> MINUTE_MS
        WearOutagePhase.UPCOMING -> 15 * MINUTE_MS
        else -> HOUR_MS
    }
