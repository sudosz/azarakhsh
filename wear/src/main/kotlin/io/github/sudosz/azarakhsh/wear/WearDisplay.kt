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
