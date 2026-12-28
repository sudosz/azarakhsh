package io.github.sudosz.azarakhsh

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

class SignInContractTest {
    private val phone = "09" + "0".repeat(9)
    private val bill = "0".repeat(12) + "1"

    private data class VerifyRejection(
        val status: HttpStatusCode,
        val body: String,
        val throwsExpired: Boolean,
    )

    @Test
    fun verifyPreservesFourToEightDigitCodesIncludingLeadingZeroes() = runTest {
        val codes = listOf("0000", "0042", "00123", "001234", "0001234", "00001234")
        for (code in codes) {
            val paths = mutableListOf<String>()
            var sendBody = ""
            var verifyBody = ""
            val token = "token-$code"
            HttpClient(
                    MockEngine { request ->
                        val path = request.url.encodedPath
                        paths += path
                        assertTrue(request.url.parameters.isEmpty())
                        assertEquals("application/json", request.headers[HttpHeaders.Accept])
                        when (path) {
                            "/api/otp/sendCode" -> {
                                assertEquals(HttpMethod.Post, request.method)
                                assertEquals(
                                    "https://uiapi.saapa.ir/api/otp/sendCode",
                                    request.url.toString(),
                                )
                                assertEquals(
                                    ContentType.Application.Json,
                                    request.body.contentType?.withoutParameters(),
                                )
                                assertNull(request.headers[HttpHeaders.Authorization])
                                sendBody = request.body.toByteArray().decodeToString()
                                respond("""{"status":200}""")
                            }
                            "/api/otp/verifyCode" -> {
                                assertEquals(HttpMethod.Post, request.method)
                                assertEquals(
                                    "https://uiapi.saapa.ir/api/otp/verifyCode",
                                    request.url.toString(),
                                )
                                assertEquals(
                                    ContentType.Application.Json,
                                    request.body.contentType?.withoutParameters(),
                                )
                                assertNull(request.headers[HttpHeaders.Authorization])
                                verifyBody = request.body.toByteArray().decodeToString()
                                respond("""{"status":200,"data":{"Token":"$token"}}""")
                            }
                            "/api/ebills/GetBills" -> {
                                assertEquals(HttpMethod.Get, request.method)
                                assertEquals(
                                    "https://uiapi.saapa.ir/api/ebills/GetBills",
                                    request.url.toString(),
                                )
                                assertEquals(
                                    "Bearer $token",
                                    request.headers[HttpHeaders.Authorization],
                                )
                                respond("""{"status":200,"data":{"bill_data":[]}}""")
                            }
                            else -> fail("Unexpected request: $path")
                        }
                    },
                )
                .use { client ->
                    val flow = Connection(Provider(client))
                    flow.request(phone)
                    assertEquals(Connection.Stage.CODE, flow.stage)
                    flow.verify(code)
                    assertEquals(Connection.Stage.BILL, flow.stage)
                    assertEquals(emptyList(), flow.linkedBills())
                }
            assertEquals(
                listOf("/api/otp/sendCode", "/api/otp/verifyCode", "/api/ebills/GetBills"),
                paths,
            )
            assertEquals(
                buildJsonObject { put("mobile", phone) },
                Json.parseToJsonElement(sendBody),
            )
            val verifyJson = Json.parseToJsonElement(verifyBody).jsonObject
            assertEquals(
                buildJsonObject {
                    put("mobile", phone)
                    put("code", code)
                    put("request_source", 5)
                },
                verifyJson,
            )
            assertTrue(verifyJson.getValue("code").jsonPrimitive.isString)
        }
    }

