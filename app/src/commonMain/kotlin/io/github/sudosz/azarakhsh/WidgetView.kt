package io.github.sudosz.azarakhsh

internal data class WidgetView(
    val title: String,
    val demo: String?,
    val headline: String,
    val status: String?,
    val checked: String?,
) {
    val description: String
        get() = listOfNotNull(title, demo, headline, status, checked).joinToString(" · ")
}

internal val Words.widgetOffline
    get() = choose("آفلاین", "Offline", "Çevrimdışı")

private fun Feed.widgetSchedule(): Schedule? {
    if (status == SyncStatus.UNKNOWN || status == SyncStatus.REVOKED) return null
    return schedule?.takeIf { it.isValid() }
}

private data class WidgetHome(
    val index: Int,
    val place: Place,
    val usable: Schedule?,
    val outOfDate: Boolean,
)

private fun WidgetHome.next(now: Long): Outage? =
    usable
        ?.outages
        ?.filter { it.end > now }
        ?.minWithOrNull(compareBy<Outage> { it.start }.thenBy { it.end })

private fun checkedLine(words: Words, checkedAt: Long?): String? = checkedAt?.let {
    "${words.checked} · ${words.date(tehranDate(it))} ${words.time(it)}"
}

private fun widgetStatus(words: Words, offline: Boolean, stale: Boolean): String? =
    listOfNotNull(
            if (offline) words.widgetOffline else null,
            if (stale) words.stale else null,
        )
        .takeIf { it.isNotEmpty() }
        ?.joinToString(" · ")

/**
 * Resolves the home screen widget's visible, privacy-safe text from cached shared state.
 *
 * The widget selects the earliest live scheduled window across homes and identifies it only by a
 * localized generic home number. Names, account data and provider identifiers are never included. A
 * saved window is still shown when data is stale or offline, but absence of a window is reported as
 * "none" only when every home has fresh, usable schedule data; otherwise it is "unavailable".
 */
internal fun widgetView(state: Household, now: Long): WidgetView {
    val words = Words(state.language)
    val homes =
        state.places.mapIndexed { index, place ->
            WidgetHome(
                index = index,
                place = place,
                usable = place.feed.widgetSchedule(),
                outOfDate = place.feed.schedule != null && place.feed.stale(now),
            )
        }
    val upcoming =
        homes
            .mapNotNull { home -> home.next(now)?.let { outage -> home to outage } }
            .minWithOrNull(
                compareBy<Pair<WidgetHome, Outage>> { it.second.start }
                    .thenBy { it.second.end }
                    .thenBy { it.first.index },
            )
    val title = words.app
    val demo = if (state.demo) words.sample else null

    if (upcoming != null) {
        val (home, outage) = upcoming
        return WidgetView(
            title = title,
            demo = demo,
            headline = "${words.changePlace(home.index)} · ${words.changeWindow(outage)}",
            status = widgetStatus(words, state.offline, home.outOfDate),
            checked = checkedLine(words, home.place.feed.schedule?.checkedAt),
        )
    }

    val allFresh =
        homes.isNotEmpty() && homes.all { it.usable != null && !state.offline && !it.outOfDate }
    if (allFresh) {
        val oldestChecked = homes.mapNotNull { it.place.feed.schedule?.checkedAt }.minOrNull()
        return WidgetView(
            title = title,
            demo = demo,
            headline = words.empty,
            status = null,
            checked = checkedLine(words, oldestChecked),
        )
    }

    val home =
        homes.firstOrNull { it.outOfDate }
            ?: homes.firstOrNull { it.usable == null }
            ?: homes.firstOrNull()
    return WidgetView(
        title = title,
        demo = demo,
        headline = words.noSchedule,
        status = widgetStatus(words, state.offline, home?.outOfDate == true),
        checked = checkedLine(words, home?.place?.feed?.schedule?.checkedAt),
    )
}
