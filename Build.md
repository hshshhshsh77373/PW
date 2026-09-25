# Build commands

The project contains three independently buildable apps. Each named build script
script can be started from any directory; it resolves paths relative to the
script itself.

## Requirements

- Java must be available in the environment for Android builds.
- `curl` and `unzip` are required the first time an Android build runs.
- The root signing key must exist at:

  `my-release-key.jks`

The Android scripts automatically:

1. Use `ANDROID_SDK_ROOT`, then `ANDROID_HOME`, or `/tmp/android-sdk`.
2. Download Android command-line tools when `sdkmanager` is missing.
3. Accept SDK licenses non-interactively.
4. Install `platform-tools`, Android platform 36, and build-tools 36.0.0.
5. Write the SDK path to the app's `local.properties`.
6. Build and verify the signed release APK.

The SDK cache is shared by both Android scripts, so the second build does not
download the tools again.

The AppForge script also downloads and caches Gradle 8.7. This matches the
Gradle version declared for the nested Android builder and avoids using an
incompatible root Gradle version.

## PW Live Android app

From the repository root:

```bash
./PWLiveBuild.sh
```

Output:

```text
app/build/outputs/apk/release/app-release.apk
```

## AppForge Android builder app

From the repository root:

```bash
./android-builder/AppForgeBuild.sh
```

The script uses the root `gradlew` with the nested `android-builder` project and
the root `my-release-key.jks`.

Output:

```text
android-builder/app/build/outputs/apk/release/app-release.apk
```

## APK Builder web app

From the repository root:

```bash
./web/APKBuilderBuild.sh
```

This installs the web app's npm dependencies when needed and runs the web build
check (`node --check server.mjs`). The web app is a Node/Express server, so it
does not produce a bundled static directory.

To run it after building:

```bash
cd web
npm start
```

The configured Replit workflow runs the equivalent command:

```bash
node web/server.mjs
```