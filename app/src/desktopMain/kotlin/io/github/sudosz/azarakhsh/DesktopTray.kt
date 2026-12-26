package io.github.sudosz.azarakhsh

import java.util.prefs.Preferences

internal const val TRAY_STATUS_KEY = "tray_status"
internal const val TRAY_REFRESH_MS = 30_000L

internal fun trayStatusEnabled(preferences: Preferences): Boolean = runCatching {
    preferences.getBoolean(TRAY_STATUS_KEY, false)
}
    .getOrDefault(false)

internal fun setTrayStatusEnabled(preferences: Preferences, enabled: Boolean) {
    preferences.putBoolean(TRAY_STATUS_KEY, enabled)
    preferences.flush()
}

internal fun trayStatusView(
    state: Household?,
    enabled: Boolean,
    supported: Boolean,
    now: Long,
): WidgetView? {
    if (!enabled || !supported) return null
    return widgetView(state ?: Household(theme = ThemeMode.SYSTEM), now)
}

internal fun trayStatusTooltip(view: WidgetView?, fallback: String): String =
    view?.description ?: fallback

internal fun trayStatusLines(view: WidgetView?): List<String> =
    view?.let { listOfNotNull(it.demo, it.headline, it.status, it.checked) } ?: emptyList()

internal val Words.trayStatus
    get() =
        choose(
            "نمایش وضعیت خاموشی در سینی",
            "Show outage status in tray",
            "Kesinti durumunu tepside göster",
        )
