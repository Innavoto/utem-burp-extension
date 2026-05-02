/*
 * SettingsTab — operator-facing config panel.
 *
 * Fields:
 *   * Base URL    — defaults to https://utem.innavoto.com/api/web-security
 *   * API token   — masked, persisted via Burp's Persistence API
 *   * Tenant id   — optional X-Tenant-Id header (omit → default tenant)
 *   * Default eng — populated from `GET /v1/engagements`
 *
 * The "Test connection" button does a `GET /healthz` — green tick on
 * 2xx, red cross on anything else.
 */
package com.innavoto.utem.burp

import com.innavoto.utem.burp.api.Engagement
import com.innavoto.utem.burp.api.UtemClient
import com.innavoto.utem.burp.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.swing.Swing
import kotlinx.coroutines.withContext
import java.awt.BorderLayout
import java.awt.Color
import java.awt.GridBagConstraints
import java.awt.GridBagLayout
import java.awt.Insets
import javax.swing.BorderFactory
import javax.swing.DefaultComboBoxModel
import javax.swing.JButton
import javax.swing.JComboBox
import javax.swing.JComponent
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.JPasswordField
import javax.swing.JTextField

class SettingsTab(
    private val client: UtemClient,
    private val settings: ExtensionSettings,
    private val scope: CoroutineScope,
) {
    private val baseUrlField = JTextField(settings.baseUrl, 32)
    private val tokenField = JPasswordField(settings.apiToken.orEmpty(), 32)
    private val tenantField = JTextField(settings.tenantId.orEmpty(), 24)
    private val engagementCombo = JComboBox<EngagementItem>().apply {
        prototypeDisplayValue = EngagementItem("00000000-0000-0000-0000-000000000000", "loading...")
    }
    private val statusLabel = JLabel(" ")

    val component: JComponent = JPanel(BorderLayout()).apply {
        border = BorderFactory.createEmptyBorder(12, 12, 12, 12)
        add(buildForm(), BorderLayout.NORTH)
        add(statusLabel, BorderLayout.SOUTH)
    }

    init {
        // Initial load — pull engagements as soon as the panel paints,
        // but only if a token is already configured (prevents a 401
        // banner on first open).
        if (!settings.apiToken.isNullOrBlank()) refreshEngagements()
    }

    private fun buildForm(): JPanel = JPanel(GridBagLayout()).apply {
        val gbc = GridBagConstraints().apply {
            insets = Insets(4, 4, 4, 4)
            anchor = GridBagConstraints.WEST
            fill = GridBagConstraints.HORIZONTAL
        }

        var row = 0
        addLabelled("UTEM API base URL:", baseUrlField, gbc, row++)
        addLabelled("API token (PAT):", tokenField, gbc, row++)
        addLabelled("Tenant id (optional):", tenantField, gbc, row++)

        // Engagement combo + refresh button on the same row
        gbc.gridx = 0; gbc.gridy = row; gbc.weightx = 0.0
        add(JLabel("Default engagement:"), gbc)
        gbc.gridx = 1; gbc.weightx = 1.0
        add(engagementCombo, gbc)
        gbc.gridx = 2; gbc.weightx = 0.0
        add(JButton("Refresh").apply { addActionListener { refreshEngagements() } }, gbc)
        row++

        // Save + test buttons.
        gbc.gridx = 1; gbc.gridy = row; gbc.weightx = 0.0
        add(JButton("Save").apply { addActionListener { save() } }, gbc)
        gbc.gridx = 2
        add(JButton("Test connection").apply { addActionListener { testConnection() } }, gbc)
    }

    private fun JPanel.addLabelled(
        labelText: String, field: JComponent, gbc: GridBagConstraints, row: Int,
    ) {
        gbc.gridx = 0; gbc.gridy = row; gbc.weightx = 0.0
        add(JLabel(labelText), gbc)
        gbc.gridx = 1; gbc.gridwidth = 2; gbc.weightx = 1.0
        add(field, gbc)
        gbc.gridwidth = 1
    }

    private fun save() {
        settings.baseUrl = baseUrlField.text.trim()
        settings.apiToken = String(tokenField.password).takeIf { it.isNotBlank() }
        settings.tenantId = tenantField.text.trim().takeIf { it.isNotBlank() }
        (engagementCombo.selectedItem as? EngagementItem)?.let {
            settings.defaultEngagementId = it.id
        }
        statusLabel.foreground = Color(0x2e8b57)
        statusLabel.text = "Saved."
        Log.info("Settings saved — base=${settings.baseUrl}")
    }

    private fun testConnection() {
        statusLabel.foreground = Color.GRAY
        statusLabel.text = "Testing..."
        scope.launch {
            val ok = runCatching { client.healthCheck() }.getOrDefault(false)
            withContext(Dispatchers.Swing) {
                statusLabel.foreground = if (ok) Color(0x2e8b57) else Color(0xb22222)
                statusLabel.text = if (ok) "Connection OK." else "Connection failed (check URL + token)."
            }
        }
    }

    private fun refreshEngagements() {
        statusLabel.foreground = Color.GRAY
        statusLabel.text = "Loading engagements..."
        scope.launch {
            val engagements = runCatching { client.listEngagements() }
                .onFailure { Log.warn("listEngagements failed: ${it.message}") }
                .getOrDefault(emptyList())
            withContext(Dispatchers.Swing) {
                val items = engagements.map { EngagementItem(it.id, it.label()) }
                engagementCombo.model = DefaultComboBoxModel(items.toTypedArray())
                settings.defaultEngagementId?.let { existing ->
                    items.firstOrNull { it.id == existing }
                        ?.let { engagementCombo.selectedItem = it }
                }
                statusLabel.foreground = Color(0x2e8b57)
                statusLabel.text = "Loaded ${items.size} engagements."
            }
        }
    }
}

internal data class EngagementItem(val id: String, val label: String) {
    override fun toString(): String = label
}

internal fun Engagement.label(): String =
    if (customerName.isNullOrBlank()) name else "$name — $customerName"
