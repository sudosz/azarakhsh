package io.github.sudosz.azarakhsh

internal fun Place.effectiveFeed(now: Long): Feed =
    if (useManual) manualSchedule?.manualFeed(now) ?: Feed() else feed

/**
 * Manual projections intentionally carry [SyncStatus.UNKNOWN] so they never look like provider
 * freshness. Planning only needs a bridge past its non-UNKNOWN gate; keep that local and never
 * persist or display it as provider data.
 */
internal fun Feed.forManualPlanning(): Feed =
    if (schedule != null && status == SyncStatus.UNKNOWN) {
        copy(status = SyncStatus.STALE)
    } else {
        this
    }

/** Provider issues belong only to the provider source, never to an active manual projection. */
internal val Place.selectedIssue: FetchIssue?
    get() = if (useManual) null else issue

/** Manual schedules are local and never become stale because a provider feed is stale. */
internal fun Place.selectedFeedStale(now: Long): Boolean =
    if (useManual) {
        val schedule = effectiveFeed(now).schedule
        schedule == null || !schedule.isValid()
    } else {
        feed.stale(now)
    }

internal fun Household.addManualHome(name: String, schedule: ManualSchedule): Household {
    if (!schedule.isValid()) return this
    val place =
        Place(
            feed = Feed(),
            name = name,
            manualSchedule = schedule,
            useManual = true,
        )
    return copy(places = places + place)
}

internal fun Household.withManualSchedule(index: Int, schedule: ManualSchedule): Household {
    if (index !in places.indices || !schedule.isValid()) return this
    val place = places[index]
    if (place.manualSchedule == schedule && place.useManual) return this
    return copy(
        places =
            places.mapIndexed { i, current ->
                if (i == index) {
                    current.copy(manualSchedule = schedule, useManual = true)
                } else {
                    current
                }
            },
    )
}

internal fun Household.withProviderSchedule(index: Int): Household {
    if (index !in places.indices || !places[index].useManual) return this
    return copy(
        places =
            places.mapIndexed { i, place ->
                if (i == index) place.copy(useManual = false) else place
            },
    )
}

internal fun Household.withManualReminders(index: Int, enabled: Boolean): Household {
    if (index !in places.indices || places[index].manualReminders == enabled) return this
    return copy(
        places =
            places.mapIndexed { i, place ->
                if (i == index) place.copy(manualReminders = enabled) else place
            },
    )
}

internal fun Words.manualEndReminderBody(outage: Outage): String =
    listOf(
            manualTitle,
            notRestoredProof,
            window(outage),
        )
        .joinToString(" · ")
