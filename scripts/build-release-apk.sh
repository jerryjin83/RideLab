#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT_DIR"

INSTALL=false
SKIP_TESTS=false
INK_EDITION=false
for arg in "$@"; do
    case "$arg" in
        --install) INSTALL=true ;;
        --skip-tests) SKIP_TESTS=true ;;
        --ink) INK_EDITION=true ;;
        -h|--help)
            cat <<'USAGE'
Usage: scripts/build-release-apk.sh [--ink] [--install] [--skip-tests]

Builds the release APK, runs unit tests by default, and validates package
metadata, ZIP integrity, alignment, and the signature when release signing is
configured. --install installs and launches it on one connected Android 11+
device/emulator. --skip-tests omits the unit-test task.
--ink builds a separately installable INK edition with application ID
com.isaac.ridelab.ink and an INK launcher label.

Optional release signing (all four variables are required):
  RIDELAB_RELEASE_STORE_FILE
  RIDELAB_RELEASE_STORE_PASSWORD
  RIDELAB_RELEASE_KEY_ALIAS
  RIDELAB_RELEASE_KEY_PASSWORD

Without signing variables, the build output is an unsigned APK and cannot be
installed directly. Keep signing credentials outside the repository.
USAGE
            exit 0
            ;;
        *)
            printf 'Unknown option: %s\n' "$arg" >&2
            exit 2
            ;;
    esac
done

SIGNING_VALUES=(
    "${RIDELAB_RELEASE_STORE_FILE:-}"
    "${RIDELAB_RELEASE_STORE_PASSWORD:-}"
    "${RIDELAB_RELEASE_KEY_ALIAS:-}"
    "${RIDELAB_RELEASE_KEY_PASSWORD:-}"
)
HAS_RELEASE_SIGNING=false
SIGNING_VALUE_COUNT=0
for value in "${SIGNING_VALUES[@]}"; do
    if [[ -n "$value" ]]; then
        SIGNING_VALUE_COUNT=$((SIGNING_VALUE_COUNT + 1))
    fi
done
if [[ "$SIGNING_VALUE_COUNT" -eq 4 ]]; then
    HAS_RELEASE_SIGNING=true
elif [[ "$SIGNING_VALUE_COUNT" -ne 0 ]]; then
    echo "Release signing requires all four RIDELAB_RELEASE_* variables." >&2
    exit 1
fi

if [[ -n "${ANDROID_SDK_ROOT:-}" ]]; then
    SDK_ROOT="$ANDROID_SDK_ROOT"
elif [[ -n "${ANDROID_HOME:-}" ]]; then
    SDK_ROOT="$ANDROID_HOME"
elif [[ -d "$HOME/Library/Android/sdk" ]]; then
    SDK_ROOT="$HOME/Library/Android/sdk"
else
    SDK_ROOT="$HOME/Android/Sdk"
fi

BUILD_TOOLS_DIR="$SDK_ROOT/build-tools/36.0.0"
for tool in aapt apksigner zipalign; do
    if [[ ! -x "$BUILD_TOOLS_DIR/$tool" ]]; then
        printf 'Missing Android SDK tool: %s\n' "$BUILD_TOOLS_DIR/$tool" >&2
        exit 1
    fi
done

if [[ "$INSTALL" == true ]]; then
    if [[ "$HAS_RELEASE_SIGNING" != true ]]; then
        echo "--install requires a signed release APK. Configure all RIDELAB_RELEASE_* variables." >&2
        exit 1
    fi
    if ! command -v adb >/dev/null 2>&1; then
        echo "adb was not found on PATH; install Android platform-tools or add adb to PATH." >&2
        exit 1
    fi
    DEVICE_COUNT="$(adb devices | awk 'NR > 1 && $2 == "device" { count++ } END { print count+0 }')"
    if [[ "$DEVICE_COUNT" -ne 1 ]]; then
        echo "--install requires exactly one authorized Android device/emulator; found $DEVICE_COUNT." >&2
        exit 1
    fi
    DEVICE_API="$(adb shell getprop ro.build.version.sdk | tr -d '\r')"
    if [[ ! "$DEVICE_API" =~ ^[0-9]+$ ]] || (( DEVICE_API < 30 )); then
        echo "Device API level must be 30 or higher; found ${DEVICE_API:-unknown}." >&2
        exit 1
    fi
fi

GRADLE_TASKS=()
if [[ "$SKIP_TESTS" == false ]]; then
    GRADLE_TASKS+=(":app:testDebugUnitTest")
fi
GRADLE_TASKS+=(":app:assembleRelease")
if [[ "$INK_EDITION" == true ]]; then
    GRADLE_TASKS=("-PinkEdition=true" "${GRADLE_TASKS[@]}")
    EXPECTED_APPLICATION_ID="com.isaac.ridelab.ink"
    APK_BASENAME="RideLab-INK"
