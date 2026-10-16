---
name: Browser download scope
description: The user's expected file-download coverage in the Main App browser.
---

The Main App browser should support downloads across websites and file types, including ordinary attachment responses, direct file links, inline images, and browser-generated blob files.

**Why:** The user explicitly asked that the app download every type of file from every website.

**How to apply:** Keep the main WebView download path broad and preserve site cookies/referrers where available. Do not promise success when a remote site requires unavailable authentication, blocks non-browser requests, uses DRM, or exposes data only through an unsupported flow; report those limits clearly.
