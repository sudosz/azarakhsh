package io.github.sudosz.azarakhsh

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.*
import io.ktor.http.HttpStatusCode
import kotlin.test.*
import kotlinx.coroutines.test.runTest

class MultipleBillsTest {
    private val first = "0".repeat(13)
    private val second = "1".repeat(13)

    @Test
    fun pendingHomesRequireCurrentLinkedBillsAndNeverReplaceSavedAccounts() = runTest {
        var calls = 0
        HttpClient(
                MockEngine { request ->
                    calls++
                    assertTrue(request.url.encodedPath.endsWith("/GetBills"))
                    respond(
                        """{"status":200,"data":{"bill_data":[{"bill_identifier":"$first","bill_title":"Flat"}]}}""",
                    )
                },
            )
            .use {
                val flow = Connection(Provider(it), Account("sample", first))
                assertTrue(flow.pendingHomes(setOf(first)).isEmpty())
                flow.linkedBills()
                assertTrue(flow.pendingHomes(setOf(first, second)).isEmpty())
                val pending = flow.pendingHomes(setOf(first))
                val home = pending.single()
                assertEquals("Flat", home.name)
                assertEquals(SyncStatus.UNKNOWN, home.feed.status)
                assertNull(home.feed.schedule)
                assertEquals(first, home.billId)
                val old = Place(Feed(), account = Account("old", first), name = "Saved")
                assertSame(old, Household(places = listOf(old)).withHomes(pending).places.single())
                flow.reset()
                assertTrue(flow.pendingHomes(setOf(first)).isEmpty())
                assertEquals(1, calls)
            }
    }

    @Test
    fun retryFailedBillWithoutRecheckingSuccessOrSendingSms() = runTest {
        var count = 0
        HttpClient(
                MockEngine { request ->
                    count++
                    assertTrue(
                        request.body
                            .toByteArray()
                            .decodeToString()
                            .contains(if (count == 1) first else second),
                    )
                    if (count == 2) respond("", HttpStatusCode.ServiceUnavailable)
                    else respond("""{"status":200,"data":[]}""")
                },
            )
            .use {
                val flow = Connection(Provider(it), Account("sample", first))
                val batch = flow.connectSelected(linkedMapOf(first to "Flat", second to "Shop"))
                assertEquals(listOf(first), batch.homes.map { it.account?.bill })
                assertEquals(FetchIssue.SERVER, batch.failures[second])
                assertEquals(Connection.Stage.BILL, flow.stage)
                val retried = flow.connectSelected(mapOf(second to "Shop"))
                assertEquals("Shop", retried.homes.single().name)
                assertEquals(3, count)
            }
    }

    @Test
    fun mergeKeepsOtherAccountsAndCustomReminderOffsets() {
        val old = Place(Feed(), setOf(15), Account("old", first), name = "Dad")
        val extra = Place(Feed(), account = Account("other", second), name = "Flat")
        val state = Household(places = listOf(old, extra), notify = true)
        val replacement = Place(Feed(), account = Account("new", first), name = "Default title")
        val updated = state.withHomes(listOf(replacement))
        assertEquals(2, updated.places.size)
        assertEquals("new", updated.places[0].account?.token)
        assertEquals("Dad", updated.places[0].name)
        assertEquals(setOf(15), updated.places[0].offsets)
        assertSame(extra, updated.places[1])
        assertTrue(updated.notify)
        assertEquals(listOf(extra), updated.removeHome(0).places)
        assertEquals(updated.reset(), updated.removeHome(1).removeHome(0))
    }

    @Test
    fun upgradingFromBuildTwoDoesNotCreateADuplicateHome() {
        val saved =
            """{"places":[{"feed":{},"offsets":[60],"account":{"token":"old","bill":"$first"}}],"notify":true}"""
        val original = kotlinx.serialization.json.Json.decodeFromString<Household>(saved)
        val home = Place(Feed(), account = Account("new", first), name = "Garden")
        val updated = original.withHomes(listOf(home))
        assertEquals("Garden", updated.places.single().name)
        assertEquals(setOf(60), updated.places.single().offsets)
        assertTrue(updated.notify)
    }

    @Test
    fun rateLimitStopsRequestsForRemainingBills() = runTest {
        var count = 0
        HttpClient(
                MockEngine {
                    count++
                    respond("", HttpStatusCode.TooManyRequests)
                },
            )
            .use {
                val flow = Connection(Provider(it), Account("sample", first))
                val batch = flow.connectSelected(mapOf(first to "", second to ""))
                assertEquals(1, count)
                assertTrue(batch.homes.isEmpty())
                assertEquals(setOf(first, second), batch.failures.keys)
                assertTrue(batch.failures.values.all { it == FetchIssue.RATE_LIMIT })
            }
    }
}
