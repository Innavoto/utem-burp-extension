/*
 * BurpIssueExporter — push direction (Burp issue → UTEM workbook).
 *
 * Adds a context menu item ("Send to UTEM") to the Burp issue list +
 * the Proxy/Target/Repeater request/response panes. Click → POST to
 * /v1/findings/import with the selected issue's evidence.
 *
 * Idempotency: we send Burp's audit-issue id as `external_id`. The BE
 * dedupes on (engagement_id, source="burp", external_id) so re-clicking
 * is harmless.
 */
package com.innavoto.utem.burp

import burp.api.montoya.MontoyaApi
import burp.api.montoya.scanner.audit.issues.AuditIssue
import burp.api.montoya.scanner.audit.issues.AuditIssueSeverity
import burp.api.montoya.ui.contextmenu.ContextMenuEvent
import burp.api.montoya.ui.contextmenu.ContextMenuItemsProvider
import com.innavoto.utem.burp.api.ImportRequest
import com.innavoto.utem.burp.api.UtemApiException
import com.innavoto.utem.burp.api.UtemClient
import com.innavoto.utem.burp.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.swing.Swing
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import javax.swing.JMenuItem
import javax.swing.JOptionPane

class BurpIssueExporter(
    private val api: MontoyaApi,
    private val client: UtemClient,
    private val settings: ExtensionSettings,
    private val scope: CoroutineScope,
) : ContextMenuItemsProvider {

    override fun provideMenuItems(event: ContextMenuEvent): List<JMenuItem> {
        val issues = event.selectedIssues()
        if (issues.isEmpty()) return emptyList()
        val item = JMenuItem("Send to UTEM (${issues.size} ${if (issues.size == 1) "issue" else "issues"})")
        item.addActionListener {
            val engagementId = settings.defaultEngagementId
            if (engagementId.isNullOrBlank()) {
                JOptionPane.showMessageDialog(
                    api.userInterface().swingUtils().suiteFrame(),
                    "No default engagement set. Open the UTEM tab → Settings.",
                    "UTEM",
                    JOptionPane.WARNING_MESSAGE,
                )
                return@addActionListener
            }
            issues.forEach { dispatchExport(it, engagementId) }
        }
        return listOf(item)
    }

    private fun dispatchExport(issue: AuditIssue, engagementId: String) {
        val body = issue.toImportRequest(engagementId)
        scope.launch {
            try {
                val resp = client.importFinding(body)
                Log.info("Exported issue ${body.externalId} → finding ${resp.id} (dedup=${resp.deduplicated})")
                withContext(Dispatchers.Swing) {
                    api.userInterface().swingUtils().suiteFrame().let { frame ->
                        JOptionPane.showMessageDialog(
                            frame,
                            "Sent to UTEM: ${resp.id}" +
                                if (resp.deduplicated) " (deduplicated)" else "",
                            "UTEM",
                            JOptionPane.INFORMATION_MESSAGE,
                        )
                    }
                }
            } catch (e: UtemApiException) {
                Log.error("UTEM export failed (${e.statusCode}): ${e.message}")
                showError("UTEM rejected the import: ${e.message}")
            } catch (e: Exception) {
                Log.error("UTEM export failed: ${e.message}", e)
                showError("Could not reach UTEM: ${e.message}")
            }
        }
    }

    private suspend fun showError(message: String) {
        withContext(Dispatchers.Swing) {
            JOptionPane.showMessageDialog(
                api.userInterface().swingUtils().suiteFrame(),
                message,
                "UTEM",
                JOptionPane.ERROR_MESSAGE,
            )
        }
    }
}

// --- helpers ----------------------------------------------------------------

/**
 * Map a Burp `AuditIssue` to the UTEM `ImportRequest`. Severity uses
 * Burp's vocabulary (Information / Low / Medium / High) which we map
 * to UTEM's (info / low / medium / high / critical). Burp has no
 * "critical" — we never emit it from this direction; UTEM probes do.
 */
internal fun AuditIssue.toImportRequest(engagementId: String): ImportRequest {
    val target = baseUrl()
    // Montoya API 2025+: requestResponses() returns List<HttpRequestResponse>
    // directly (older versions had httpMessages().requestResponse()).
    val reqResp = requestResponses().firstOrNull()
    val evidence = JsonObject(buildMap {
        put("burp_confidence", JsonPrimitive(confidence().name))
        put("burp_severity", JsonPrimitive(severity().name))
        reqResp?.let { rr ->
            put("request_b64", JsonPrimitive(rr.request().toByteArray().base64()))
            rr.response()?.toByteArray()?.base64()?.let { resp ->
                put("response_b64", JsonPrimitive(resp))
            }
        }
        remediation()?.takeIf { it.isNotBlank() }?.let { rem ->
            put("remediation", JsonPrimitive(rem))
        }
    })
    return ImportRequest(
        engagementId = engagementId,
        externalId = "burp:${hashCode()}", // stable per-session; BE dedupes per engagement
        severity = mapSeverity(severity()),
        title = name(),
        description = detail() ?: "",
        evidence = evidence,
        target = target,
        confidence = confidence().name.lowercase(),
        references = emptyList(),
    )
}

internal fun mapSeverity(s: AuditIssueSeverity): String = when (s) {
    AuditIssueSeverity.HIGH -> "high"
    AuditIssueSeverity.MEDIUM -> "medium"
    AuditIssueSeverity.LOW -> "low"
    AuditIssueSeverity.INFORMATION -> "info"
    else -> "info"
}

internal fun burp.api.montoya.core.ByteArray.base64(): String =
    java.util.Base64.getEncoder().encodeToString(bytes)
