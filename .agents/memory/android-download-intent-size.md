---
name: Android download Intent size
description: Avoid Binder transaction failures when a download has unusually large metadata.
---

Never put full download URLs, cookie strings, referrers, or file payloads in Android service Intents. Binder copies Intent data and can throw `TransactionTooLargeException` before the service starts. Keep metadata in process-local state or an app-private request file, and send only a small identifier through the Intent.

**Why:** A Main App download request crashed while starting the foreground service because its Intent parcel exceeded 1.4 MB.

**How to apply:** Apply this to every download entry point, including normal WebView downloads, long-press downloads, blob handoff, and notification actions. Retrieve cookies from the shared `CookieManager` inside the service rather than copying them through Binder.
