package io.github.sudosz.azarakhsh

internal const val WATCH_DISPLAY_VERSION = 1
internal const val WATCH_DISPLAY_MAX_HOME_NUMBER = 99

internal enum class WatchDisplaySource(val code: Int) {
    NONE(0),
    PROVIDER(1),
    MANUAL(2),
}

internal enum class WatchDisplayStatus(val code: Int) {
    NO_SCHEDULE(0),
    EMPTY(1),
    OK(2),
    STALE(3),
    OFFLINE(4),
}

/**
 * Optional, backward-compatible structured display metadata published alongside the existing
 * summary text on /azarakhsh/summary. Carries only generic home numbers and authoritative schedule
 * window timestamps — never saved home names, bill IDs, provider IDs, outage IDs, accounts or
 * tokens.
 */
internal data class WatchDisplayPayload(
    val version: Int = WATCH_DISPLAY_VERSION,
    val language: Language,
    val sample: Boolean,
    val homeNumber: Int,
    val source: WatchDisplaySource,
    val status: WatchDisplayStatus,
    val checkedAt: Long,
    val validUntil: Long,
    val windowStart: Long,
    val windowEnd: Long,
)

internal fun Household.watchDisplayPayload(now: Long): WatchDisplayPayload? {
    if (places.isEmpty()) return null
    val chosen = watchEntry(now) ?: return null
    val homeNumber =
        if (places.size > 1 && chosen.index + 1 in 1..WATCH_DISPLAY_MAX_HOME_NUMBER) {
            chosen.index + 1
        } else {
            0
        }
    val manual = chosen.place.useManual
    val feed = chosen.place.effectiveFeed(now)
    val schedule = feed.schedule
        ?: return WatchDisplayPayload(
            language = language,
            sample = demo,
            homeNumber = homeNumber,
            source = WatchDisplaySource.NONE,
            status = WatchDisplayStatus.NO_SCHEDULE,
            checkedAt = 0L,
            validUntil = 0L,
            windowStart = 0L,
            windowEnd = 0L,
        )
    val window = chosen.next?.takeIf { it.start > 0L && it.end > it.start }
    if (manual) {
        return WatchDisplayPayload(
            language = language,
            sample = demo,
            homeNumber = homeNumber,
            source = WatchDisplaySource.MANUAL,
            status = if (window != null) WatchDisplayStatus.OK else WatchDisplayStatus.EMPTY,
            checkedAt = 0L,
            validUntil = 0L,
            windowStart = window?.start ?: 0L,
            windowEnd = window?.end ?: 0L,
        )
    }
    val stale = offline || feed.stale(now)
    val status =
        when {
            offline -> WatchDisplayStatus.OFFLINE
            stale -> WatchDisplayStatus.STALE
            window != null -> WatchDisplayStatus.OK
            else -> WatchDisplayStatus.EMPTY
        }
    return WatchDisplayPayload(
        language = language,
        sample = demo,
        homeNumber = homeNumber,
        source = WatchDisplaySource.PROVIDER,
        status = status,
        checkedAt = schedule.checkedAt.coerceAtLeast(0L),
        validUntil = schedule.until.coerceAtLeast(0L),
        windowStart = window?.start ?: 0L,
        windowEnd = window?.end ?: 0L,
    )
}
