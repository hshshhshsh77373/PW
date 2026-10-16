---
name: Terminal console performance
description: Performance constraints for the JavaScript console shown over a live Main PW video.
---

The Terminal/JS console intentionally reuses the active page's WebView so it retains that page's logs and session while video continues. Keep console work incremental: do not rebuild the full log history synchronously, scan all entries to update counters per message, or send unchanged panel bounds back into the page.

**Why:** Opening the console can stall the WebView's page-rendering work while hardware video decoding continues, making the video appear to play over a frozen app.

**How to apply:** For future console changes, preserve the same live WebView and history, keep log rendering bounded and yielded, and avoid redundant work on page/video frames. A separate console WebView would change the console's page context and should not be introduced without an explicit product decision.