else
    EXPECTED_APPLICATION_ID="com.isaac.ridelab"
    APK_BASENAME="RideLab"
fi

echo "Building ${APK_BASENAME} release APK..."
sh ./gradlew --no-daemon "${GRADLE_TASKS[@]}"

APK_DIR="$ROOT_DIR/app/build/outputs/apk/release"
PRESERVED_APK_DIR="$ROOT_DIR/app/build/outputs/ridelab"
mkdir -p "$PRESERVED_APK_DIR"
APK_PATH=""
for candidate in "$APK_DIR/app-release.apk" "$APK_DIR/app-release-unsigned.apk"; do
    if [[ -f "$candidate" ]]; then
        APK_PATH="$candidate"
        break
    fi
done
if [[ -z "$APK_PATH" ]]; then
    echo "Gradle completed but no release APK was found in $APK_DIR." >&2
    exit 1
fi

if [[ "$HAS_RELEASE_SIGNING" == true ]]; then
    if [[ "$INK_EDITION" == true ]]; then
        SIGNED_APK="$PRESERVED_APK_DIR/${APK_BASENAME}-release-signed.apk"
    else
        SIGNED_APK="$APK_DIR/${APK_BASENAME}-release-signed.apk"
    fi
    "$BUILD_TOOLS_DIR/apksigner" sign \
        --ks "$RIDELAB_RELEASE_STORE_FILE" \
        --ks-key-alias "$RIDELAB_RELEASE_KEY_ALIAS" \
        --ks-pass env:RIDELAB_RELEASE_STORE_PASSWORD \
        --key-pass env:RIDELAB_RELEASE_KEY_PASSWORD \
        --out "$SIGNED_APK" "$APK_PATH"
    APK_PATH="$SIGNED_APK"
fi

if [[ "$INK_EDITION" == true ]]; then
    if [[ "$HAS_RELEASE_SIGNING" != true ]]; then
        INK_UNSIGNED_APK="$PRESERVED_APK_DIR/RideLab-INK-release-unsigned.apk"
        cp "$APK_PATH" "$INK_UNSIGNED_APK"
        APK_PATH="$INK_UNSIGNED_APK"
    fi
else
    if [[ "$APK_PATH" == *-unsigned.apk ]]; then
        cp "$APK_PATH" "$PRESERVED_APK_DIR/RideLab-release-unsigned.apk"
    fi
fi

BADGING="$("$BUILD_TOOLS_DIR/aapt" dump badging "$APK_PATH")"
printf '%s\n' "$BADGING" | grep -q "^package: name='$EXPECTED_APPLICATION_ID'" || {
    echo "APK package name is not $EXPECTED_APPLICATION_ID." >&2
    exit 1
}
printf '%s\n' "$BADGING" | grep -q "sdkVersion:'30'" || {
    echo "APK minSdkVersion is not Android 11 / API 30." >&2
    exit 1
}
printf '%s\n' "$BADGING" | grep -q "targetSdkVersion:'36'" || {
    echo "APK targetSdkVersion is not 36." >&2
    exit 1
}
LAUNCH_COMPONENT="$(printf '%s\n' "$BADGING" | sed -n "s/^launchable-activity: name='\([^']*\)'.*/\1/p" | head -n 1)"
if [[ -z "$LAUNCH_COMPONENT" ]]; then
    echo "APK has no launcher activity." >&2
    exit 1
fi

unzip -t "$APK_PATH" >/dev/null
"$BUILD_TOOLS_DIR/zipalign" -c -v 4 "$APK_PATH" >/dev/null
if [[ "$APK_PATH" == *-unsigned.apk ]]; then
    if [[ "$INSTALL" == true ]]; then
        echo "Cannot install the unsigned release APK." >&2
        exit 1
    fi
    echo "Signature: unsigned (set RIDELAB_RELEASE_* variables for a distributable signed APK)"
else
    "$BUILD_TOOLS_DIR/apksigner" verify --verbose "$APK_PATH"
fi

if [[ "$INK_EDITION" == true && -f "$PRESERVED_APK_DIR/RideLab-release-unsigned.apk" ]]; then
    cp "$PRESERVED_APK_DIR/RideLab-release-unsigned.apk" "$APK_DIR/app-release-unsigned.apk"
fi

echo "APK validation passed:"
echo "  file: $APK_PATH"
echo "  $(printf '%s\n' "$BADGING" | grep "^package:" | head -n 1)"
echo "  launcher: $LAUNCH_COMPONENT"
echo "  size: $(du -h "$APK_PATH" | awk '{print $1}')"

if [[ "$INSTALL" == true ]]; then
    adb install -r "$APK_PATH"
    adb shell am start -n "$EXPECTED_APPLICATION_ID/$LAUNCH_COMPONENT"
    echo "RideLab launch request sent to connected API $DEVICE_API device."
fi
