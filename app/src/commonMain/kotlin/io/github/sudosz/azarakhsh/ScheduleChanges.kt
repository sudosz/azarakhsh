package io.github.sudosz.azarakhsh

internal fun Household.withDetailedChangeNotices(index: Int, enabled: Boolean): Household {
    if (index !in places.indices || places[index].detailedChangeNotices == enabled) return this
    return copy(
        places =
            places.mapIndexed { i, place ->
                if (i == index) place.copy(detailedChangeNotices = enabled) else place
            },
    )
}

internal sealed interface ChangeAction {
    data class Moved(val from: Outage, val to: Outage) : ChangeAction

    data class Added(val outage: Outage) : ChangeAction

    data class Canceled(val outage: Outage) : ChangeAction
}

internal sealed interface ScheduleChange {
    data class Detailed(val actions: List<ChangeAction>) : ScheduleChange

    data object Neutral : ScheduleChange
}

/**
 * Returns the cached and incoming schedules only when this sync is an accepted fresh complete
 * snapshot and the previously cached feed is also fresh. Partial, stale, failed, rejected, expired
 * and first-connection data never qualify.
 */
internal fun acceptedCompleteSchedules(
    previous: Feed,
    update: Update,
    issue: FetchIssue?,
    reconciled: Feed,
    now: Long,
): Pair<Schedule, Schedule>? {
    if (issue != null) return null
    val snapshot = update as? Update.Snapshot ?: return null
    if (!snapshot.complete) return null
    if (previous.stale(now) || reconciled.stale(now)) return null
    if (reconciled.status != SyncStatus.FRESH) return null
    val old = previous.schedule ?: return null
    val incoming = snapshot.schedule
    if (!incoming.isValid() || incoming.revision < old.revision) return null
    if (incoming.until <= now) return null
    val saved = reconciled.schedule ?: return null
    if (saved.revision != incoming.revision || saved.checkedAt != incoming.checkedAt) return null
    return old to incoming
}

/**
 * Describes a user-visible schedule change between fresh complete schedules.
 *
 * Expired windows and details outside the incoming coverage are ignored. A moved window is
 * described only when the same stable outage id persists; unmatched additions and removals together
 * are treated as uncertain rather than guessed as a move or a cancellation. Returns null when no
 * meaningful live window changed.
 */
internal fun scheduleChange(
    before: Schedule,
    after: Schedule,
    now: Long,
): ScheduleChange? {
    val oldLive = before.outages.filter { it.hasValidWindow() && it.end > now }
    val newLive = after.outages.filter { it.hasValidWindow() && it.end > now }
    val newLiveIds = newLive.mapTo(HashSet()) { it.id }
    val oldCandidates = oldLive.filter { old ->
        (old.start >= after.from && old.end <= after.until) || old.id in newLiveIds
    }
    val newCandidates = newLive
    val oldWindows = oldCandidates.mapTo(HashSet()) { it.start to it.end }
    val newWindows = newCandidates.mapTo(HashSet()) { it.start to it.end }
    if (oldWindows == newWindows) return null

    if (
        oldCandidates.mapTo(HashSet()) { it.id }.size != oldCandidates.size ||
            newCandidates.mapTo(HashSet()) { it.id }.size != newCandidates.size
    ) {
        return ScheduleChange.Neutral
    }

    val newAllIds = after.outages.mapTo(HashSet()) { it.id }
    if (oldLive.any { it.id in newAllIds && it.id !in newLiveIds }) {
        return ScheduleChange.Neutral
    }

    val oldById = oldCandidates.associateBy { it.id }
    val newById = newCandidates.associateBy { it.id }
    val oldIds = oldById.keys
    val newIds = newById.keys
    val moved =
        oldIds.intersect(newIds).mapNotNull { id ->
            val old = oldById.getValue(id)
            val new = newById.getValue(id)
            if (old.start == new.start && old.end == new.end) null else ChangeAction.Moved(old, new)
        }
    val canceled = oldCandidates.filter { old ->
        old.id !in newIds && old.start >= after.from && old.end <= after.until
    }
    val added = newCandidates.filter { it.id !in oldIds }
    if (canceled.isNotEmpty() && added.isNotEmpty()) return ScheduleChange.Neutral
    val actions =
        (moved + canceled.map(ChangeAction::Canceled) + added.map(ChangeAction::Added)).sortedWith(
            compareBy<ChangeAction> { action ->
                    when (action) {
                        is ChangeAction.Moved -> action.to.start
                        is ChangeAction.Added -> action.outage.start
                        is ChangeAction.Canceled -> action.outage.start
                    }
                }
                .thenBy { action ->
                    when (action) {
                        is ChangeAction.Moved -> action.to.end
                        is ChangeAction.Added -> action.outage.end
                        is ChangeAction.Canceled -> action.outage.end
                    }
                }
                .thenBy { action ->
                    when (action) {
                        is ChangeAction.Moved -> action.to.id
                        is ChangeAction.Added -> action.outage.id
                        is ChangeAction.Canceled -> action.outage.id
                    }
                },
        )
    if (actions.isEmpty()) return ScheduleChange.Neutral
    return ScheduleChange.Detailed(actions)
}

