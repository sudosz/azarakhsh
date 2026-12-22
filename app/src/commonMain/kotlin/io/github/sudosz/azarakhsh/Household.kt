package io.github.sudosz.azarakhsh

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.datetime.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

interface Platform {
    fun read(): String?

    fun save(value: String)

    fun schedule(alerts: List<Alert>)

    fun enabled(): Boolean

    fun requestNotifications()

    fun test(title: String, body: String)

    val canConnect: Boolean
        get() = false

    val notificationsSupported: Boolean
        get() = true

    val approximate: Boolean
        get() = false
}

data class Alert(val id: String, val at: Long, val title: String, val body: String)

@Serializable
internal data class Place(
    val feed: Feed,
    val offsets: Set<Int> = setOf(30, 5),
    val account: Account? = null,
    val lastBackgroundSync: Long? = null,
)

@Serializable
internal data class Household(
    val language: Language = Language.FA,
    val light: Boolean = false,
    val places: List<Place> = emptyList(),
    val demo: Boolean = false,
    val offline: Boolean = false,
    val notify: Boolean = false,
    val testAt: Long? = null,
) {
    fun reset() = Household(language, light)

    fun alerts(now: Long): List<Alert> {
        if (!notify) return emptyList()
        val words = Words(language)
        val reminders = places.flatMapIndexed { index, place ->
            plan(place.feed, now, place.offsets).map { reminder ->
                val label = words.place(index)
                val prefix = if (demo) words.sample else words.next
                val note = if (place.feed.stale(now) || offline) words.stale else words.next
                Alert(
                    "$index-${reminder.id}",
                    reminder.at,
                    "$prefix · $label",
                    "$note · ${words.window(reminder.outage)}",
                )
            }
        }
        val test = testAt?.takeIf { demo && it >= now } ?: return reminders.sortedBy { it.at }
        return (reminders + Alert("demo-test", test, words.sample, words.testBody)).sortedBy {
            it.at
        }
    }

    fun simulate(now: Long): Household {
        val first = (now / 60000 + 155) * 60000
        val tomorrow = dayStart(tehranDate(now).plus(1, DateTimeUnit.DAY))
        fun sample(stamp: Long, vararg starts: Long) =
            Place(
                Feed(
                    Schedule(
                        stamp,
                        stamp,
                        dayStart(tehranDate(now)),
                        tomorrow + 6 * 86400000,
                        starts.map { Outage("demo-$it", it, it + 7200000) },
                    ),
                    if (stamp == now) SyncStatus.FRESH else SyncStatus.STALE,
                ),
            )
        return reset()
            .copy(
                demo = true,
                places =
                    listOf(
                        sample(now, first, tomorrow + 2 * 86400000 + 18 * 3600000),
                        sample(now, tomorrow + 10 * 3600000),
                        sample(now - 86400000),
                    ),
            )
    }
}

internal const val STALE_MS = 3 * 3600000L

internal fun Feed.stale(now: Long) =
    status != SyncStatus.FRESH ||
        schedule == null ||
        now - schedule.checkedAt >= STALE_MS ||
        now >= schedule.until

internal fun nowMs() = Clock.System.now().toEpochMilliseconds()

internal fun load(platform: Platform): Household =
    platform.read()?.let { Json.decodeFromString<Household>(it) } ?: Household()

internal fun save(platform: Platform, value: Household) {
    platform.save(Json.encodeToString(value))
    platform.schedule(value.alerts(nowMs()))
}

fun connected(platform: Platform) =
    load(platform).let { !it.demo && it.places.any { p -> p.account != null } }

fun pending(platform: Platform, now: Long) = load(platform).alerts(now)

// Android can batch an alarm past its trigger time. Only recover undelivered alerts
// still in the current plan, for less than the shortest selectable lead time.
internal fun Household.dueAlerts(queued: List<Alert>, now: Long): List<Alert> {
    val since = now - 5 * 60_000L + 1
    val due = queued.filter { it.at in since until now }
    if (due.isEmpty()) return emptyList()
    return alerts(since).filter { alert ->
        due.any { it.id == alert.id && it.at == alert.at }
    }
}

fun refresh(platform: Platform) = platform.schedule(pending(platform, nowMs()))

private val syncing = Mutex()

// Serialize the final read and write with foreground edits. Ktor suspends during network I/O.
suspend fun sync(platform: Platform, background: Boolean = false) =
    withContext(Dispatchers.Main.immediate) {
        syncWith(platform, provider, background)
    }

internal suspend fun syncWith(platform: Platform, service: Provider, background: Boolean = false) =
    syncing.withLock {
        val initial = load(platform)
        if (initial.demo || !platform.canConnect) return@withLock
        val updates =
            initial.places
                .mapNotNull { place ->
                    val account = place.account ?: return@mapNotNull null
                    account.bill to service.fetch(account, nowMs())
                }
                .toMap()
        if (updates.isEmpty()) return@withLock
        // Re-read after the network round trip so disconnect and preference changes win.
        val state = load(platform)
        if (state.demo || state.places.isEmpty()) return@withLock
        var changed = false
        val places =
            state.places.mapNotNull { place ->
                val account = place.account ?: return@mapNotNull place
                if (
                    initial.places.none {
                        it.account?.bill == account.bill && it.account.token == account.token
                    }
                ) {
                    return@mapNotNull place
                }
                val update = updates[account.bill] ?: return@mapNotNull place
                val feed = reconcile(place.feed, update)
                if (feed.status == SyncStatus.REVOKED) return@mapNotNull null
                if (
                    feed.status == SyncStatus.FRESH &&
                        feed.schedule?.outages?.toSet() != place.feed.schedule?.outages?.toSet()
                ) {
                    changed = true
                }
                place.copy(
                    feed = feed,
                    account = account.takeUnless { feed.status == SyncStatus.EXPIRED },
                    lastBackgroundSync =
                        if (
                            background &&
                                update is Update.Snapshot &&
                                feed !== place.feed &&
                                feed.status == SyncStatus.FRESH
                        )
                            update.schedule.checkedAt
                        else place.lastBackgroundSync,
                )
            }
        save(platform, state.copy(places = places))
        if (changed && state.notify && platform.enabled()) {
            val words = Words(state.language)
            platform.test(words.changeAlert, words.changed)
        }
    }

fun watchSummary(platform: Platform): String {
    val state = load(platform)
    val home = state.places.firstOrNull() ?: return ""
    val words = Words(state.language)
    val now = nowMs()
    val schedule = home.feed.schedule ?: return words.noSchedule
    val next = schedule.outages.filter { it.end > now }.minByOrNull { it.start }
    val prefix = if (state.demo) words.sample + " · " else ""
    val stale = state.offline || home.feed.stale(now)
    val window = next?.let { words.date(tehranDate(it.start)) + " " + words.window(it) }
    return prefix +
        (window ?: if (stale) words.noSchedule else words.empty) +
        "\n" +
        (if (stale) words.stale else words.checked) +
        " " +
        words.time(schedule.checkedAt)
}
