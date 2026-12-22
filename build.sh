#!/usr/bin/env bash
set -euo pipefail

DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
cd "$DIR"

export JAVA_HOME="${JAVA_HOME:-/mnt/Data/dev/jdk-17}"
export ANDROID_HOME="${ANDROID_HOME:-/mnt/Data/dev/android-sdk}"
export PATH="$JAVA_HOME/bin:$ANDROID_HOME/platform-tools:$PATH"

./gradlew assembleDebug

APK="$DIR/app/build/outputs/apk/debug/app-debug.apk"
echo "APK ready: $APK"

if [[ "${1:-}" == "--install" ]]; then
  adb install -r "$APK"
fi