internal fun Words.scheduleChangeText(change: ScheduleChange): String =
    when (change) {
        ScheduleChange.Neutral -> changed
        is ScheduleChange.Detailed ->
            change.actions.joinToString(" · ") { action ->
                when (action) {
                    is ChangeAction.Moved -> changeMoved(action.from, action.to)
                    is ChangeAction.Added -> changeAdded(action.outage)
                    is ChangeAction.Canceled -> changeCanceled(action.outage)
                }
            }
    }

internal fun Words.changePlace(index: Int): String = "${home} ${num(index + 1)}"

internal fun Words.changeWindow(outage: Outage): String {
    val startDate = tehranDate(outage.start)
    val endDate = tehranDate(outage.end)
    val base = "${date(startDate)} ${window(outage)}"
    return if (startDate == endDate) base else "$base (${changeEnds} ${date(endDate)})"
}

internal fun Words.changeMoved(from: Outage, to: Outage): String =
    changeMovedFormat.replace("{0}", changeWindow(from)).replace("{1}", changeWindow(to))

internal fun Words.changeAdded(outage: Outage): String =
    changeAddedFormat.replace("{0}", changeWindow(outage))

internal fun Words.changeCanceled(outage: Outage): String =
    changeCanceledFormat.replace("{0}", changeWindow(outage))

private val Words.changeMovedFormat
    get() =
        choose(
            "از {0} به {1} جابه‌جا شد",
            "Moved: {0} → {1}",
            "Taşındı: {0} → {1}",
        )

private val Words.changeAddedFormat
    get() = choose("افزوده شد: {0}", "Added: {0}", "Eklendi: {0}")

private val Words.changeCanceledFormat
    get() = choose("لغو شد: {0}", "Canceled: {0}", "İptal edildi: {0}")

internal val Words.changeEnds
    get() = choose("پایان", "ends", "bitiş")

internal val Words.changeDetailsTitle
    get() =
        choose(
            "اعلان‌های جزئی تغییر برنامه",
            "Detailed change notices",
            "Ayrıntılı değişiklik bildirimleri",
        )

internal val Words.changeDetailsNote
    get() =
        choose(
            "وقتی روشن باشد، هشدار تغییر برنامه برای این مکان پنجره‌های افزوده، جابه‌جا یا لغوشدهٔ تأییدشده را با دادهٔ تازه و کامل نشان می‌دهد. در صورت تردید متن کلی می‌آید و ساعت‌های سکوت و توقف رعایت می‌شود.",
            "When on, replaces the generic change alert for this home with confirmed added, moved, or canceled windows from complete fresh data. Uses neutral wording when unsure and respects quiet hours and pause.",
            "Açıkken bu yerin genel değişiklik uyarısını taze ve eksiksiz veriyle doğrulanan eklenen, taşınan veya iptal edilen aralıklarla değiştirir. Emin olunmadığında genel ifade kullanır; sessiz saatlere ve duraklatmaya uyar.",
        )
