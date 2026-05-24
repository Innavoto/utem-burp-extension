/*
 * UtemExtension — Burp Montoya entrypoint.
 *
 * Burp instantiates a single class per extension via SPI (java.util.ServiceLoader)
 * + the Montoya `BurpExtension` interface. Lifecycle:
 *
 *   1. `initialize(api)` runs on Burp's extender thread (NOT the EDT).
 *   2. We register a tab + a context menu, both of which create their
 *      Swing components on the EDT via `SwingUtilities.invokeLater`.
 *   3. Burp invokes our `unloading()` hook on extension reload — we
 *      cancel the coroutine scope so in-flight HTTP calls don't leak.
 *
 * EDT discipline:
 *   * Swing component construction happens on the EDT (invokeLater).
 *   * HTTP calls run on Dispatchers.IO via UtemClient's suspend fns.
 *   * Result rendering hops back to Dispatchers.Main (Swing) before
 *     touching JTable / JLabel.
 */
package com.innavoto.utem.burp

import burp.api.montoya.BurpExtension
import burp.api.montoya.MontoyaApi
import burp.api.montoya.persistence.PersistedObject
import com.innavoto.utem.burp.api.UtemClient
import com.innavoto.utem.burp.util.Log
import com.innavoto.utem.burp.util.UtemLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import javax.swing.SwingUtilities

class UtemExtension : BurpExtension {

    private val scope = CoroutineScope(SupervisorJob())

    override fun initialize(api: MontoyaApi) {
        api.extension().setName("UTEM Web Security")
        Log.delegate = MontoyaLogger(api)
        Log.info("UTEM extension v0.1.0 loading")

        val settings = ExtensionSettings(api.persistence().extensionData())
        val client = UtemClient(
            baseUrl = settings.baseUrl,
            tokenProvider = { settings.apiToken },
            tenantProvider = { settings.tenantId },
        )
        // Settings tab can rotate the base URL at runtime; the client
        // re-reads `baseUrl` on every call so we just mutate the field.
        settings.onChange = { client.baseUrl = settings.baseUrl }

        // Build UI on the EDT — Burp's initialize runs off-EDT and
        // Swing components must always be constructed on the EDT.
        SwingUtilities.invokeLater {
            val tab = UtemTab(api, client, settings, scope)
            api.userInterface().registerSuiteTab("UTEM", tab.component)

            val exporter = BurpIssueExporter(api, client, settings, scope)
            api.userInterface().registerContextMenuItemsProvider(exporter)
        }

        api.extension().registerUnloadingHandler {
            Log.info("UTEM extension unloading — cancelling in-flight calls")
            scope.cancel()
        }

        Log.info("UTEM extension loaded — base URL: ${settings.baseUrl}")
    }
}

/**
 * Bridges our internal `UtemLogger` to Burp's `Logging` API. Errors go
 * to Burp's "Errors" tab; info goes to "Output". Tests don't pull this
 * in — they keep `NoopLogger`.
 */
private class MontoyaLogger(api: MontoyaApi) : UtemLogger {
    private val logging = api.logging()
    override fun info(message: String) = logging.logToOutput("[utem] $message")
    override fun warn(message: String) = logging.logToOutput("[utem WARN] $message")
    override fun error(message: String, throwable: Throwable?) {
        logging.logToError("[utem ERROR] $message")
        throwable?.let { logging.logToError(it) }
    }
}

/**
 * Settings persistence — backed by Burp's per-extension `PersistedObject`
 * so the operator's PAT survives Burp restarts without us touching the
 * filesystem (and surviving project rotation since we use extensionData()
 * not project-scoped storage).
 *
 * **SC-013 — Token storage warning:**
 * Burp's PersistedObject stores all values in plaintext inside the .burp
 * project file (or Burp's preferences). There is no Burp API for encrypted
 * storage. To avoid persisting the token on disk at all, set the
 * `UTEM_API_TOKEN` environment variable before launching Burp. When the
 * env var is present it takes precedence over any value saved in the
 * project file.
 *
 * Do not share .burp project files — they may contain your UTEM API token.
 */
class ExtensionSettings(private val store: PersistedObject) {
    var onChange: () -> Unit = {}

    var baseUrl: String
        get() = store.getString(KEY_BASE_URL) ?: DEFAULT_BASE_URL
        set(value) { store.setString(KEY_BASE_URL, value); onChange() }

    /**
     * API token resolution order:
     *   1. `UTEM_API_TOKEN` environment variable (preferred — never touches disk)
     *   2. Burp PersistedObject (plaintext in the project file)
     *
     * The setter always writes to PersistedObject so the Settings UI works
     * as expected. A log warning reminds the operator that the value is
     * stored in plaintext.
     */
    var apiToken: String?
        get() {
            // Prefer env var — avoids plaintext persistence entirely
            val envToken = System.getenv(ENV_API_TOKEN)
            if (!envToken.isNullOrBlank()) return envToken
            return store.getString(KEY_API_TOKEN)
        }
        set(value) {
            store.setString(KEY_API_TOKEN, value)
            if (!value.isNullOrBlank()) {
                Log.warn(
                    "API token saved to Burp project file (plaintext). " +
                    "For better security, set the UTEM_API_TOKEN environment " +
                    "variable and leave this field empty."
                )
            }
            onChange()
        }

    /** True when the active token was sourced from the environment. */
    val isTokenFromEnv: Boolean
        get() = !System.getenv(ENV_API_TOKEN).isNullOrBlank()

    var defaultEngagementId: String?
        get() = store.getString(KEY_DEFAULT_ENGAGEMENT)
        set(value) { store.setString(KEY_DEFAULT_ENGAGEMENT, value); onChange() }

    var tenantId: String?
        get() = store.getString(KEY_TENANT_ID)
        set(value) { store.setString(KEY_TENANT_ID, value); onChange() }

    companion object {
        const val DEFAULT_BASE_URL = "https://utem.innavoto.com/api/web-security"
        private const val KEY_BASE_URL = "utem.base_url"
        private const val KEY_API_TOKEN = "utem.api_token"
        private const val KEY_DEFAULT_ENGAGEMENT = "utem.default_engagement_id"
        private const val KEY_TENANT_ID = "utem.tenant_id"

        /** Environment variable for token — avoids plaintext disk storage. */
        const val ENV_API_TOKEN = "UTEM_API_TOKEN"
    }
}