    @Test
    fun rejectsCodesOutsideFourToEightDigitsWithoutRequests() = runTest {
        val invalid =
            listOf(
                "",
                "0",
                "123",
                "000",
                "123456789",
                "000012345",
                " 1234",
                "1234 ",
                "12a4",
                "12-34",
                "۱۲۳۴",
            )
        var directRequests = 0
        HttpClient(
                MockEngine {
                    directRequests++
                    fail("Unexpected request")
                },
            )
            .use { client ->
                val api = Provider(client)
                for (code in invalid) {
                    assertFailsWith<IllegalArgumentException> { api.verify(phone, code) }
                }
            }
        assertEquals(0, directRequests)

        val paths = mutableListOf<String>()
        var verifyBody = ""
        HttpClient(
                MockEngine { request ->
                    val path = request.url.encodedPath
                    paths += path
                    when (path) {
                        "/api/otp/sendCode" -> respond("""{"status":200}""")
                        "/api/otp/verifyCode" -> {
                            verifyBody = request.body.toByteArray().decodeToString()
                            respond("""{"status":200,"data":{"Token":"recovered-token"}}""")
                        }
                        else -> fail("Unexpected request: $path")
                    }
                },
            )
            .use { client ->
                val flow = Connection(Provider(client))
                flow.request(phone)
                assertEquals(Connection.Stage.CODE, flow.stage)
                for (code in invalid) {
                    assertFailsWith<IllegalArgumentException> { flow.verify(code) }
                    assertEquals(Connection.Stage.CODE, flow.stage)
                }
                assertFailsWith<IllegalStateException> { flow.linkedBills() }
                assertEquals(listOf("/api/otp/sendCode"), paths)
                flow.verify("0042")
                assertEquals(Connection.Stage.BILL, flow.stage)
            }
        assertEquals(listOf("/api/otp/sendCode", "/api/otp/verifyCode"), paths)
        val sentCode =
            Json.parseToJsonElement(verifyBody).jsonObject.getValue("code").jsonPrimitive.content
        assertEquals("0042", sentCode)
    }

    @Test
    fun authenticatedLinkedBillsSessionExpiryResetsToPhoneAndAllowsNewSignIn() = runTest {
        for (expiryStatus in listOf(HttpStatusCode.Unauthorized, HttpStatusCode.Forbidden)) {
            val requests = mutableListOf<Pair<String, String?>>()
            var session = 1
            var billCalls = 0
            HttpClient(
                    MockEngine { request ->
                        val path = request.url.encodedPath
                        val auth = request.headers[HttpHeaders.Authorization]
                        requests += path to auth
                        assertTrue(request.url.parameters.isEmpty())
                        when (path) {
                            "/api/otp/sendCode" -> {
                                assertNull(auth)
                                respond("""{"status":200}""")
                            }
                            "/api/otp/verifyCode" -> {
                                assertNull(auth)
                                val token = if (session == 1) "expired-token" else "fresh-token"
                                respond("""{"status":200,"data":{"Token":"$token"}}""")
                            }
                            "/api/ebills/GetBills" -> {
                                billCalls++
                                when (billCalls) {
                                    1 -> {
                                        assertEquals("Bearer expired-token", auth)
                                        respond(
                                            """{"status":200,"data":{"bill_data":[{"bill_identifier":"$bill","bill_title":"Home"}]}}""",
                                        )
                                    }
                                    2 -> {
                                        assertEquals("Bearer expired-token", auth)
                                        respond("", expiryStatus)
                                    }
                                    3 -> {
                                        assertEquals("Bearer fresh-token", auth)
                                        respond(
                                            """{"status":200,"data":{"bill_data":[{"bill_identifier":"$bill","bill_title":"Home"}]}}""",
                                        )
                                    }
                                    else -> fail("Unexpected GetBills request")
                                }
                            }
                            else -> fail("Unexpected request: $path")
                        }
                    },
                )
                .use { client ->
                    val flow = Connection(Provider(client))
                    flow.request(phone)
                    assertEquals(Connection.Stage.CODE, flow.stage)
                    flow.verify("0042")
                    assertEquals(Connection.Stage.BILL, flow.stage)
                    val initial = flow.linkedBills()
                    assertEquals(listOf(bill), initial.map { it.id })
                    assertEquals(listOf("Home"), initial.map { it.title })
                    assertEquals(1, flow.pendingHomes(setOf(bill)).size)

                    assertFailsWith<ExpiredLogin> { flow.linkedBills() }
                    assertEquals(Connection.Stage.PHONE, flow.stage)
                    assertTrue(flow.pendingHomes(setOf(bill)).isEmpty())
                    assertFailsWith<IllegalStateException> { flow.linkedBills() }
                    assertFailsWith<IllegalStateException> { flow.connect(bill) }
                    assertFailsWith<IllegalStateException> { flow.verify("0042") }
                    assertEquals(4, requests.size)

                    session = 2
                    flow.request(phone)
                    assertEquals(Connection.Stage.CODE, flow.stage)
                    flow.verify("0001234")
                    assertEquals(Connection.Stage.BILL, flow.stage)
                    val renewed = flow.linkedBills()
                    assertEquals(listOf(bill), renewed.map { it.id })
                    assertEquals(listOf("Home"), renewed.map { it.title })
                }
            assertEquals(
                listOf(
                    "/api/otp/sendCode" to null,
                    "/api/otp/verifyCode" to null,
                    "/api/ebills/GetBills" to "Bearer expired-token",
                    "/api/ebills/GetBills" to "Bearer expired-token",
                    "/api/otp/sendCode" to null,
                    "/api/otp/verifyCode" to null,
                    "/api/ebills/GetBills" to "Bearer fresh-token",
                ),
                requests,
            )
        }
    }

