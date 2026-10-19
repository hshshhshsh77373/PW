---
name: Main PW desktop mode persistence
description: Keep desktop-site behavior applied through page and SPA URL changes in the main browser.
---

When Main PW's Desktop Site toggle is enabled, desktop mode must remain applied after any URL change, including same-domain paths and SPA history transitions. Keep the desktop User-Agent for new requests and reassert the wide viewport after page loads, URL/history changes, and site rewrites to viewport metadata. Do not reload on every route; toggling the setting may reload once to change the User-Agent.

**Why:** The user requested desktop mode to persist across website and page changes because toggling off and on was needed to restore the desktop layout.

**How to apply:** Limit this behavior to Main PW's primary browser WebView. Cover full-page loads and same-document history changes, while avoiding navigation reload loops.
