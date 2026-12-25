#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
: "${ANDROID_HOME:?Set ANDROID_HOME to a valid Android SDK}"
export ANDROID_SDK_ROOT="$ANDROID_HOME"
if [ -x ./gradlew ]; then exec ./gradlew --no-daemon testDebugUnitTest assembleDebug "$@"; fi
exec "${GRADLE:-gradle}" --no-daemon testDebugUnitTest assembleDebug "$@"
