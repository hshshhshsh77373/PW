---
name: Release signing parity
description: The release keystore location and CI decode destination must stay aligned.
---

Gradle release signing and CI keystore restoration must use the same root-level keystore path; the tracked base64 source is the input for CI restoration.

**Why:** A valid keystore in a module subdirectory does not satisfy a Gradle signing configuration that resolves the root project keystore, causing release builds to fail or CI to produce no signed APK.

**How to apply:** When changing release signing configuration or the keystore source, verify the local build path and the GitHub Actions decode destination together.