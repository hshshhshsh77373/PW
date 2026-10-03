---
name: Android build authorization
description: Respect the user's instruction not to run local Android builds without explicit approval.
---

Do not run a local Android build unless the user explicitly authorizes it.

**Why:** The user asked that no local build be run until they say so.

**How to apply:** Avoid Gradle build and install tasks. Use source inspection and non-build checks where possible; ask before running a local build.