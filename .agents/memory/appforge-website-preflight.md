---
name: AppForge website preflight
description: User requirement for validating AppForge's target website before repository and build operations.
---

AppForge must normalize and verify the entered target website before making GitHub requests or starting build work. If the URL is invalid or the target cannot be verified, stop the flow and clearly tell the user that no GitHub requests or build were started.

**Why:** The user explicitly asked to avoid redundant build procedures for incorrect or unreachable URLs.

**How to apply:** Preserve this ordering whenever changing AppForge's preview or build flow; validate again immediately before the build if the earlier preview may be stale.
