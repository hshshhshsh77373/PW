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

Do this exactly. **Do not send the PAT to me.** These commands will ask for it privately, convert it, and replace the old hardcoded value automatically.

## 1. Replace the web PAT

Open the Replit Shell at the project root and paste this whole command:

```bash
read -rsp "Paste new web ghp PAT: " NEW_PAT
printf '\n'
export NEW_PAT

python3 - <<'PY'
import os
import re
from pathlib import Path

pat = os.environ["NEW_PAT"].strip()
if not pat:
    raise SystemExit("PAT was empty")

path = Path("web/server.mjs")
text = path.read_text()

new_value = "const _x = [" + ", ".join(str(ord(c)) for c in pat) + "];"
updated, count = re.subn(
    r"const _x = \[[^\]]*\];",
    new_value,
    text,
    count=1,
    flags=re.DOTALL,
)

if count != 1:
    raise SystemExit("Could not find the web _x PAT array")

path.write_text(updated)
print("Web PAT replaced in web/server.mjs")
PY

unset NEW_PAT
```

This replaces the old value in:

```text
web/server.mjs
```

Specifically, it replaces the old:

```javascript
const _x = [ ... ];
```

## 2. Replace the AppForge PAT

Paste this as a separate command:

```bash
read -rsp "Paste new AppForge ghp PAT: " NEW_PAT
printf '\n'
export NEW_PAT

python3 - <<'PY'
import os
import re
from pathlib import Path

pat = os.environ["NEW_PAT"].strip()
if not pat:
    raise SystemExit("PAT was empty")

key = [0x4A, 0x2B, 0x7C, 0x13, 0x5E, 0x82, 0x91, 0xD4]
encoded = [
    ord(char) ^ key[index % len(key)]
    for index, char in enumerate(pat)
]

rows = []
for index in range(0, len(encoded), 8):
    rows.append(", ".join(str(value) for value in encoded[index:index + 8]))

new_value = "private val _e = intArrayOf(\n        "
new_value += ",\n        ".join(rows)
new_value += "\n    )"

path = Path(
    "android-builder/app/src/main/java/com/appforge/builder/DefaultPat.kt"
)
text = path.read_text()

updated, count = re.subn(
    r"private val _e = intArrayOf\([\s\S]*?\n    \)",
    new_value,
    text,
    count=1,
)

if count != 1:
    raise SystemExit("Could not find the AppForge _e PAT array")

path.write_text(updated)
print("AppForge PAT replaced in DefaultPat.kt")
PY

unset NEW_PAT
```

This replaces the old value in:

```text
android-builder/app/src/main/java/com/appforge/builder/DefaultPat.kt
```

Specifically, it replaces the old:

```kotlin
private val _e = intArrayOf(
    ...
)
```

Keep the `_k` array unchanged.

## 3. Check the files

Run:

```bash
git diff --check
```

Do not paste the diff here because the numeric arrays can be used to reconstruct the PAT.

## Important

- For the **web builder**, restart the web server after changing the file.
- For **AppForge**, a new APK must be built before the replacement is included:
  ```bash
  ./android-builder/AppForgeBuild.sh
  ```
- If AppForge already has an old PAT saved in its app settings, that saved value overrides the hardcoded fallback. Clear the saved PAT or clear the app data if you want it to use the new hardcoded value.
- Revoke the old PAT in GitHub after confirming the new one works.