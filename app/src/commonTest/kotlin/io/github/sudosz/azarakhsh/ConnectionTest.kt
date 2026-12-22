package io.github.sudosz.azarakhsh

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlin.test.*
import kotlinx.coroutines.test.runTest

class ConnectionTest {
    private val phone = "09" + "0".repeat(9)
    private val bill = "0".repeat(13)

    @Test
    fun retryAfterScheduleFailureDoesNotReuseTheSmsCode() = runTest {
        val paths = mutableListOf<String>()
        HttpClient(
                MockEngine { request ->
                    paths += request.url.encodedPath
                    when (paths.size) {
                        1 -> respond("""{"status":200}""")
                        2 -> respond("""{"status":200,"data":{"Token":"sample"}}""")
                        3 -> respond("offline", HttpStatusCode.ServiceUnavailable)
                        4 -> respond("""{"status":200,"data":[]}""")
                        else -> fail("Unexpected request")
                    }
                },
            )
            .use { client ->
                val flow = Connection(Provider(client))
                flow.request(phone)
                flow.verify("123456")
                assertEquals(Connection.Stage.BILL, flow.stage)
                assertNull(flow.connect(bill))
                assertEquals(Connection.Stage.BILL, flow.stage)
                val home = assertNotNull(flow.connect(bill))
                assertEquals(SyncStatus.FRESH, home.feed.status)
                assertEquals(bill, home.account?.bill)
                assertEquals(paths[2], paths[3])
                assertEquals(4, paths.size)
            }
    }

    @Test
    fun expiredSessionRequiresANewCodeAndDiscardsTheOldAccount() = runTest {
        HttpClient(
                MockEngine { request ->
                    when (request.url.encodedPath.substringAfterLast('/')) {
                        "sendCode" -> respond("""{"status":200}""")
                        "verifyCode" -> respond("""{"status":200,"data":{"Token":"sample"}}""")
                        else -> respond("", HttpStatusCode.Unauthorized)
                    }
                },
            )
            .use { client ->
                val flow = Connection(Provider(client))
                flow.request(phone)
                assertEquals(Connection.Stage.CODE, flow.stage)
                flow.verify("123456")
                assertEquals(Connection.Stage.BILL, flow.stage)
                assertNull(flow.connect(bill))
                assertEquals(Connection.Stage.PHONE, flow.stage)
            }
    }
}
