---
name: Android release build prerequisites
description: Container builds need an explicit Java/Android SDK bootstrap before Gradle can run.
---

The Android project may not start with Java, an Android SDK, or a root Gradle wrapper available in the shell. A release build must first ensure those toolchain prerequisites exist and that the project has a usable wrapper/local SDK path. Nested Android projects may also require their own declared Gradle version instead of the root wrapper.

**Why:** The requested release command initially failed before compilation because the container lacked Java, the wrapper entry point, and SDK discovery. The nested builder then hit a Kotlin/Gradle API incompatibility when run with root Gradle 9.2.1 even though its wrapper properties declared Gradle 8.7.

**How to apply:** Check Java, the wrapper, and Android SDK availability before debugging app code; honor each project’s declared Gradle version; then verify the signed APK with `apksigner`. If sdkmanager leaves a corrupted platform download, remove that incomplete platform and its temporary package cache before retrying.