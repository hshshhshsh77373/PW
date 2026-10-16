---
name: YouTube ad filtering in Android WebView
description: Preserve YouTube playback while adding best-effort ad filtering to the app's native WebView.
---

Apply general network and cosmetic filtering across every page loaded in Main PW's primary browser WebView; YouTube-specific player handling is additive, not the whole blocker. YouTube ads and regular video playback can share `googlevideo.com` delivery, so never block that host wholesale.

**Why:** The user explicitly wants ad blocking on every website, not only YouTube. Android WebView does not expose Brave's Chromium content-filtering engine, while broad media-host blocking can break ordinary playback and YouTube may change or reject player-level skip behavior.

**How to apply:** Keep general request and cosmetic filtering active across normal browser pages, preserve ordinary video requests, and treat provider-specific scripts as supplemental best-effort handling.