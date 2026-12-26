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

private fun Place.widgetSchedule(now: Long): Schedule? {
    if (useManual) {
        val selected = effectiveFeed(now)
        if (selected.status == SyncStatus.REVOKED) return null
        return selected.schedule?.takeIf { it.isValid() }
    }
    if (feed.status == SyncStatus.UNKNOWN || feed.status == SyncStatus.REVOKED) return null
    return feed.schedule?.takeIf { it.isValid() }
}

private data class WidgetHome(
    val index: Int,
    val usable: Schedule?,
    val outOfDate: Boolean,
    val manual: Boolean,
    val checkedAt: Long?,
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

private fun Place.widgetOutOfDate(now: Long, usable: Schedule?): Boolean =
    if (useManual) usable == null else feed.schedule != null && feed.stale(now)

private fun Place.widgetCheckedAt(): Long? = if (useManual) null else feed.schedule?.checkedAt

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
            val usable = place.widgetSchedule(now)
            WidgetHome(
                index = index,
                usable = usable,
                outOfDate = place.widgetOutOfDate(now, usable),
                manual = place.useManual,
                checkedAt = place.widgetCheckedAt(),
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
            status =
                if (home.manual) words.manualTitle
                else widgetStatus(words, state.offline, home.outOfDate),
            checked = checkedLine(words, home.checkedAt),
        )
    }

    val allFresh =
        homes.isNotEmpty() &&
            homes.all {
                it.usable != null && !it.outOfDate && (it.manual || !state.offline)
            }
    if (allFresh) {
        val oldestChecked = homes.filterNot { it.manual }.mapNotNull { it.checkedAt }.minOrNull()
        return WidgetView(
            title = title,
            demo = demo,
            headline = words.empty,
            status = if (homes.all { it.manual }) words.manualTitle else null,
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
        status =
            if (home?.manual == true) words.manualTitle
            else widgetStatus(words, state.offline, home?.outOfDate == true),
        checked = checkedLine(words, home?.checkedAt),
    )
}
