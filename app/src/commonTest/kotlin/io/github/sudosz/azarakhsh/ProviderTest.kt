package io.github.sudosz.azarakhsh

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.*
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import kotlin.test.*
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

class ProviderTest {
    private val now = dayStart(LocalDate(2026, 7, 14))

    private fun service(body: String, status: HttpStatusCode = HttpStatusCode.OK) =
        Provider(
            HttpClient(
                MockEngine { request ->
                    assertEquals("uiapi.saapa.ir", request.url.host)
                    assertTrue(request.url.parameters.isEmpty())
                    respond(body, status)
                },
            ),
        )

    @Test
    fun normalizesPersianAndArabicDigits() {
        assertEquals("09123456789", digits("۰۹۱۲۳٤٥٦٧٨٩"))
    }

    @Test
    fun readsOvernightWindowInTehran() = runTest {
        val response =
            """{"status":200,"data":[{"outage_number":7,"outage_date":"۱۴۰۵/۰۴/۲۳","outage_start_time":"23:30","outage_stop_time":"01:00","is_planned":true}]}"""
        val result = service(response).fetch(Account("sample", "0".repeat(13)), now)
        val window = assertIs<Update.Snapshot>(result).schedule.outages.single()
        assertEquals(now + 1410 * 60000L, window.start)
        assertEquals(90 * 60000L, window.end - window.start)
    }

    @Test
    fun malformedOrPartialResponsesAreNotCancellations() = runTest {
        for (invalid in
            listOf(
                "{}",
                "offline",
                """{"status":200,"data":[{}]}""",
                """{"status":200,"data":[],"partial":true}""",
                """{"status":500,"data":[]}""",
            )) {
            assertEquals(
                Update.Failed,
                service(invalid).fetch(Account("sample", "0".repeat(13)), now),
            )
        }
    }

    @Test
    fun expiredLoginIsNotAnEmptySchedule() = runTest {
        assertEquals(
            Update.Expired,
            service("", HttpStatusCode.Unauthorized).fetch(Account("sample", "0".repeat(13)), now),
        )
    }

    @Test
    fun signingInSendsTheSessionOnlyWithTheScheduleRequest() = runTest {
        val seen = mutableListOf<String>()
        HttpClient(
                MockEngine { request ->
                    val path = request.url.encodedPath
                    seen += path
                    assertTrue(request.url.parameters.isEmpty())
                    val authorization = request.headers["Authorization"]
                    if (path.startsWith("/api/otp/")) assertNull(authorization)
                    when (path) {
                        "/api/otp/sendCode" -> respond("""{"status":200}""")
                        "/api/otp/verifyCode" ->
                            respond("""{"status":200,"data":{"Token":"sample"}}""")
                        "/api/ebills/PlannedBlackoutsReport" -> {
                            assertEquals("Bearer sample", authorization)
                            respond("""{"status":200,"data":[]}""")
                        }
                        else -> fail("Unexpected request")
                    }
                },
            )
            .use { client ->
                val api = Provider(client)
                val phone = "09" + "0".repeat(9)
                api.sendCode(phone)
                val account = Account(api.verify(phone, "123456"), "0".repeat(13))
                assertIs<Update.Snapshot>(api.fetch(account, now))
            }
        assertEquals(3, seen.size)
    }

    @Test
    fun schedulePostSendsExactJsonAndHeaders() = runTest {
        val bill = "0000000000001"
        val token = "sample-token"
        var body = ""
        HttpClient(
                MockEngine { request ->
                    assertEquals(HttpMethod.Post, request.method)
                    assertEquals(
                        "https://uiapi.saapa.ir/api/ebills/PlannedBlackoutsReport",
                        request.url.toString(),
                    )
                    assertEquals(
                        ContentType.Application.Json,
                        request.body.contentType?.withoutParameters(),
                    )
                    assertEquals("application/json", request.headers[HttpHeaders.Accept])
                    assertEquals("Bearer $token", request.headers[HttpHeaders.Authorization])
                    body = request.body.toByteArray().decodeToString()
                    respond("""{"status":200,"data":[]}""")
                },
            )
            .use { client ->
                val result = Provider(client).fetchDetailed(Account(token, bill), now)
                assertNull(result.issue)
                assertIs<Update.Snapshot>(result.update)
            }
        assertEquals(
            buildJsonObject {
                put("bill_id", bill)
                put("from_date", "1405/04/23")
                put("to_date", "1405/04/28")
            },
            Json.parseToJsonElement(body),
        )
    }

    @Test
    fun lastNightOfCoverageCanCrossMidnight() = runTest {
        val response =
            """{"status":200,"data":[{"outage_number":7,"outage_date":"1405/04/28","outage_start_time":"23:30","outage_stop_time":"01:00","is_planned":true}]}"""
        val result = service(response).fetch(Account("sample", "0".repeat(13)), now)
        assertEquals(2, plan(reconcile(Feed(), result), now, setOf(5, 30)).size)
    }

