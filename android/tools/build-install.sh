#!/usr/bin/env bash
# Builds the Android reader and installs it on the attached phone.
#
# There is no Android Studio on this machine and no gradle on PATH: the wrapper
# in android/ fetches its own Gradle, and JAVA_HOME is pointed at the Homebrew
# JDK 17 that the Android Gradle Plugin needs. Set JAVA_HOME yourself to
# override.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"

: "${JAVA_HOME:=/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home}"
export JAVA_HOME
if [[ ! -x "$JAVA_HOME/bin/java" ]]; then
  echo "ERROR: no JDK at $JAVA_HOME. brew install openjdk@17, or set JAVA_HOME." >&2
  exit 1
fi

ADB="${ANDROID_HOME:-$HOME/Library/Android/sdk}/platform-tools/adb"
[[ -x "$ADB" ]] || ADB="$(command -v adb || true)"

# The model and the engine are ~145 MB between them and are not in the
# repository; both scripts are no-ops once the files are there.
"$ROOT/tools/fetch-libs.sh"
"$ROOT/tools/fetch-voice.sh"

echo "==> Building..."
./gradlew :app:assembleDebug -q

APK="$ROOT/app/build/outputs/apk/debug/app-debug.apk"
[[ -f "$APK" ]] || { echo "ERROR: no APK at $APK" >&2; exit 1; }
echo "==> Built $(du -h "$APK" | cut -f1)"

if [[ -z "${ADB:-}" || ! -x "$ADB" ]]; then
  echo "No adb found; skipping install. APK is at $APK"
  exit 0
fi

DEVICES="$("$ADB" devices | awk 'NR>1 && $2=="device" {print $1}')"
if [[ -z "$DEVICES" ]]; then
  echo "ERROR: no authorised device. Plug the phone in, unlock it, and allow USB debugging." >&2
  exit 1
fi

for serial in $DEVICES; do
  echo "==> Installing on $serial"
  "$ADB" -s "$serial" install -r "$APK"
done
echo "==> Done. Open betterReader on the phone."
