/*
 * UTEM API data classes — mirrors the Pydantic schemas in
 * utem-websecurity (app/schemas/probe.py + app/schemas/finding.py).
 *
 * Phase 11.A introduced the enriched FindingDetail shape; the fields
 * below track that shape. Anything the FE doesn't need yet is omitted
 * to keep the wire shape minimal — we round-trip through JSON-Serialiser
 * tolerant decoding (see UtemClient) so unknown keys don't break.
 */
package com.innavoto.utem.burp.api

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/** Severity ladder shared with the BE — matches `Severity` Literal. */
enum class Severity { critical, high, medium, low, info }

/** 5-state operator triage workflow. Phase 11.A §11.4. */
@Suppress("EnumEntryName")
enum class FindingStatus {
    open,
    false_positive,
    ignored,
    fixed,
    accepted,
}

/**
 * Finding — wire shape for both push (Burp issue → UTEM workbook)
 * and pull (UTEM finding → Burp queue) directions.
 *
 * Keep fields aligned with `app.schemas.probe.Finding`; new fields
 * land here when the Python schema evolves.
 */
@Serializable
data class Finding(
    val id: String = "",
    @SerialName("run_id") val runId: String = "",
    @SerialName("engagement_id") val engagementId: String = "",
    val severity: String = "info",
    val title: String = "",
    val description: String = "",
    val evidence: JsonObject = JsonObject(emptyMap()),
    val status: String = "open",
    val verified: Boolean = false,
    val confidence: String? = null,
    @SerialName("owasp_2017") val owasp2017: String? = null,
    @SerialName("owasp_2021") val owasp2021: String? = null,
    @SerialName("owasp_2025") val owasp2025: String? = null,
    @SerialName("cvss_v2_score") val cvssV2Score: Double? = null,
    @SerialName("cvss_v3_score") val cvssV3Score: Double? = null,
    val cve: String? = null,
    val cwe: String? = null,
    val references: List<String> = emptyList(),
    /** Probe id (e.g. "DNS001") — present in detail responses, not list. */
    val probe: String? = null,
    /** Target URL the finding was raised against. */
    val target: String? = null,
    val fix: String? = null,
)

/**
 * Engagement summary — used to populate the "Send to UTEM" engagement
 * picker so the operator never types a UUID by hand.
 */
@Serializable
data class Engagement(
    val id: String,
    val name: String,
    val status: String = "active",
    @SerialName("customer_name") val customerName: String? = null,
)

/**
 * Body for `POST /v1/findings/import` — Burp issue lifted into the
 * UTEM workbook. Fields:
 *
 *   * `engagement_id` — required authorisation gate (every finding
 *      must reference an active engagement; matches the AssessmentRequest
 *      contract).
 *   * `source` — always `"burp"` for this client; the BE uses it to
 *      tag the resilient-sink row so audit reports can attribute.
 *   * `external_id` — Burp's internal issue id; the BE dedupes against
 *      this so re-pushing the same issue is idempotent.
 *   * `evidence` — request/response snippet pair, MIME-encoded so the
 *      BE doesn't have to re-fetch the target.
 */
@Serializable
data class ImportRequest(
    @SerialName("engagement_id") val engagementId: String,
    val source: String = "burp",
    @SerialName("external_id") val externalId: String,
    val severity: String,
    val title: String,
    val description: String,
    val evidence: JsonObject,
    val target: String,
    val confidence: String = "firm",
    val references: List<String> = emptyList(),
)

@Serializable
data class ImportResponse(
    val id: String,
    @SerialName("engagement_id") val engagementId: String,
    val status: String = "open",
    val deduplicated: Boolean = false,
    val warnings: List<String> = emptyList(),
)

/** Paginated list response shared across the v1 API. */
@Serializable
data class FindingsList(
    val items: List<Finding> = emptyList(),
    val total: Int = 0,
    val page: Int = 1,
    @SerialName("page_size") val pageSize: Int = 50,
    @SerialName("run_id") val runId: String? = null,
)

@Serializable
data class EngagementsList(
    val items: List<Engagement> = emptyList(),
    val total: Int = 0,
)

/**
 * Generic error envelope — the BE returns `{ detail, error_code }`
 * for every 4xx/5xx. Surfaced as a Kotlin exception by the client.
 */
@Serializable
data class ErrorEnvelope(
    val detail: JsonElement? = null,
    @SerialName("error_code") val errorCode: String? = null,
)
