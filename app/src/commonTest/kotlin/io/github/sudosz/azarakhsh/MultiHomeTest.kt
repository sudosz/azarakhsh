package io.github.sudosz.azarakhsh

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.plus
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class MultiHomeTest {
    private class Device : Platform {
        private var data: String? = null
        var alerts = emptyList<Alert>()
        var changes = 0
        override val canConnect = true

        override fun enabled() = true

        override fun read() = data

        override fun save(value: String) {
            data = value
        }

        override fun schedule(alerts: List<Alert>) {
            this.alerts = alerts
        }

        override fun test(title: String, body: String) {
            changes++
        }

        override fun requestNotifications() = Unit
    }

    @Test
    fun firstEmptyScheduleDoesNotAnnounceAChange() = runTest {
        val device = Device()
        val home = Place(Feed(), account = Account("sample", BILL_A), issue = FetchIssue.PENDING)
        save(device, Household(notify = true).withHomes(listOf(home)))
        syncWithFetcher(device, background = true) { _, _ ->
            FetchResult(Update.Snapshot(Schedule(1, NOW, NOW - DAY, NOW + DAY, emptyList())))
        }
        assertEquals(SyncStatus.FRESH, load(device).places.single().feed.status)
        assertEquals(0, device.changes)
    }

    @Test
    fun automaticSyncStopsWhenProviderRateLimitsTheFirstHome() = runTest {
        val device = Device()
        val homes =
            listOf(BILL_A, BILL_B).map {
                Place(Feed(), account = Account("sample", it), issue = FetchIssue.PENDING)
            }
        save(device, Household().withHomes(homes))
        var requests = 0
        syncWithFetcher(device, background = true) { _, _ ->
            requests++
            FetchResult(Update.Failed, FetchIssue.RATE_LIMIT)
        }
        assertEquals(1, requests)
        assertEquals(
            listOf(FetchIssue.RATE_LIMIT, FetchIssue.PENDING),
            load(device).places.map { it.issue },
        )
    }

    @Test
    fun pendingHomeRetriesWithoutAlertsUntilItsFirstSuccessfulSync() = runTest {
        val device = Device()
        val home = Place(Feed(), account = Account("sample", BILL_A), issue = FetchIssue.PENDING)
        save(device, Household(notify = true).withHomes(listOf(home)))
        assertTrue(connected(device))
        assertTrue(load(device).needsRefresh(NOW))
        assertTrue(device.alerts.isEmpty())
        syncWithFetcher(device, background = true) { _, _ ->
            FetchResult(Update.Failed, FetchIssue.TIMEOUT)
        }
        val failed = load(device).places.single()
        assertNull(failed.feed.schedule)
        assertNull(failed.lastBackgroundSync)
        assertEquals(FetchIssue.TIMEOUT, failed.issue)
        assertTrue(device.alerts.isEmpty())
        val now = nowMs()
        val schedule =
            Schedule(
                1,
                now,
                now - DAY,
                now + DAY,
                listOf(Outage("sample", now + HOUR, now + 2 * HOUR)),
            )
        syncWithFetcher(device, background = true) { _, _ ->
            FetchResult(Update.Snapshot(schedule))
        }
        val synced = load(device).places.single()
        assertEquals(now, synced.lastBackgroundSync)
        assertNull(synced.issue)
        assertEquals(SyncStatus.FRESH, synced.feed.status)
        assertTrue(device.alerts.isNotEmpty())
    }

    @Test
    fun legacyHouseholdDecodesWithNewDefaultsAndRoundTrips() {
        val legacy =
            """{"language":"EN","light":true,"places":[{"feed":{"schedule":{"revision":3,"checkedAt":1000,"from":0,"until":7200000,"outages":[]},"status":"FRESH"},"offsets":[30,5],"account":{"token":"token-1","bill":"$BILL_A"},"lastBackgroundSync":77},{"feed":{"status":"UNKNOWN"},"offsets":[],"account":null}],"demo":false,"offline":false,"notify":false}"""
        val decoded = Json.decodeFromString<Household>(legacy)

        assertEquals(Language.EN, decoded.language)
        assertTrue(decoded.light)
        val first = decoded.places[0]
        assertEquals("", first.name)
        assertNull(first.issue)
        assertEquals(BILL_A, first.billId)
        assertEquals(77L, first.lastBackgroundSync)
        assertEquals(3L, first.feed.schedule?.revision)
        val second = decoded.places[1]
        assertNull(second.account)
        assertNull(second.billId)
        assertEquals("", second.name)
        assertNull(second.issue)
        assertEquals(Feed(status = SyncStatus.UNKNOWN), second.feed)

        val modern =
            Household(
                places =
                    listOf(
                        Place(
                            feed = Feed(),
                            name = "Villa",
                            issue = FetchIssue.PARTIAL,
                            billId = BILL_B,
                        ),
                    ),
            )
        val restored = Json.decodeFromString<Household>(Json.encodeToString(modern))
        assertEquals("Villa", restored.places.single().name)
        assertEquals(FetchIssue.PARTIAL, restored.places.single().issue)
        assertEquals(BILL_B, restored.places.single().billId)
    }

    @Test
    fun placeLabelFallsBackAndAlertsUseTheCustomName() {
        val words = Words(Language.EN)
        assertEquals("Home", Place(Feed()).label(words, 0))
        assertEquals("Work", Place(Feed(), name = "   ").label(words, 1))
        assertEquals("Home 2", Place(Feed(), billId = BILL_B).label(words, 1))
        assertEquals("Home 3", Place(Feed(), billId = BILL_B).label(words, 2))
        assertEquals("Villa", Place(Feed(), name = "  Villa  ").label(words, 2))
        assertEquals("Shop", Place(Feed(), name = "Shop", billId = BILL_B).label(words, 1))
        assertEquals("خانه ۲", Place(Feed(), billId = BILL_B).label(Words(Language.FA), 1))

        val outage = Outage("o", NOW + 3 * HOUR, NOW + 4 * HOUR)
        val schedule = Schedule(1, NOW, NOW - DAY, NOW + 7 * DAY, listOf(outage))
        val named =
            Place(
                Feed(schedule, SyncStatus.FRESH),
                account = Account("t1", BILL_A),
                name = "Villa",
            )
        val fallback = Place(Feed(schedule, SyncStatus.FRESH), account = Account("t2", BILL_B))
        val alerts =
            Household(language = Language.EN, places = listOf(named, fallback), notify = true)
                .alerts(NOW)

        assertEquals(4, alerts.size)
        assertEquals(4, alerts.map { it.id }.toSet().size)
        assertTrue(alerts.any { it.title.endsWith(" · Villa") })
        assertTrue(alerts.any { it.title.endsWith(" · Home 2") })
    }

    @Test
    fun needsRefreshChecksAnyConnectedDueHome() {
        val fresh = Schedule(1, NOW - 30 * MINUTE, NOW - DAY, NOW + DAY, emptyList())
        val due = fresh.copy(checkedAt = NOW - REFRESH_MS)
        val account = Account("t", BILL_A)
        fun needs(vararg places: Place, demo: Boolean = false) =
            Household(places = places.toList(), demo = demo).needsRefresh(NOW)

        assertFalse(needs(Place(Feed(fresh, SyncStatus.FRESH), account = account)))
        assertTrue(needs(Place(Feed(due, SyncStatus.FRESH), account = account)))
        assertTrue(needs(Place(Feed(fresh, SyncStatus.STALE), account = account)))
        assertTrue(
            needs(
                Place(
                    Feed(fresh, SyncStatus.FRESH),
                    account = account,
                    issue = FetchIssue.NETWORK,
                ),
            ),
        )
        assertTrue(needs(Place(Feed(null, SyncStatus.UNKNOWN), account = account)))
        assertFalse(
            needs(Place(Feed(due, SyncStatus.FRESH), account = null, billId = BILL_A)),
        )
        assertFalse(needs(Place(Feed(due, SyncStatus.FRESH), account = account), demo = true))
        assertTrue(
            needs(
                Place(Feed(fresh, SyncStatus.FRESH), account = Account("t1", BILL_A)),
                Place(Feed(due, SyncStatus.FRESH), account = Account("t2", BILL_B)),
            ),
        )
        val ended = fresh.copy(until = NOW - 1)
        assertTrue(needs(Place(Feed(ended, SyncStatus.FRESH), account = account)))
    }

    @Test
    fun homesSyncIndependentlyAndKeepTheFailedHomesCache() = runTest {
        val device = Device()
        val checked = NOW - 30 * MINUTE
        val oldA = Outage("a-old", NOW + HOUR, NOW + 2 * HOUR)
        val oldB = Outage("b-old", NOW + 4 * HOUR, NOW + 5 * HOUR)
        val scheduleA = Schedule(1, checked, NOW - DAY, NOW + 7 * DAY, listOf(oldA))
        val scheduleB = Schedule(1, checked, NOW - DAY, NOW + 7 * DAY, listOf(oldB))
        val accountA = Account("ta", BILL_A)
        val accountB = Account("tb", BILL_B)
        save(
            device,
            Household(
                places =
                    listOf(
                        Place(
                            Feed(scheduleA, SyncStatus.FRESH),
                            account = accountA,
                            lastBackgroundSync = 7L,
                            name = "Villa",
                        ),
                        Place(
                            Feed(scheduleB, SyncStatus.FRESH),
                            account = accountB,
                            lastBackgroundSync = 8L,
                        ),
                    ),
                notify = true,
            ),
        )
        val newB = Outage("b-new", NOW + 3 * HOUR, NOW + 4 * HOUR)
        val newScheduleB = Schedule(2, NOW, NOW - DAY, NOW + 7 * DAY, listOf(newB))
        val fetched = mutableListOf<String>()

        syncWithFetcher(device, background = true) { account, _ ->
            fetched += account.bill
            if (account.bill == BILL_A) {
                FetchResult(Update.Failed, FetchIssue.NETWORK)
            } else {
                FetchResult(Update.Snapshot(newScheduleB), null)
            }
        }

        assertEquals(listOf(BILL_A, BILL_B), fetched)
        val saved = load(device)
        val first = saved.places[0]
        val second = saved.places[1]
        assertEquals(SyncStatus.STALE, first.feed.status)
        assertEquals(scheduleA, first.feed.schedule)
        assertEquals(FetchIssue.NETWORK, first.issue)
        assertEquals(7L, first.lastBackgroundSync)
        assertEquals("ta", first.account?.token)
        assertEquals(BILL_A, first.billId)
        assertEquals("Villa", first.name)
        assertEquals(SyncStatus.FRESH, second.feed.status)
        assertEquals(newScheduleB, second.feed.schedule)
        assertNull(second.issue)
        assertEquals(NOW, second.lastBackgroundSync)
        assertEquals("tb", second.account?.token)
        assertEquals(BILL_B, second.billId)
        assertEquals(1, device.changes)
    }

    @Test
    fun partialResponsePreservesCacheAndBackgroundTimestampAndMarksStale() = runTest {
        val device = Device()
        val cachedOutage = Outage("cached", NOW + HOUR, NOW + 2 * HOUR)
        val cachedSchedule =
            Schedule(1, NOW - 30 * MINUTE, NOW - DAY, NOW + 7 * DAY, listOf(cachedOutage))
        val account = Account("t", BILL_A)
        save(
            device,
            Household(
                places =
                    listOf(
                        Place(
                            Feed(cachedSchedule, SyncStatus.FRESH),
                            account = account,
                            lastBackgroundSync = 555L,
                            name = "Villa",
                        ),
                    ),
                notify = true,
            ),
        )
        val extra = Outage("extra", NOW + 4 * HOUR, NOW + 5 * HOUR)
        val partial = Schedule(2, NOW, NOW - DAY, NOW + 7 * DAY, listOf(extra))

        syncWithFetcher(device, background = true) { _, _ ->
            FetchResult(Update.Snapshot(partial, complete = true), FetchIssue.PARTIAL)
        }

        val saved = load(device).places.single()
        assertEquals(SyncStatus.STALE, saved.feed.status)
        assertEquals(setOf(cachedOutage, extra), saved.feed.schedule?.outages?.toSet())
        assertEquals(2L, saved.feed.schedule?.revision)
        assertEquals(555L, saved.lastBackgroundSync)
        assertEquals(FetchIssue.PARTIAL, saved.issue)
        assertEquals("t", saved.account?.token)
        assertEquals(BILL_A, saved.billId)
        assertEquals(0, device.changes)

        syncWithFetcher(device, background = true) { _, _ ->
            FetchResult(Update.Failed, FetchIssue.PARTIAL)
        }
        val again = load(device).places.single()
        assertEquals(saved.feed, again.feed)
        assertEquals(555L, again.lastBackgroundSync)
        assertEquals(FetchIssue.PARTIAL, again.issue)
        assertEquals(0, device.changes)
    }

    @Test
    fun partialMixedResponseKeepsCachedReminderUntilCompleteUnplannedResponseRestoresFresh() =
        runTest {
            val device = Device()
            val initialDay = tehranDate(nowMs())
            val cachedOutage =
                Outage(
                    "cached",
                    dayStart(initialDay.plus(2, DateTimeUnit.DAY)) + 13 * HOUR,
                    dayStart(initialDay.plus(2, DateTimeUnit.DAY)) + 15 * HOUR,
                )
            val cachedSchedule =
                Schedule(
                    1,
                    nowMs() - 30 * MINUTE,
                    dayStart(initialDay),
                    dayStart(initialDay.plus(6, DateTimeUnit.DAY)),
                    listOf(cachedOutage),
                )
            save(
                device,
                Household(
                    places =
                        listOf(
                            Place(
                                Feed(cachedSchedule, SyncStatus.FRESH),
                                account = Account("t", BILL_A),
                                lastBackgroundSync = 555L,
                                name = "Villa",
                            ),
                        ),
                    notify = true,
                ),
            )
            val cachedAlertId = "0-${cachedOutage.id}:${cachedOutage.start}:${cachedOutage.end}:30"
            assertEquals(
                cachedOutage.start - 30 * MINUTE,
                device.alerts.single { it.id == cachedAlertId }.at,
            )

            val requests = mutableListOf<JsonObject>()
            HttpClient(
                    MockEngine { request ->
                        assertEquals(HttpMethod.Post, request.method)
                        assertEquals(
                            "https://uiapi.saapa.ir/api/ebills/PlannedBlackoutsReport",
                            request.url.toString(),
                        )
                        assertEquals("Bearer t", request.headers[HttpHeaders.Authorization])
                        val payload =
                            Json.parseToJsonElement(request.body.toByteArray().decodeToString())
                                .jsonObject
                        requests += payload
                        assertEquals(BILL_A, payload.getValue("bill_id").jsonPrimitive.content)
                        val date = payload.getValue("to_date").jsonPrimitive.content
                        when (requests.size) {
                            1 ->
                                respond(
                                    """{"status":200,"data":[
                                        {"is_planned":false,"outage_number":7,"outage_date":"$date","outage_start_time":"13:00","outage_stop_time":"15:00"},
                                        {"is_planned":true,"outage_number":8,"outage_date":"$date","outage_start_time":"bad","outage_stop_time":"15:00"}
                                    ]}""",
                                )
                            else ->
                                respond(
                                    """{"status":200,"data":[
                                        {"is_planned":false,"outage_number":9,"outage_date":"$date","outage_start_time":"10:00","outage_stop_time":"12:00"}
                                    ]}""",
                                )
                        }
                    },
                )
                .use { client ->
                    val service = Provider(client)
                    syncWith(device, service, background = true)

                    val partial = load(device).places.single()
                    assertEquals(SyncStatus.STALE, partial.feed.status)
                    assertEquals(FetchIssue.PARTIAL, partial.issue)
                    assertEquals(555L, partial.lastBackgroundSync)
                    val partialSchedule = assertNotNull(partial.feed.schedule)
                    assertEquals(2, partialSchedule.outages.size)
                    assertTrue(cachedOutage in partialSchedule.outages)
                    val partialOutage = partialSchedule.outages.single { it.id != cachedOutage.id }
                    assertTrue(partialOutage.id.endsWith("-7"))
                    assertEquals(0, device.changes)
                    val partialAlerts = device.alerts
                    assertEquals(4, partialAlerts.size)
                    assertTrue(
                        partialAlerts.any {
                            it.id == cachedAlertId && it.at == cachedOutage.start - 30 * MINUTE
                        },
                    )
                    assertTrue(
                        partialAlerts.any {
                            it.id ==
                                "0-${partialOutage.id}:${partialOutage.start}:${partialOutage.end}:5"
                        },
                    )

                    syncWith(device, service, background = true)

                    val fresh = load(device).places.single()
                    assertEquals(SyncStatus.FRESH, fresh.feed.status)
                    assertNull(fresh.issue)
                    val freshSchedule = assertNotNull(fresh.feed.schedule)
                    val freshOutage = freshSchedule.outages.single()
                    assertTrue(freshOutage.id.endsWith("-9"))
                    val freshStamp = assertNotNull(fresh.lastBackgroundSync)
                    assertEquals(freshSchedule.checkedAt, freshStamp)
                    assertNotEquals(555L, freshStamp)
                    assertEquals(1, device.changes)
                    val freshAlerts = device.alerts
                    assertEquals(
                        listOf(
                            "0-${freshOutage.id}:${freshOutage.start}:${freshOutage.end}:30",
                            "0-${freshOutage.id}:${freshOutage.start}:${freshOutage.end}:5",
                        ),
                        freshAlerts.map { it.id },
                    )
                    assertEquals(
                        listOf(
                            freshOutage.start - 30 * MINUTE,
                            freshOutage.start - 5 * MINUTE,
                        ),
                        freshAlerts.map { it.at },
                    )
                    assertTrue(freshAlerts.none { it.id == cachedAlertId })
                    assertTrue(freshAlerts.none { it.id.contains("-7:") })
                }
            assertEquals(2, requests.size)
            assertTrue(
                requests.all {
                    it.getValue("from_date").jsonPrimitive.content.isNotBlank() &&
                        it.getValue("to_date").jsonPrimitive.content.isNotBlank()
                },
            )
        }

    @Test
    fun onlyBillRetrySkipsOtherHomesAndExpiryKeepsBillId() = runTest {
        val device = Device()
        val schedule = Schedule(1, NOW - 30 * MINUTE, NOW - DAY, NOW + 7 * DAY, emptyList())
        save(
            device,
            Household(
                places =
                    listOf(
                        Place(
                            Feed(schedule, SyncStatus.FRESH),
                            account = Account("ta", BILL_A),
                            lastBackgroundSync = 11L,
                            name = "Villa",
                        ),
                        Place(
                            Feed(schedule, SyncStatus.FRESH),
                            account = Account("tb", BILL_B),
                            lastBackgroundSync = 22L,
                        ),
                    ),
            ),
        )
        val fetched = mutableListOf<String>()

        syncWithFetcher(device, onlyBill = BILL_B) { account, _ ->
            fetched += account.bill
            FetchResult(Update.Expired, FetchIssue.SESSION)
        }

        assertEquals(listOf(BILL_B), fetched)
        val saved = load(device)
        val first = saved.places[0]
        val second = saved.places[1]
        assertEquals(BILL_A, first.billId)
        assertEquals("ta", first.account?.token)
        assertEquals("Villa", first.name)
        assertEquals(SyncStatus.FRESH, first.feed.status)
        assertEquals(schedule, first.feed.schedule)
        assertEquals(11L, first.lastBackgroundSync)
        assertNull(first.issue)
        assertEquals(BILL_B, second.billId)
        assertNull(second.account)
        assertEquals(SyncStatus.EXPIRED, second.feed.status)
        assertEquals(schedule, second.feed.schedule)
        assertEquals(FetchIssue.SESSION, second.issue)
        assertEquals(22L, second.lastBackgroundSync)
        assertTrue(connected(device))

        val retried = mutableListOf<String>()
        syncWithFetcher(device, onlyBill = BILL_B) { account, _ ->
            retried += account.bill
            FetchResult(Update.Failed, FetchIssue.NETWORK)
        }
        assertTrue(retried.isEmpty())
        assertTrue(load(device).places[1].account == null)
    }

    @Test
    fun watchSummaryUsesGenericHomeNumbersAndNeverSavedNames() {
        val device = Device()
        val now = nowMs()
        val far = Outage("far", now + 3 * HOUR, now + 4 * HOUR)
        val near = Outage("near", now + HOUR, now + 2 * HOUR)
        val scheduleA = Schedule(1, now, now - DAY, now + 7 * DAY, listOf(far))
        val scheduleB = Schedule(1, now, now - DAY, now + 7 * DAY, listOf(near))
        val placeA = Place(Feed(scheduleA, SyncStatus.FRESH), name = "Villa")
        val placeB = Place(Feed(scheduleB, SyncStatus.FRESH), billId = BILL_B)
        val words = Words(Language.EN)
        val multi = Household(language = Language.EN, places = listOf(placeA, placeB))
        val home = multi.watchHome(now)
        assertEquals(BILL_B, home?.billId)
        assertEquals("Home 2", home?.label(words, 1))
        assertNull(Household().watchHome(now))

        save(device, multi)
        val summary = watchSummary(device)
        assertTrue(summary.startsWith("Home 2 · "), summary)
        assertTrue(summary.contains(words.window(near)), summary)
        assertFalse(summary.contains(words.window(far)), summary)
        assertFalse(summary.contains("Villa"), summary)

        save(
            device,
            Household(
                language = Language.EN,
                places = listOf(placeA, placeB.copy(name = "Shop")),
            ),
        )
        val renamedSummary = watchSummary(device)
        assertTrue(renamedSummary.startsWith("Home 2 · "), renamedSummary)
        assertFalse(renamedSummary.contains("Shop"), renamedSummary)
        assertFalse(renamedSummary.contains("Villa"), renamedSummary)
        val renamed = multi.copy(places = listOf(placeA, placeB.copy(name = "Shop")))
        assertEquals("Shop", renamed.watchHome(now)?.label(words, 1))

        val namedFa = listOf(placeA.copy(name = "ویلا"), placeB.copy(name = "فروشگاه"))
        val faWords = Words(Language.FA)
        save(device, Household(language = Language.FA, places = namedFa))
        val faSummary = watchSummary(device)
        assertTrue(faSummary.startsWith(faWords.changePlace(1) + " · "), faSummary)
        assertFalse(faSummary.contains("ویلا"), faSummary)
        assertFalse(faSummary.contains("فروشگاه"), faSummary)

        val namedTr = listOf(placeA.copy(name = "Yazlık"), placeB.copy(name = "Dükkân"))
        val trWords = Words(Language.TR)
        save(device, Household(language = Language.TR, places = namedTr))
        val trSummary = watchSummary(device)
        assertTrue(trSummary.startsWith(trWords.changePlace(1) + " · "), trSummary)
        assertFalse(trSummary.contains("Yazlık"), trSummary)
        assertFalse(trSummary.contains("Dükkân"), trSummary)

        save(device, Household(language = Language.EN, places = listOf(placeA)))
        val single = watchSummary(device)
        assertTrue(
            single.startsWith(words.date(tehranDate(far.start)) + " " + words.window(far)),
            single,
        )
        assertFalse(single.startsWith("Villa"))
    }

    private companion object {
        const val MINUTE = 60_000L
        const val HOUR = 60 * MINUTE
        const val DAY = 24 * HOUR
        const val NOW = 1_800_000_000_000L
        const val BILL_A = "1111111111111"
        const val BILL_B = "2222222222222"
    }
}
