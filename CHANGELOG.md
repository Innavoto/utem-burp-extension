# Changelog

All notable changes to the UTEM Burp Suite extension will be documented in this file.

The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/);
the project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [0.1.0] — 2026-05-02

### Added
- Initial scaffold for Phase 11.B.2.
- `UTEM` suite tab with `Open findings` + `Settings` sub-tabs.
- Push: context-menu "Send to UTEM" on Burp audit issues
  (`POST /v1/findings/import`).
- Pull: open-findings table; double-click row → opens target URL in
  Burp's Repeater.
- Auto-dedupe of pulled findings against Burp's local issue list
  (SHA-1 fingerprint over title / target / severity).
- Settings persistence via Burp's `extensionData()` `PersistedObject`.
- Retry-on-5xx with exponential backoff (200 / 400 / 800 ms).
- 18 unit tests using OkHttp `MockWebServer` — no Burp runtime required.
