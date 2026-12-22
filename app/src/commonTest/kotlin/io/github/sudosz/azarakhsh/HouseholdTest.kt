package io.github.sudosz.azarakhsh

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlin.test.*
import kotlinx.coroutines.test.runTest

class HouseholdTest {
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

    private val device = Device()
    private val now = nowMs()
    private val window = Outage("sample", now + 7200000, now + 10800000)
    private val schedule =
        Schedule(now - 1000, now - 1000, dayStart(tehranDate(now)), now + 86400000, listOf(window))
    private val place =
        Place(Feed(schedule, SyncStatus.FRESH), account = Account("sample", "0".repeat(13)))
    private val home = Household(places = listOf(place), notify = true)

    private suspend fun request(
        status: HttpStatusCode = HttpStatusCode.OK,
        during: () -> Unit = {},
    ) {
        save(device, home)
        HttpClient(
                MockEngine {
                    during()
                    respond("""{"status":200,"data":[]}""", status)
                },
            )
            .use { syncWith(device, Provider(it)) }
    }

    @Test
    fun completeCancellationRemovesAlarmsAndNotifiesOnce() = runTest {
        request()
        assertTrue(device.alerts.isEmpty())
        assertEquals(1, device.changes)
    }

    @Test
    fun disconnectWinsOverAnInflightRequest() = runTest {
        request { save(device, home.reset()) }
        assertFalse(connected(device))
        assertTrue(device.alerts.isEmpty())
        assertEquals("", watchSummary(device))
        assertEquals(0, device.changes)
    }

    @Test
    fun preferencesSurviveARefresh() = runTest {
        request { save(device, home.copy(language = Language.TR, notify = false)) }
        assertEquals(Language.TR, load(device).language)
        assertFalse(load(device).notify)
        assertEquals(0, device.changes)
    }

    @Test
    fun expiredLoginKeepsLocalAlertsWithoutCredentials() = runTest {
        request(HttpStatusCode.Unauthorized)
        assertEquals(SyncStatus.EXPIRED, load(device).places.single().feed.status)
        assertFalse(connected(device))
        assertEquals(2, device.alerts.size)
    }

    @Test
    fun delayedAlertsDiscloseStaleData() {
        val old =
            place.copy(feed = Feed(schedule.copy(checkedAt = now - STALE_MS), SyncStatus.FRESH))
        val alerts = home.copy(places = listOf(old)).alerts(now)
        assertTrue(alerts.first().body.contains(Words(home.language).stale))
    }

    @Test
    fun onlyAnAcceptedBackgroundRefreshRecordsSuccess() = runTest {
        save(device, home)
        var status = HttpStatusCode.ServiceUnavailable
        HttpClient(MockEngine { respond("""{"status":200,"data":[]}""", status) }).use { client ->
            val service = Provider(client)
            syncWith(device, service, background = true)
            assertNull(load(device).places.single().lastBackgroundSync)
            assertEquals(2, device.alerts.size)
            status = HttpStatusCode.OK
            syncWith(device, service)
            assertNull(load(device).places.single().lastBackgroundSync)
            syncWith(device, service, background = true)
            val saved = load(device).places.single()
            assertEquals(saved.feed.schedule?.checkedAt, assertNotNull(saved.lastBackgroundSync))
            status = HttpStatusCode.ServiceUnavailable
            syncWith(device, service, background = true)
            assertEquals(saved.lastBackgroundSync, load(device).places.single().lastBackgroundSync)
            save(device, home.reset())
            assertTrue(load(device).places.isEmpty())
        }
    }
}
