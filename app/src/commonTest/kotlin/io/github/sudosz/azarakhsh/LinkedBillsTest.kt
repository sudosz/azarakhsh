package io.github.sudosz.azarakhsh

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.*
import io.ktor.http.*
import kotlin.test.*
import kotlinx.coroutines.test.runTest

class LinkedBillsTest {
    private val id = "0000000000001"
    private val account = Account("sample", id)

    @Test
    fun listsOnlyTheSignedInCustomersValidDistinctBills() = runTest {
        HttpClient(
                MockEngine { request ->
                    assertEquals(HttpMethod.Get, request.method)
                    assertEquals(
                        "https://uiapi.saapa.ir/api/ebills/GetBills",
                        request.url.toString(),
                    )
                    assertEquals("Bearer sample", request.headers[HttpHeaders.Authorization])
                    respond(
                        """{"status":200,"data":{"user_data":{"first_name":"Private"},"bill_data":[
                {"bill_identifier":"۰۰۰۰۰۰۰۰۰۰۰۰۱","bill_title":" Home ","site_address":"Private"},
                {"bill_identifier":"$id","bill_title":"Duplicate"},
                {"bill_identifier":1234567890123,"bill_title":null},
                {"bill_identifier":"1234"},null,{"bill_identifier":"123456789012x"}
            ]}}""",
                    )
                },
            )
            .use {
                val flow = Connection(Provider(it), account)
                assertEquals(Connection.Stage.BILL, flow.stage)
                val bills = flow.linkedBills()
                assertEquals(listOf(id, "1234567890123"), bills.map { it.id })
                assertEquals(listOf("Home", null), bills.map { it.title })
                assertFalse(bills.toString().contains(id))
                flow.reset()
                assertFailsWith<IllegalStateException> { flow.linkedBills() }
            }
    }

    @Test
    fun lookupFailureAllowsManualEntryWithoutAnotherSms() = runTest {
        HttpClient(
                MockEngine { request ->
                    if (request.method == HttpMethod.Get)
                        respond("offline", HttpStatusCode.ServiceUnavailable)
                    else respond("""{"status":200,"data":[]}""")
                },
            )
            .use {
                val flow = Connection(Provider(it), account)
                assertFails { flow.linkedBills() }
                assertFailsWith<IllegalArgumentException> { flow.connect("123") }
                assertEquals(id, flow.connect(id)?.account?.bill)
                assertEquals(Connection.Stage.PHONE, flow.stage)
            }
    }

    @Test
    fun newSessionFetchesOnlyTheSelectedBillsSchedule() = runTest {
        var requests = 0
        HttpClient(
                MockEngine { request ->
                    requests++
                    when (request.url.encodedPath.substringAfterLast('/')) {
                        "sendCode" -> respond("""{"status":200}""")
                        "verifyCode" -> respond("""{"status":200,"data":{"Token":"sample"}}""")
                        "GetBills" ->
                            respond(
                                """{"status":200,"data":{"bill_data":[{"bill_identifier":"$id"},{"bill_identifier":"0000000000002"}]}}""",
                            )
                        "PlannedBlackoutsReport" -> {
                            val body = request.body.toByteArray().decodeToString()
                            assertTrue(body.contains("0000000000002"))
                            assertFalse(body.contains(id))
                            respond("""{"status":200,"data":[]}""")
                        }
                        else -> fail("Unexpected request")
                    }
                },
            )
            .use {
                val flow = Connection(Provider(it))
                flow.request("09" + "0".repeat(9))
                flow.verify("123456")
                val bills = flow.linkedBills()
                assertEquals(3, requests)
                assertEquals(bills.last().id, flow.connect(bills.last().id)?.account?.bill)
                assertEquals(4, requests)
            }
    }

    @Test
    fun unauthorizedLookupClearsVerification() = runTest {
        HttpClient(MockEngine { respond("", HttpStatusCode.Unauthorized) }).use {
            val flow = Connection(Provider(it), account)
            assertFails { flow.linkedBills() }
            assertEquals(Connection.Stage.PHONE, flow.stage)
            assertFailsWith<IllegalStateException> { flow.connect(id) }
        }
    }

    @Test
    fun validEmptyBillListIsAcceptedButMalformedLookupFails() = runTest {
        HttpClient(MockEngine { respond("""{"status":200,"error":[],"data":{"bill_data":[]}}""") })
            .use { client ->
                val flow = Connection(Provider(client), account)
                assertEquals(emptyList(), flow.linkedBills())
                assertEquals(Connection.Stage.BILL, flow.stage)
            }
        val malformed =
            listOf(
                "offline",
                """{"status":200}""",
                """{"status":200,"data":{}}""",
                """{"status":200,"data":{"bill_data":"not-a-list"}}""",
                """{"status":200,"data":{"bill_data":null}}""",
            )
        for (body in malformed) {
            HttpClient(MockEngine { respond(body) }).use { client ->
                val flow = Connection(Provider(client), account)
                assertFails { flow.linkedBills() }
                assertEquals(Connection.Stage.BILL, flow.stage)
            }
        }
    }

