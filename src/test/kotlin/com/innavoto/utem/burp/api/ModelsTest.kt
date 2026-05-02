/*
 * Models JSON round-trip tests — keep the wire shape locked to what
 * utem-websecurity actually returns.
 */
package com.innavoto.utem.burp.api

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.encodeToString
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ModelsTest {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }

    @Test
    fun `Finding decodes the canonical FE shape`() {
        val raw = """
            {"id":"DNS001","run_id":"r1","engagement_id":"e1","severity":"high",
             "title":"SPF missing","description":"...","evidence":{"host":"x"},
             "status":"open","verified":false,"owasp_2021":"A02",
             "cvss_v3_score":7.5,"references":["https://r1","https://r2"],
             "probe":"dns","target":"example.com"}
        """.trimIndent()

        val finding = json.decodeFromString<Finding>(raw)
        assertEquals("DNS001", finding.id)
        assertEquals("high", finding.severity)
        assertEquals("A02", finding.owasp2021)
        assertEquals(7.5, finding.cvssV3Score)
        assertEquals(2, finding.references.size)
    }

    @Test
    fun `ImportRequest serialises with snake_case keys`() {
        val req = ImportRequest(
            engagementId = "eng-1",
            externalId = "burp:42",
            severity = "high",
            title = "XSS",
            description = "...",
            evidence = JsonObject(mapOf("url" to JsonPrimitive("/x"))),
            target = "https://x.test/x",
        )

        val out = json.encodeToString(req)
        assertTrue(out.contains("\"engagement_id\":\"eng-1\""))
        assertTrue(out.contains("\"external_id\":\"burp:42\""))
        assertTrue(out.contains("\"source\":\"burp\""))
    }

    @Test
    fun `ImportResponse tolerates extra unknown fields`() {
        val raw = """
            {"id":"f-1","engagement_id":"eng-1","status":"open",
             "deduplicated":true,"warnings":["dup-skipped"],
             "future_field":"ignored","trace_id":"abcd"}
        """.trimIndent()

        val resp = json.decodeFromString<ImportResponse>(raw)
        assertEquals("f-1", resp.id)
        assertTrue(resp.deduplicated)
        assertEquals(1, resp.warnings.size)
    }

    @Test
    fun `FindingsList paginated envelope round-trips`() {
        val raw = """
            {"items":[{"id":"X","severity":"low","title":"t","description":"d"}],
             "total":1,"page":1,"page_size":50,"run_id":"run-9"}
        """.trimIndent()

        val list = json.decodeFromString<FindingsList>(raw)
        assertEquals(1, list.total)
        assertEquals("run-9", list.runId)
        assertEquals("X", list.items[0].id)
    }

    @Test
    fun `ErrorEnvelope decodes detail as JsonElement`() {
        val raw = """{"detail":{"reason":"engagement_inactive"},"error_code":"engagement_inactive"}"""

        val env = json.decodeFromString<ErrorEnvelope>(raw)
        assertEquals("engagement_inactive", env.errorCode)
        assertTrue(env.detail.toString().contains("reason"))
    }
}
