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

## GitHub PAT rotation

The web builder and AppForge Android builder use the same GitHub API permissions
but keep their PAT fallback in different places. Do not paste a real PAT into
this document, commit messages, or terminal output. If a PAT has ever been
committed to the repository, revoke it in GitHub and create a replacement.

### Web builder (`web/server.mjs`)

The web builder resolves its PAT in this order:

1. `GITHUB_PAT` environment variable (recommended for Render/Replit)
2. `web/.pat` local override file (created by the web UI after using the
   **Set PAT** flow)
3. The obfuscated fallback stored in the `_x` character-code array near the top
   of `web/server.mjs`

To change the hardcoded fallback, edit only the `_x` array and replace it with
the character codes for the new token. This command prints only the numeric
array, not the token:

```bash
read -rsp "New web PAT: " NEW_PAT
export NEW_PAT
python3 - <<'PY'
import os
pat = os.environ["NEW_PAT"]
print(", ".join(str(ord(char)) for char in pat))
PY
unset NEW_PAT
```

Copy the numeric output into `_x` in `web/server.mjs`. Prefer setting
`GITHUB_PAT` as a deployment/workspace secret instead; it takes precedence over
the hardcoded fallback and does not require a source change. Restart the web
server after changing the environment value.

### AppForge Android builder (`android-builder/.../DefaultPat.kt`)

The AppForge fallback is in:

```text
android-builder/app/src/main/java/com/appforge/builder/DefaultPat.kt
```

Replace the entire `_e = intArrayOf(...)` value. Keep `_k` unchanged. Each
encoded value is calculated as:

```text
new_character_code XOR _k[index modulo 8]
```

Generate the replacement values without displaying the PAT:

```bash
read -rsp "New AppForge PAT: " NEW_PAT
export NEW_PAT
python3 - <<'PY'
import os

pat = os.environ["NEW_PAT"]
key = [0x4A, 0x2B, 0x7C, 0x13, 0x5E, 0x82, 0x91, 0xD4]
encoded = [ord(char) ^ key[index % len(key)] for index, char in enumerate(pat)]
print(", ".join(str(value) for value in encoded))
PY
unset NEW_PAT
```

Copy that numeric output into `_e`. The AppForge source fallback is used only
when the app has no user-supplied token. A token entered through the AppForge
PAT setup screen is validated and stored in Android DataStore under
`github_pat`, and takes precedence over `DefaultPat.value`. To force the app
back to the fallback, clear the saved PAT from the app settings or clear the
app's data.

After changing `DefaultPat.kt`, rebuild the AppForge APK with:

```bash
./android-builder/AppForgeBuild.sh
```

### GitHub Actions

The release workflow uses GitHub's built-in `${{ secrets.GITHUB_TOKEN }}` for
publishing releases. It is separate from the PAT used by the web builder and
AppForge app; do not replace it with a hardcoded PAT.

### Recommended long-term setup

- Store `GITHUB_PAT` in the deployment/workspace secret manager.
- Use the AppForge in-app PAT setup instead of relying on the bundled fallback.
- Give the token only the repository and workflow permissions required by the
  builder.
- Revoke the old token immediately after rotation.