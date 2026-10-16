---
name: Browser download scope
description: The user's expected file-download coverage in the Main App browser.
---

The Main App browser should support downloads across websites and file types, including ordinary attachment responses, direct file links, inline images, and browser-generated blob files.

Treat `data:` URLs as embedded file content, not HTTP URLs: decode them locally, preserve the anchor's `download` filename, and never include payloads in diagnostics.

**Why:** The user explicitly asked for broad browser-download coverage; generated data/blob URLs failed when handled as ordinary HTTP or only from the top frame after page scripts had run.

**How to apply:** Keep the main WebView download path broad and preserve site cookies/referrers where available. Capture blob links at document start in every frame, relay frame-created Blob objects to the top frame, retain them briefly after URL revocation, include programmatic anchor clicks, and preserve the page's filename. Coordinate JS-handled blob/data clicks with WebView's DownloadListener so one click cannot enqueue a second copy. Do not promise success when a remote site requires unavailable authentication, blocks non-browser requests, uses DRM, or has destroyed the Blob itself.