    @Test
    fun validationUsesOnlyRecognizedReasonsAndNeverAcceptsRejectedData() = runTest {
        val account = Account("sample", "0".repeat(13))
        suspend fun check(
            body: String,
            issue: FetchIssue,
            status: HttpStatusCode = HttpStatusCode.BadRequest,
        ) {
            val result = service(body, status).fetchDetailed(account, now)
            assertEquals(
                FetchResult(
                    if (issue == FetchIssue.SESSION) Update.Expired else Update.Failed,
                    issue,
                ),
                result,
            )
        }
        check("""{"status":200,"data":[]}""", FetchIssue.REQUEST)
        check(
            """{"status":400,"error":[{"ErrorCode":400,"ErrorMsg":"فیلد شناسه قبض نامعتبر است"}]}""",
            FetchIssue.BILL,
        )
        check(
            """{"status":422,"message":"تاریخ شروع نامعتبر است"}""",
            FetchIssue.DATE_RANGE,
            HttpStatusCode.OK,
        )
        check("""{"error":[{"ErrorCode":400},{"ErrorCode":"561"}]}""", FetchIssue.SESSION)
        check(
            """{"status":200,"error":[{"ErrorCode":429}]}""",
            FetchIssue.RATE_LIMIT,
            HttpStatusCode.OK,
        )
        check(
            """{"status":400,"message":"bill_id"}""",
            FetchIssue.SESSION,
            HttpStatusCode.Unauthorized,
        )
        check("""{"error":"unknown"}""", FetchIssue.REQUEST, HttpStatusCode.UnprocessableEntity)
    }

    @Test
    fun detailedFailuresAreTyped() = runTest {
        val account = Account("sample", "0".repeat(13))
        assertEquals(
            FetchResult(Update.Expired, FetchIssue.SESSION),
            service("", HttpStatusCode.Unauthorized).fetchDetailed(account, now),
        )
        assertEquals(
            FetchResult(Update.Expired, FetchIssue.SESSION),
            service("", HttpStatusCode.Forbidden).fetchDetailed(account, now),
        )
        assertEquals(
            FetchIssue.REQUEST,
            service("", HttpStatusCode.BadRequest).fetchDetailed(account, now).issue,
        )
        assertEquals(
            FetchIssue.RATE_LIMIT,
            service("", HttpStatusCode.TooManyRequests).fetchDetailed(account, now).issue,
        )
        assertEquals(
            FetchIssue.SERVER,
            service("", HttpStatusCode.InternalServerError).fetchDetailed(account, now).issue,
        )
        assertEquals(
            FetchIssue.SERVER,
            service("""{"status":500,"data":[]}""").fetchDetailed(account, now).issue,
        )
        assertEquals(
            FetchIssue.FORMAT,
            service("offline").fetchDetailed(account, now).issue,
        )
        assertEquals(
            FetchIssue.FORMAT,
            service("""{"status":200,"data":{}}""").fetchDetailed(account, now).issue,
        )
        assertEquals(
            FetchResult(Update.Failed, FetchIssue.TIMEOUT),
            Provider(HttpClient(MockEngine { throw HttpRequestTimeoutException(it) }))
                .fetchDetailed(account, now),
        )
        assertEquals(
            FetchResult(Update.Failed, FetchIssue.NETWORK),
            Provider(HttpClient(MockEngine { throw IllegalStateException("offline") }))
                .fetchDetailed(account, now),
        )
    }

    @Test
    fun mixedRowsKeepSafeOutagesAsIncompletePartial() = runTest {
        val body =
            """{"status":200,"data":[
                {"is_planned":true,"outage_number":7,"outage_date":"1405/04/23","outage_start_time":"13:00","outage_stop_time":"15:00"},
                {"is_planned":true,"outage_number":8,"outage_date":"1405/04/23","outage_start_time":"bad","outage_stop_time":"15:00"},
                {"is_planned":true,"outage_number":9,"outage_date":"1405/05/10","outage_start_time":"13:00","outage_stop_time":"15:00"}
            ]}"""
        val account = Account("sample", "0".repeat(13))
        val result = service(body).fetchDetailed(account, now)
        assertEquals(FetchIssue.PARTIAL, result.issue)
        val snapshot = assertIs<Update.Snapshot>(result.update)
        assertFalse(snapshot.complete)
        assertEquals(listOf("2026-07-14-7"), snapshot.schedule.outages.map { it.id })
        assertEquals(snapshot, service(body).fetch(account, now))
    }

