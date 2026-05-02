/*
 * FindingsPullTable — pull-direction view.
 *
 * Operator workflow:
 *   1. Click "Refresh" → fetch GET /v1/findings?status=open&engagement_id=…
 *   2. Findings render in a JTable (severity / title / target / probe).
 *   3. Double-click a row → push the target URL into Burp's Repeater
 *      so the operator can immediately retest it inside Burp.
 *
 * Dedupe: rows whose (title, target, severity) fingerprint already
 * exists in Burp's local issue list are filtered out (IssueDedupe).
 */
package com.innavoto.utem.burp

import burp.api.montoya.MontoyaApi
import burp.api.montoya.http.message.requests.HttpRequest
import com.innavoto.utem.burp.api.Finding
import com.innavoto.utem.burp.api.UtemClient
import com.innavoto.utem.burp.util.IssueDedupe
import com.innavoto.utem.burp.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.swing.Swing
import kotlinx.coroutines.withContext
import java.awt.BorderLayout
import java.awt.Color
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.BorderFactory
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.JScrollPane
import javax.swing.JTable
import javax.swing.SwingConstants
import javax.swing.table.AbstractTableModel
import javax.swing.table.DefaultTableCellRenderer

class FindingsPullTable(
    private val api: MontoyaApi,
    private val client: UtemClient,
    private val settings: ExtensionSettings,
    private val scope: CoroutineScope,
) {
    private val model = FindingsTableModel()
    private val table = JTable(model).apply {
        autoCreateRowSorter = true
        setDefaultRenderer(Any::class.java, SeverityRenderer())
        addMouseListener(object : MouseAdapter() {
            override fun mouseClicked(e: MouseEvent) {
                if (e.clickCount == 2) sendSelectedToRepeater()
            }
        })
    }
    private val statusLabel = JLabel("Click Refresh to load findings", SwingConstants.LEFT)

    val component: JComponent = JPanel(BorderLayout()).apply {
        border = BorderFactory.createEmptyBorder(8, 8, 8, 8)
        add(buildToolbar(), BorderLayout.NORTH)
        add(JScrollPane(table), BorderLayout.CENTER)
        add(statusLabel, BorderLayout.SOUTH)
    }

    private fun buildToolbar(): JPanel = JPanel(BorderLayout()).apply {
        add(JLabel("UTEM open findings (double-click → Repeater)"), BorderLayout.WEST)
        add(JButton("Refresh").apply { addActionListener { refresh() } }, BorderLayout.EAST)
    }

    private fun refresh() {
        statusLabel.text = "Loading..."
        scope.launch {
            val response = runCatching {
                client.listOpenFindings(engagementId = settings.defaultEngagementId)
            }.onFailure { Log.warn("listOpenFindings failed: ${it.message}") }
                .getOrNull()

            val findings = response?.items.orEmpty()

            // Dedupe against Burp's local site-issue list. SiteMap.issues()
            // returns ALL stored issues for the project; we fingerprint
            // them on the same (title, target, severity) tuple.
            val existingFingerprints = runCatching {
                api.siteMap().issues().map {
                    IssueDedupe.fingerprint(
                        title = it.name(),
                        target = it.baseUrl(),
                        severity = it.severity().name.lowercase(),
                    )
                }.toHashSet()
            }.getOrDefault(emptySet())

            val deduped = IssueDedupe.filterDuplicates(existingFingerprints, findings) {
                IssueDedupe.fingerprint(it.title, it.target.orEmpty(), it.severity)
            }

            withContext(Dispatchers.Swing) {
                model.setRows(deduped)
                statusLabel.text = "Loaded ${deduped.size} findings " +
                    "(filtered ${findings.size - deduped.size} dupes)."
            }
        }
    }

    /**
     * Open the finding's target URL inside Burp's Repeater so the
     * operator can retest it without leaving Burp.
     *
     * Why HttpRequest.httpRequestFromUrl: Montoya's HttpRequest factory
     * builds a complete request (method GET, headers, etc.) from a URL
     * string — exactly what Repeater's `sendToRepeater` expects.
     */
    private fun sendSelectedToRepeater() {
        val viewRow = table.selectedRow.takeIf { it >= 0 } ?: return
        val modelRow = table.convertRowIndexToModel(viewRow)
        val finding = model.rowAt(modelRow) ?: return
        val target = finding.target?.takeIf { it.isNotBlank() } ?: run {
            statusLabel.text = "Finding has no target URL."
            return
        }
        try {
            val req = HttpRequest.httpRequestFromUrl(target)
            api.repeater().sendToRepeater(req, "UTEM: ${finding.title.take(40)}")
            statusLabel.text = "Sent to Repeater: $target"
        } catch (e: Exception) {
            Log.error("sendToRepeater failed: ${e.message}", e)
            statusLabel.text = "Failed to send to Repeater: ${e.message}"
        }
    }
}

private class FindingsTableModel : AbstractTableModel() {
    private var rows: List<Finding> = emptyList()
    private val columns = listOf("Severity", "Title", "Target", "Probe", "Status")

    fun setRows(newRows: List<Finding>) {
        rows = newRows
        fireTableDataChanged()
    }

    fun rowAt(idx: Int): Finding? = rows.getOrNull(idx)

    override fun getRowCount(): Int = rows.size
    override fun getColumnCount(): Int = columns.size
    override fun getColumnName(column: Int): String = columns[column]

    override fun getValueAt(rowIndex: Int, columnIndex: Int): Any {
        val r = rows[rowIndex]
        return when (columnIndex) {
            0 -> r.severity.uppercase()
            1 -> r.title
            2 -> r.target.orEmpty()
            3 -> r.probe.orEmpty()
            4 -> r.status
            else -> ""
        }
    }
}

/** Colour the severity column so critical / high findings pop. */
private class SeverityRenderer : DefaultTableCellRenderer() {
    override fun getTableCellRendererComponent(
        table: JTable, value: Any?, isSelected: Boolean,
        hasFocus: Boolean, row: Int, column: Int,
    ): java.awt.Component {
        val c = super.getTableCellRendererComponent(table, value, isSelected, hasFocus, row, column)
        if (column == 0 && !isSelected) {
            val severity = (value as? String)?.lowercase().orEmpty()
            c.foreground = when (severity) {
                "critical" -> Color(0xb22222)
                "high"     -> Color(0xd2691e)
                "medium"   -> Color(0xdaa520)
                "low"      -> Color(0x4682b4)
                else       -> Color.DARK_GRAY
            }
        }
        return c
    }
}
