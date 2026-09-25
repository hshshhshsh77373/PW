#!/usr/bin/env bash
set -Eeuo pipefail

# Build the signed AppForge Android builder APK.
# The root Gradle wrapper is used because this nested project does not keep a
# second wrapper script. The Android builder still has its own Gradle project
# and local.properties file.

PROJECT_DIR="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
ROOT_DIR="$(cd -- "$PROJECT_DIR/.." && pwd)"
SDK="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-/tmp/android-sdk}}"
CMDLINE_TOOLS_VERSION="13114758"
TOOLS_ARCHIVE="${TMPDIR:-/tmp}/commandlinetools-${CMDLINE_TOOLS_VERSION}.zip"
TOOLS_STAGE="${TMPDIR:-/tmp}/android-cmdline-tools-${CMDLINE_TOOLS_VERSION}"
GRADLE_VERSION="8.7"
GRADLE_HOME="${GRADLE_HOME:-/tmp/gradle-${GRADLE_VERSION}}"
GRADLE_ARCHIVE="${TMPDIR:-/tmp}/gradle-${GRADLE_VERSION}-bin.zip"
GRADLE_STAGE="${TMPDIR:-/tmp}/gradle-${GRADLE_VERSION}-stage"
KEYSTORE="$ROOT_DIR/my-release-key.jks"
APK="$PROJECT_DIR/app/build/outputs/apk/release/app-release.apk"

trap 'printf "\nBuild failed at line %s. See the output above for the first error.\n" "$LINENO" >&2' ERR

die() {
    echo "Error: $*" >&2
    exit 1
}

require_command() {
    command -v "$1" >/dev/null 2>&1 || die "'$1' is required but is not installed."
}

setup_java() {
    require_command java
    local java_bin
    java_bin="$(readlink -f "$(command -v java)")"
    export JAVA_HOME="${JAVA_HOME:-$(dirname "$(dirname "$java_bin")")}"
    export PATH="$JAVA_HOME/bin:$PATH"
    echo "Using Java: $JAVA_HOME"
}

setup_android_sdk() {
    require_command curl
    require_command unzip
    mkdir -p "$SDK/cmdline-tools"

    local sdkmanager="$SDK/cmdline-tools/latest/bin/sdkmanager"
    if [[ ! -x "$sdkmanager" ]]; then
        echo "Android command-line tools not found; downloading them..."
        rm -rf "$SDK/cmdline-tools/latest" "$TOOLS_STAGE"
        mkdir -p "$TOOLS_STAGE"
        curl -fsSL --retry 3 --retry-delay 2 \
            -o "$TOOLS_ARCHIVE" \
            "https://dl.google.com/android/repository/commandlinetools-linux-${CMDLINE_TOOLS_VERSION}_latest.zip"
        unzip -q "$TOOLS_ARCHIVE" -d "$TOOLS_STAGE"
        [[ -x "$TOOLS_STAGE/cmdline-tools/bin/sdkmanager" ]] \
            || die "Downloaded Android command-line tools have an unexpected layout."
        mv "$TOOLS_STAGE/cmdline-tools" "$SDK/cmdline-tools/latest"
        rm -rf "$TOOLS_STAGE" "$TOOLS_ARCHIVE"
    fi

    export ANDROID_SDK_ROOT="$SDK"
    export ANDROID_HOME="$SDK"
    export PATH="$SDK/cmdline-tools/latest/bin:$SDK/platform-tools:$SDK/emulator:$PATH"

    echo "Accepting Android SDK licenses..."
    yes | "$sdkmanager" --sdk_root="$SDK" --licenses >/dev/null || true
    echo "Installing Android SDK packages..."
    "$sdkmanager" --sdk_root="$SDK" \
        "platform-tools" \
        "platforms;android-36" \
        "build-tools;36.0.0"
}

setup_gradle() {
    require_command curl
    require_command unzip

    if [[ ! -x "$GRADLE_HOME/bin/gradle" ]]; then
        echo "Gradle $GRADLE_VERSION not found; downloading it..."
        rm -rf "$GRADLE_STAGE"
        mkdir -p "$GRADLE_STAGE" "$(dirname "$GRADLE_HOME")"
        curl -fsSL --retry 3 --retry-delay 2 \
            -o "$GRADLE_ARCHIVE" \
            "https://services.gradle.org/distributions/gradle-${GRADLE_VERSION}-bin.zip"
        unzip -q "$GRADLE_ARCHIVE" -d "$GRADLE_STAGE"
        [[ -x "$GRADLE_STAGE/gradle-${GRADLE_VERSION}/bin/gradle" ]] \
            || die "Downloaded Gradle has an unexpected layout."
        rm -rf "$GRADLE_HOME"
        mv "$GRADLE_STAGE/gradle-${GRADLE_VERSION}" "$GRADLE_HOME"
        rm -rf "$GRADLE_STAGE" "$GRADLE_ARCHIVE"
    fi
}

main() {
    [[ -f "$PROJECT_DIR/settings.gradle" ]] || die "Android builder Gradle project not found."
    [[ -f "$KEYSTORE" ]] || die "Signing keystore not found: $KEYSTORE"

    setup_java
    setup_android_sdk
    setup_gradle

    printf 'sdk.dir=%s\n' "$SDK" > "$PROJECT_DIR/local.properties"
    export KEYSTORE_FILE="$KEYSTORE"

    echo "Building signed AppForge builder release APK..."
    "$GRADLE_HOME/bin/gradle" -p "$PROJECT_DIR" :app:assembleRelease \
        --no-daemon --stacktrace -x lint -x lintRelease -x lintDebug

    [[ -f "$APK" ]] || die "Gradle completed but the AppForge release APK was not created."
    printf "\nAppForge release APK:\n"
    ls -lh "$APK"
}

main "$@"