# UTEM Burp Suite Extension

> Bidirectional Burp ↔ UTEM web-security integration.
> Push: Burp issues → UTEM workbook. Pull: UTEM findings → Burp triage queue.

Phase 11.B.2 of the UTEM web-security roadmap. Built on the
[Burp Montoya API](https://portswigger.net/burp/documentation/desktop/extensions/creating)
and the public `utem-websecurity` v1 REST surface.

---

## What it does

| Direction | UI affordance | API call |
|-----------|---------------|----------|
| **Push** (Burp → UTEM) | Right-click any audit issue → "Send to UTEM" | `POST /v1/findings/import` |
| **Pull** (UTEM → Burp) | "UTEM" suite tab → "Open findings" table → double-click row | `GET /v1/findings?status=open` + `Repeater.sendToRepeater` |
| **Settings** | "UTEM" tab → "Settings" sub-tab | `GET /v1/engagements`, `GET /healthz` |

Auto-deduplication: pulled findings whose `(title, target, severity)`
fingerprint matches an existing Burp issue are filtered out
(see `util/IssueDedupe.kt`).

---

## Install

1. Download `utem-burp-extension-0.1.0.jar` from the releases page (or build it yourself, see below).
2. In Burp Suite: **Extensions → Installed → Add**.
   - Extension type: **Java**
   - Extension file: select the jar
3. The **UTEM** tab appears next to "Repeater" / "Intruder" / etc.
4. Open the **UTEM → Settings** sub-tab and configure:
   - **API base URL** — defaults to `https://utem.innavoto.com/api/web-security`
   - **API token** — Personal Access Token from UTEM → Settings → API tokens
   - **Default engagement** — click **Refresh** to populate; pick the engagement you want pushed issues to land in
5. Click **Test connection** — green tick = ready.

> Screenshot placeholder: `docs/burp-utem-tab.png` (TODO once first
> demo build runs).

---

## Build

Requires JDK 17+. Gradle wrapper is checked in.

```bash
./gradlew test         # runs the 18-unit-test suite (no Burp required)
./gradlew shadowJar    # produces build/libs/utem-burp-extension-0.1.0.jar
```

Single fat jar (Kotlin stdlib + OkHttp + kotlinx-serialization shaded
into one artifact). Montoya is `compileOnly` so we don't bundle Burp's
own classes into the jar.

---

## Architecture

```
src/main/kotlin/com/innavoto/utem/burp
├── UtemExtension.kt          ← BurpExtension entrypoint + ExtensionSettings
├── UtemTab.kt                ← top-level "UTEM" tab (JTabbedPane)
├── SettingsTab.kt            ← base URL / PAT / engagement picker
├── FindingsPullTable.kt      ← UTEM findings table → Burp Repeater
├── BurpIssueExporter.kt      ← context-menu "Send to UTEM"
├── api/
│   ├── UtemClient.kt         ← OkHttp + Kotlin coroutines, retry-on-5xx
│   ├── AuthInterceptor.kt    ← Bearer token + X-Tenant-Id header
│   └── Models.kt             ← @Serializable wire shapes (mirrors Pydantic)
└── util/
    ├── IssueDedupe.kt        ← (title, target, severity) SHA-1 fingerprint
    └── Logging.kt            ← Burp Logging shim
```

### EDT discipline

Burp's Swing UI runs on the EDT. Our rules:

1. **Component construction** — wrapped in `SwingUtilities.invokeLater` (see `UtemExtension.initialize`).
2. **HTTP calls** — every `UtemClient` method is a `suspend fun` running on `Dispatchers.IO`.
3. **Result rendering** — coroutine `withContext(Dispatchers.Swing)` hops back to the EDT before mutating tables / labels.

Never call `client.listOpenFindings()` from a button's
`actionPerformed` synchronously — you'll freeze Burp's UI thread.
The button handlers in `SettingsTab` and `FindingsPullTable` always
launch into the extension's `CoroutineScope`.

### Retry policy

`UtemClient.execute` retries 5xx + connection failures up to 3 times
with exponential backoff (200 ms → 400 ms → 800 ms). 4xx is fatal —
the BE error envelope is surfaced as `UtemApiException(statusCode,
errorCode, message)` so callers can branch on `unauthorized`,
`engagement_inactive`, etc. without parsing the message.

### Settings persistence

Backed by Burp's `extensionData()` `PersistedObject` — survives Burp
restarts and project rotation, never written to a raw file. PAT is
masked in the UI (`JPasswordField`) and never logged.

---

## API contract

The wire shapes in `api/Models.kt` mirror these Pydantic schemas:

- `Finding` ↔ `app/schemas/probe.py:Finding` + `app/schemas/finding.py:FindingDetail`
- `Engagement` ↔ `app/schemas/engagement.py:Engagement`
- `ImportRequest` is the body shape of `POST /v1/findings/import`
  (Phase 11.B.2 — added when this extension shipped). Fields:
  `engagement_id, source="burp", external_id, severity, title, description, evidence, target, confidence, references`

If the BE schema evolves, update `Models.kt` and re-run
`./gradlew test` — the JSON round-trip tests will catch breakage.

---

## References

- [Burp Montoya API](https://github.com/portswigger/burp-extensions-montoya-api) — the extension interface used by this plugin (replaces legacy IBurpExtender)
- [Creating Burp Extensions](https://portswigger.net/burp/documentation/desktop/extend-burp/extensions) — PortSwigger's official extension development guide
- [BApp Store](https://portswigger.net/bappstore) — PortSwigger's curated extension marketplace (submission pending audit)
- [PortSwigger GitHub](https://github.com/portswigger) — example extensions, API source, and community resources

### BApp Store submission

The extension targets the [BApp Store](https://portswigger.net/bappstore)
for distribution. Submission requirements:

1. **Montoya API only** — no legacy `IBurpExtender` (we use `BurpExtension`)
2. **Single fat jar** — all dependencies shaded, Montoya `compileOnly`
3. **No bundled Burp classes** — Montoya is provided at runtime
4. **Metadata in jar manifest** — `Implementation-Title`, `Implementation-Version`, `Implementation-Vendor`
5. **Functional description** for the BApp Store listing page
6. **Source code link** (GitHub) for PortSwigger security review

Current status: **built and tested locally**, pending BApp Store audit submission.

---

## License

Apache 2.0 — see `LICENSE`.
