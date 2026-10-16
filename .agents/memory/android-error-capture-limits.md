---
name: Android error capture limits
description: Scope and platform limits for Main PW's local crash and ANR diagnostics.
---

Keep error history private and app-scoped. Capture Main PW's own uncaught crashes, WebView errors, main-thread ANR snapshots, and Android-maintained process-exit traces when available. Do not promise access to other apps' crashes, global logcat, or details for every force-stop or abrupt system kill.

**Why:** Android's application sandbox and process-exit reporting limit what an ordinary app can inspect. Historical ANR/native crash traces are available only on supported Android versions and only for the app's own recorded exits.

**How to apply:** When extending Main PW diagnostics, preserve local-only storage and describe watchdog snapshots separately from full OS-provided traces; never add broad log-reading permissions as a workaround.
