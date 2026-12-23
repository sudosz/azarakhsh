package io.github.sudosz.azarakhsh

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import java.net.SocketTimeoutException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.test.runTest

class ProviderTimeoutTest {
    @Test
    fun diagnosticsOnlyExposeFixedTransportCategories() {
        assertEquals("DNS", transportCategory(Exception(java.net.UnknownHostException("private"))))
        assertEquals("TLS", transportCategory(javax.net.ssl.SSLHandshakeException("private")))
        assertEquals("OTHER", transportCategory(Exception("UnknownHostException: private")))
    }

    @Test
    fun socketReadTimeoutIsReportedSeparatelyFromConnectivityLoss() = runTest {
        val client = HttpClient(MockEngine { throw SocketTimeoutException() })
        try {
            val result = Provider(client).fetchDetailed(Account("sample", "0".repeat(13)), 0L)
            assertEquals(FetchResult(Update.Failed, FetchIssue.TIMEOUT), result)
        } finally {
            client.close()
        }
    }
}