    @Test
    fun wrongCodeKeepsCodeStageAndRetriesWithoutResendingSms() = runTest {
        val rejections =
            listOf(
                VerifyRejection(
                    HttpStatusCode.BadRequest,
                    """{"status":400,"error":[{"ErrorCode":400,"ErrorMsg":"wrong"}]}""",
                    throwsExpired = false,
                ),
                VerifyRejection(
                    HttpStatusCode.OK,
                    """{"status":400,"message":"wrong"}""",
                    throwsExpired = false,
                ),
                VerifyRejection(
                    HttpStatusCode.OK,
                    """{"status":200,"error":[{"ErrorCode":1}]}""",
                    throwsExpired = false,
                ),
                VerifyRejection(HttpStatusCode.Unauthorized, "", throwsExpired = true),
                VerifyRejection(HttpStatusCode.Forbidden, "", throwsExpired = true),
            )
        val requests = mutableListOf<Pair<String, String?>>()
        val sentCodes = mutableListOf<String>()
        var verifyCalls = 0
        HttpClient(
                MockEngine { request ->
                    val path = request.url.encodedPath
                    val auth = request.headers[HttpHeaders.Authorization]
                    requests += path to auth
                    assertTrue(request.url.parameters.isEmpty())
                    when (path) {
                        "/api/otp/sendCode" -> {
                            assertNull(auth)
                            respond("""{"status":200}""")
                        }
                        "/api/otp/verifyCode" -> {
                            assertNull(auth)
                            val body = request.body.toByteArray().decodeToString()
                            val code =
                                Json.parseToJsonElement(body)
                                    .jsonObject
                                    .getValue("code")
                                    .jsonPrimitive
                            assertTrue(code.isString)
                            sentCodes += code.content
                            if (verifyCalls < rejections.size) {
                                val rejection = rejections[verifyCalls++]
                                respond(rejection.body, rejection.status)
                            } else {
                                respond("""{"status":200,"data":{"Token":"verified-token"}}""")
                            }
                        }
                        "/api/ebills/GetBills" -> {
                            assertEquals("Bearer verified-token", auth)
                            respond(
                                """{"status":200,"data":{"bill_data":[{"bill_identifier":"$bill"}]}}""",
                            )
                        }
                        else -> fail("Unexpected request: $path")
                    }
                },
            )
            .use { client ->
                val flow = Connection(Provider(client))
                flow.request(phone)
                assertEquals(Connection.Stage.CODE, flow.stage)
                for ((index, rejection) in rejections.withIndex()) {
                    val code = "000$index"
                    if (rejection.throwsExpired) {
                        assertFailsWith<ExpiredLogin> { flow.verify(code) }
                    } else {
                        assertFailsWith<IllegalArgumentException> { flow.verify(code) }
                    }
                    assertEquals(Connection.Stage.CODE, flow.stage)
                    assertFailsWith<IllegalStateException> { flow.linkedBills() }
                    assertFailsWith<IllegalStateException> { flow.connect(bill) }
                }
                flow.verify("001234")
                assertEquals(Connection.Stage.BILL, flow.stage)
                assertEquals(listOf(bill), flow.linkedBills().map { it.id })
            }
        assertEquals(listOf("0000", "0001", "0002", "0003", "0004", "001234"), sentCodes)
        assertEquals(
            listOf(
                "/api/otp/sendCode" to null,
                "/api/otp/verifyCode" to null,
                "/api/otp/verifyCode" to null,
                "/api/otp/verifyCode" to null,
                "/api/otp/verifyCode" to null,
                "/api/otp/verifyCode" to null,
                "/api/otp/verifyCode" to null,
                "/api/ebills/GetBills" to "Bearer verified-token",
            ),
            requests,
        )
    }
}