    @Test
    fun explicitResetAfterVerificationDropsTheSessionWithoutNetworkCalls() = runTest {
        val paths = mutableListOf<String>()
        HttpClient(
                MockEngine { request ->
                    paths += request.url.encodedPath.substringAfterLast('/')
                    when (paths.last()) {
                        "sendCode" -> respond("""{"status":200}""")
                        "verifyCode" -> respond("""{"status":200,"data":{"Token":"sample"}}""")
                        else -> fail("Unexpected request")
                    }
                },
            )
            .use { client ->
                val flow = Connection(Provider(client))
                flow.request("09" + "0".repeat(9))
                flow.verify("123456")
                assertEquals(Connection.Stage.BILL, flow.stage)
                flow.reset()
                assertEquals(Connection.Stage.PHONE, flow.stage)
                assertFailsWith<IllegalStateException> { flow.linkedBills() }
                assertFailsWith<IllegalStateException> { flow.connect(id) }
                assertEquals(listOf("sendCode", "verifyCode"), paths)
            }
    }

    @Test
    fun incorrectVerificationResponsesDoNotGrantBillAccessAndAllowRetry() = runTest {
        val responses =
            listOf(
                "offline",
                """{"status":200}""",
                """{"status":200,"data":{}}""",
                """{"status":200,"data":{"Token":""}}""",
                """{"status":200,"data":{"Token":"bad token"}}""",
                """{"status":200,"data":{"Token":"bad\u0000token"}}""",
                """{"status":200,"error":[{"ErrorCode":1}],"data":{"Token":"sample"}}""",
                """{"status":200,"error":true,"data":{"Token":"sample"}}""",
                """{"status":500,"data":{"Token":"sample"}}""",
                """{"status":200,"data":{"Token":"final"}}""",
            )
        var verifyCalls = 0
        HttpClient(
                MockEngine { request ->
                    when (request.url.encodedPath.substringAfterLast('/')) {
                        "sendCode" -> respond("""{"status":200}""")
                        "verifyCode" -> respond(responses[verifyCalls++])
                        "GetBills" -> {
                            assertEquals("Bearer final", request.headers[HttpHeaders.Authorization])
                            respond("""{"status":200,"error":[],"data":{"bill_data":[]}}""")
                        }
                        else -> fail("Unexpected request")
                    }
                },
            )
            .use { client ->
                val flow = Connection(Provider(client))
                flow.request("09" + "0".repeat(9))
                while (verifyCalls < responses.lastIndex) {
                    assertFails { flow.verify("123456") }
                    assertEquals(Connection.Stage.CODE, flow.stage)
                }
                assertFailsWith<IllegalStateException> { flow.linkedBills() }
                assertFailsWith<IllegalStateException> { flow.connect(id) }
                flow.verify("123456")
                assertEquals(Connection.Stage.BILL, flow.stage)
                assertEquals(emptyList(), flow.linkedBills())
                assertEquals(responses.size, verifyCalls)
            }
    }

    @Test
    fun linkedBillsKeepsOnlySanitizedIdsAndTitlesFromTheAccountResponse() = runTest {
        val longTitle = "A".repeat(70)
        val body =
            "{\"status\":200,\"data\":{\"user_data\":{\"first_name\":\"Secret\",\"last_name\":\"Person\",\"national_code\":\"1234567890\",\"mobile_number\":\"09120000000\"},\"bill_data\":[{\"bill_identifier\":\"$id\",\"bill_title\":\"\\u0000Home\\u202E\\n\",\"site_address\":\"Private address\",\"debt\":999,\"is_paid\":false},{\"bill_identifier\":\"0000000000002\",\"bill_title\":\"  $longTitle  \"},{\"bill_identifier\":\"0000000000003\",\"bill_title\":\"\\u0000\\u202E\"},{\"bill_identifier\":\"0000000000004\",\"bill_title\":\"   \"}]}}"
        HttpClient(MockEngine { respond(body) }).use { client ->
            val bills = Connection(Provider(client), account).linkedBills()
            assertEquals(
                listOf(id, "0000000000002", "0000000000003", "0000000000004"),
                bills.map { it.id },
            )
            assertEquals(listOf("Home", "A".repeat(60), null, null), bills.map { it.title })
            val text = bills.toString()
            assertFalse(text.contains("Home"))
            assertFalse(text.contains("Secret"))
            assertFalse(text.contains("Private"))
            assertFalse(text.contains("1234567890"))
            assertFalse(text.contains("09120000000"))
        }
    }
}
