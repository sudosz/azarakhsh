package io.github.sudosz.azarakhsh

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlin.test.*

class ProviderTest {
    private val now = dayStart(LocalDate(2026, 7, 14))
    private fun service(body: String, status: HttpStatusCode = HttpStatusCode.OK) =
        Provider(HttpClient(MockEngine { request ->
            assertEquals("uiapi.saapa.ir", request.url.host)
            assertTrue(request.url.parameters.isEmpty())
            respond(body, status)
        }))

    @Test fun normalizesPersianAndArabicDigits() {
        assertEquals("09123456789", digits("۰۹۱۲۳٤٥٦٧٨٩"))
    }

    @Test fun readsOvernightWindowInTehran() = runTest {
        val response = """{"status":200,"data":[{"outage_number":7,"outage_date":"۱۴۰۵/۰۴/۲۳","outage_start_time":"23:30","outage_stop_time":"01:00","is_planned":true}]}"""
        val result = service(response).fetch(Account("sample", "0".repeat(13)), now)
        val window = assertIs<Update.Snapshot>(result).schedule.outages.single()
        assertEquals(now + 1410 * 60000L, window.start)
        assertEquals(90 * 60000L, window.end - window.start)
    }

    @Test fun malformedOrPartialResponsesAreNotCancellations() = runTest {
        for (invalid in listOf("{}", "offline", """{"status":200,"data":[{}]}""",
            """{"status":200,"data":[],"partial":true}""", """{"status":500,"data":[]}""")) {
            assertEquals(Update.Failed, service(invalid).fetch(Account("sample","0".repeat(13)),now))
        }
    }

    @Test fun expiredLoginIsNotAnEmptySchedule() = runTest {
        assertEquals(Update.Expired, service("", HttpStatusCode.Unauthorized).fetch(Account("sample","0".repeat(13)), now))
    }
}