    @Test
    fun ambiguousUnplannedRowsNeverBecomeNoOutage() = runTest {
        val account = Account("sample", "0".repeat(13))
        val unplanned =
            """{"status":200,"data":[
                {"is_planned":false,"outage_number":7,"outage_date":"1405/04/23","outage_start_time":"13:00","outage_stop_time":"15:00"}
            ]}"""
        assertEquals(
            FetchResult(Update.Failed, FetchIssue.PARTIAL),
            service(unplanned).fetchDetailed(account, now),
        )
        val mixed =
            """{"status":200,"data":[
                {"is_planned":false,"outage_number":7,"outage_date":"1405/04/23","outage_start_time":"13:00","outage_stop_time":"15:00"},
                {"is_planned":true,"outage_number":8,"outage_date":"1405/04/23","outage_start_time":"13:00","outage_stop_time":"15:00"}
            ]}"""
        val result = service(mixed).fetchDetailed(account, now)
        assertEquals(FetchIssue.PARTIAL, result.issue)
        val snapshot = assertIs<Update.Snapshot>(result.update)
        assertFalse(snapshot.complete)
        assertEquals(listOf("2026-07-14-8"), snapshot.schedule.outages.map { it.id })
        assertEquals(
            FetchIssue.FORMAT,
            service("""{"status":200,"data":[{}]}""").fetchDetailed(account, now).issue,
        )
    }

    @Test
    fun readsSafeAlternateTimeFields() = runTest {
        val body =
            """{"status":200,"data":[
                {"is_planned":true,"outage_number":1,"outage_date":"1405/04/23","outage_time":"08:30","outage_stop_time":"09:45"},
                {"is_planned":true,"outage_number":2,"outage_date":"1405/04/23","outage_start_time":"23:30:00","outage_end_time":"24:00"},
                {"is_planned":true,"outage_number":3,"outage_date":"۱۴۰۵/۰۴/۲۳","start_time":"10:00","end_time":"11:00"}
            ]}"""
        val result = service(body).fetchDetailed(Account("sample", "0".repeat(13)), now)
        assertNull(result.issue)
        val snapshot = assertIs<Update.Snapshot>(result.update)
        assertTrue(snapshot.complete)
        val byId = snapshot.schedule.outages.associateBy { it.id }
        val first = byId.getValue("2026-07-14-1")
        assertEquals(now + 8 * 3600000 + 30 * 60000, first.start)
        assertEquals(75 * 60000L, first.end - first.start)
        val second = byId.getValue("2026-07-14-2")
        assertEquals(now + 23 * 3600000 + 30 * 60000, second.start)
        assertEquals(30 * 60000L, second.end - second.start)
        assertEquals(now + 10 * 3600000, byId.getValue("2026-07-14-3").start)
    }

    @Test
    fun explicitPartialKeepsSafeRowsIncomplete() = runTest {
        val account = Account("sample", "0".repeat(13))
        val body =
            """{"status":200,"partial":true,"data":[
                {"is_planned":true,"outage_number":7,"outage_date":"1405/04/23","outage_start_time":"13:00","outage_stop_time":"15:00"}
            ]}"""
        val result = service(body).fetchDetailed(account, now)
        assertEquals(FetchIssue.PARTIAL, result.issue)
        val snapshot = assertIs<Update.Snapshot>(result.update)
        assertFalse(snapshot.complete)
        assertEquals(listOf("2026-07-14-7"), snapshot.schedule.outages.map { it.id })
        assertEquals(
            FetchResult(Update.Failed, FetchIssue.PARTIAL),
            service("""{"status":200,"data":[],"partial":true}""").fetchDetailed(account, now),
        )
    }

    @Test
    fun incompleteSnapshotsDoNotCancelCachedOutages() = runTest {
        val cachedOutage = Outage("cached", now + 3_600_000, now + 7_200_000)
        val cached =
            Feed(
                Schedule(1, now, now, now + 86_400_000L, listOf(cachedOutage)),
                SyncStatus.FRESH,
            )
        val account = Account("sample", "0".repeat(13))
        val unplanned =
            """{"status":200,"data":[
                {"is_planned":false,"outage_number":7,"outage_date":"1405/04/23","outage_start_time":"13:00","outage_stop_time":"15:00"}
            ]}"""
        val failed = reconcile(cached, service(unplanned).fetchDetailed(account, now).update)
        assertEquals(SyncStatus.STALE, failed.status)
        assertEquals(listOf(cachedOutage), failed.schedule?.outages)
        val mixed =
            """{"status":200,"data":[
                {"is_planned":false,"outage_number":7,"outage_date":"1405/04/23","outage_start_time":"13:00","outage_stop_time":"15:00"},
                {"is_planned":true,"outage_number":8,"outage_date":"1405/04/23","outage_start_time":"13:00","outage_stop_time":"15:00"}
            ]}"""
        val merged = reconcile(cached, service(mixed).fetchDetailed(account, now).update)
        assertEquals(SyncStatus.FRESH, merged.status)
        assertEquals(
            setOf("cached", "2026-07-14-8"),
            merged.schedule?.outages?.map { it.id }?.toSet(),
        )
    }
}
