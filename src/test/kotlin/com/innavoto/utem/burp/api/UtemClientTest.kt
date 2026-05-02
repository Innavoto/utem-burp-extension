/*
 * UtemClient unit tests — MockWebServer drives every code path.
 *
 * No Burp runtime is needed; we instantiate UtemClient directly with a
 * lambda token provider. Coroutines run via runTest so we don't pay
 * the real backoff delays.
 */
package com.innavoto.utem.burp.api

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class UtemClientTest {

    private lateinit var server: MockWebServer
    private lateinit var client: UtemClient

    @BeforeEach
    fun setUp() {
        server = MockWebServer()
        server.start()
        client = UtemClient(
            baseUrl = server.url("/api/web-security").toString(),
            tokenProvider = { "test-pat" },
        )
    }

    @AfterEach
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `listEngagements parses paginated envelope`() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"items":[{"id":"e1","name":"Acme","customer_name":"Acme Corp"}],"total":1}""")
                .addHeader("Content-Type", "application/json"),
        )

        val engagements = client.listEngagements()

        assertEquals(1, engagements.size)
        assertEquals("e1", engagements[0].id)
        assertEquals("Acme", engagements[0].name)
        assertEquals("Acme Corp", engagements[0].customerName)
    }

    @Test
    fun `listEngagements falls back to bare list shape`() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""[{"id":"e2","name":"Bare"}]""")
                .addHeader("Content-Type", "application/json"),
        )

        val engagements = client.listEngagements()

        assertEquals(1, engagements.size)
        assertEquals("e2", engagements[0].id)
    }

    @Test
    fun `listOpenFindings sends correct query params`() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"items":[],"total":0,"page":1,"page_size":100}""")
                .addHeader("Content-Type", "application/json"),
        )

        client.listOpenFindings(engagementId = "eng-123")

        val recorded = server.takeRequest()
        assertTrue(recorded.path!!.contains("status=open"))
        assertTrue(recorded.path!!.contains("engagement_id=eng-123"))
        assertEquals("Bearer test-pat", recorded.getHeader("Authorization"))
    }

    @Test
    fun `importFinding posts JSON body and returns response`() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"id":"f-1","engagement_id":"eng-1","status":"open","deduplicated":false}""")
                .addHeader("Content-Type", "application/json"),
        )

        val resp = client.importFinding(
            ImportRequest(
                engagementId = "eng-1",
                externalId = "burp:42",
                severity = "high",
                title = "XSS reflected",
                description = "<script> on /search",
                evidence = JsonObject(mapOf("url" to JsonPrimitive("/search"))),
                target = "https://example.com/search",
            ),
        )

        assertEquals("f-1", resp.id)
        assertFalse(resp.deduplicated)
        val recorded = server.takeRequest()
        assertEquals("POST", recorded.method)
        assertTrue(recorded.path!!.endsWith("/v1/findings/import"))
        val sent = recorded.body.readUtf8()
        assertTrue(sent.contains("\"engagement_id\":\"eng-1\""))
        assertTrue(sent.contains("\"source\":\"burp\""))
        assertTrue(sent.contains("\"external_id\":\"burp:42\""))
    }

    @Test
    fun `4xx surfaces as UtemApiException with error_code`() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(401)
                .setBody("""{"detail":"Bearer token invalid","error_code":"unauthorized"}""")
                .addHeader("Content-Type", "application/json"),
        )

        val ex = assertThrows(UtemApiException::class.java) {
            kotlinx.coroutines.runBlocking { client.listEngagements() }
        }
        assertEquals(401, ex.statusCode)
        assertEquals("unauthorized", ex.errorCode)
    }

    @Test
    fun `5xx is retried then succeeds`() = runTest {
        server.enqueue(MockResponse().setResponseCode(503))
        server.enqueue(MockResponse().setResponseCode(503))
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"items":[],"total":0}""")
                .addHeader("Content-Type", "application/json"),
        )

        val engagements = client.listEngagements()

        assertEquals(0, engagements.size)
        assertEquals(3, server.requestCount)
    }

    @Test
    fun `5xx exhausts retries and throws`() = runTest {
        repeat(3) { server.enqueue(MockResponse().setResponseCode(500)) }

        assertThrows(UtemApiException::class.java) {
            kotlinx.coroutines.runBlocking { client.listEngagements() }
        }
        assertEquals(3, server.requestCount)
    }

    @Test
    fun `healthCheck returns false on non-2xx without throwing`() = runTest {
        server.enqueue(MockResponse().setResponseCode(503))
        // healthCheck has no retry — single attempt.
        // Since 503 returns false in healthCheck path (it goes through execute
        // which DOES retry), enqueue retries here.
        server.enqueue(MockResponse().setResponseCode(503))
        server.enqueue(MockResponse().setResponseCode(503))

        val ok = client.healthCheck()
        assertFalse(ok)
    }

    @Test
    fun `auth header omitted when token is null`() = runTest {
        val noTokenClient = UtemClient(
            baseUrl = server.url("/").toString(),
            tokenProvider = { null },
        )
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"items":[]}""")
                .addHeader("Content-Type", "application/json"),
        )

        noTokenClient.listEngagements()

        val recorded = server.takeRequest()
        assertNull(recorded.getHeader("Authorization"))
        assertNotNull(recorded.getHeader("User-Agent"))
    }

    @Test
    fun `tenant header is sent when configured`() = runTest {
        val tenantClient = UtemClient(
            baseUrl = server.url("/").toString(),
            tokenProvider = { "tok" },
            tenantProvider = { "tenant-9" },
        )
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"items":[]}""")
                .addHeader("Content-Type", "application/json"),
        )

        tenantClient.listEngagements()

        assertEquals("tenant-9", server.takeRequest().getHeader("X-Tenant-Id"))
    }
}
