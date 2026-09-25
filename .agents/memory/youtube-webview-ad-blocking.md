---
name: YouTube ad filtering in Android WebView
description: Preserve YouTube playback while adding best-effort ad filtering to the app's native WebView.
---

YouTube ads and regular video playback can share `googlevideo.com` delivery. Never block that host wholesale; combine dedicated ad-endpoint filtering with player/DOM-level ad handling, and describe the result as best-effort rather than full Brave parity.

**Why:** Android WebView does not expose Brave's Chromium content-filtering engine, while broad media-host blocking can break ordinary playback and YouTube may change or reject player-level skip behavior.

**How to apply:** Keep network rules narrowly scoped to known ad endpoints, preserve normal video requests, and validate both ads and playback on current YouTube player versions before expanding the rules.