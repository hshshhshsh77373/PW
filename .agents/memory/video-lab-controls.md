---
name: Video Lab controls
description: Product and reliability decision for opt-in WebView video enhancements.
---

Video controls such as speed memory, gain boosting, ambient rendering, and quality override must remain disabled until the user explicitly enables them. Playback preferences should be applied through both page lifecycle injection and a persistent media-element observer because modern players frequently replace `<video>` nodes after load.

**Why:** Applying a preference only once at page finish is unreliable on SPA/video sites that create or replace their media element later.

**How to apply:** Keep detection read-only, make applying quality explicit, cap audio gain at 4×, and preserve named session state separately from the global opt-in preferences.