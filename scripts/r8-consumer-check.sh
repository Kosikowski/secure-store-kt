#!/bin/sh
#
# Checks that the library works in an app shrunk by R8 with only the rules the library ships.
#
# What it does
#   Builds the release APK of the r8-consumer module (R8 with full shrinking, optimization and
#   obfuscation; no keep rules of its own), installs it on a device, starts its SelfCheckActivity,
#   which exercises the library (see r8-consumer/README.md), reads the result from logcat and
#   uninstalls the app.
#
# How to run it, from the repository root
#   ./scripts/r8-consumer-check.sh                         # the only connected device
#   ANDROID_SERIAL=emulator-5554 ./scripts/r8-consumer-check.sh
#
# What it needs
#   - adb on the PATH (or in $ANDROID_HOME/platform-tools) and a device or emulator with API 24+
#   - ANDROID_SERIAL when more than one device is connected
#   - whatever ./gradlew needs: JDK 17 and the Android SDK
#   It installs and removes the package com.kosikowski.securestore.r8consumer on the device and
#   touches nothing else there.
#
# Where the result goes
#   Standard output: the self-check's log lines, ending in "RESULT PASS" or "RESULT FAIL" with the
#   stack trace. Exit status 0 for PASS, 1 for FAIL, 2 when no result appeared in time.

set -eu

PACKAGE=com.kosikowski.securestore.r8consumer
TAG=SecureStoreR8Check
APK=r8-consumer/build/outputs/apk/release/r8-consumer-release.apk
TIMEOUT_SECONDS=180

cd "$(dirname "$0")/.."

if ! command -v adb >/dev/null 2>&1 && [ -n "${ANDROID_HOME:-}" ]; then
    PATH="$ANDROID_HOME/platform-tools:$PATH"
fi

if [ -z "${ANDROID_SERIAL:-}" ]; then
    devices=$(adb devices | awk 'NR > 1 && $2 == "device" { print $1 }')
    if [ "$(printf '%s\n' "$devices" | grep -c .)" -ne 1 ]; then
        echo "Connect exactly one device or set ANDROID_SERIAL. Connected:" >&2
        adb devices >&2
        exit 2
    fi
    ANDROID_SERIAL=$devices
fi
export ANDROID_SERIAL

./gradlew :r8-consumer:assembleRelease --console=plain -q

adb install -r "$APK" >/dev/null
trap 'adb uninstall "$PACKAGE" >/dev/null 2>&1 || true' EXIT

# Only lines logged from now on are read; the device's log is not cleared.
start=$(adb shell "date +'%m-%d %H:%M:%S.000'" | tr -d '\r')
adb shell am start -W -n "$PACKAGE/.SelfCheckActivity" >/dev/null

elapsed=0
while [ "$elapsed" -lt "$TIMEOUT_SECONDS" ]; do
    log=$(adb logcat -d -v raw -T "$start" -s "$TAG:I" 2>/dev/null | tr -d '\r' | grep -v '^-----' || true)
    case "$log" in
        *"RESULT PASS"*)
            printf '%s\n' "$log"
            exit 0
            ;;
        *"RESULT FAIL"*)
            printf '%s\n' "$log"
            exit 1
            ;;
    esac
    sleep 2
    elapsed=$((elapsed + 2))
done

echo "No result from $TAG within $TIMEOUT_SECONDS seconds. Crash log of the app, if any:" >&2
adb logcat -d -T "$start" -s AndroidRuntime:E >&2 || true
exit 2
