/*
 * UtemTab — the suite-level "UTEM" tab.
 *
 * Layout: a JTabbedPane with two child tabs.
 *   * "Open findings" — pull direction (FindingsPullTable)
 *   * "Settings"      — base URL + PAT + default engagement
 *
 * The tab itself owns no state; child tabs read/write through
 * `ExtensionSettings` and the shared `UtemClient`.
 */
package com.innavoto.utem.burp

import burp.api.montoya.MontoyaApi
import com.innavoto.utem.burp.api.UtemClient
import kotlinx.coroutines.CoroutineScope
import javax.swing.JComponent
import javax.swing.JTabbedPane

class UtemTab(
    api: MontoyaApi,
    client: UtemClient,
    settings: ExtensionSettings,
    scope: CoroutineScope,
) {
    val component: JComponent = JTabbedPane().apply {
        addTab("Open findings", FindingsPullTable(api, client, settings, scope).component)
        addTab("Settings", SettingsTab(client, settings, scope).component)
    }
}
