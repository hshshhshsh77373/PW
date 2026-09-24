---
name: Android release build prerequisites
description: Container builds need an explicit Java/Android SDK bootstrap before Gradle can run.
---

The Android project may not start with Java, an Android SDK, or a root Gradle wrapper available in the shell. A release build must first ensure those toolchain prerequisites exist and that the project has a usable wrapper/local SDK path.

**Why:** The requested release command initially failed before compilation because the container lacked Java, the wrapper entry point, and SDK discovery.

**How to apply:** Check Java, the wrapper, and Android SDK availability before debugging app code; then verify the signed APK with `apksigner`.