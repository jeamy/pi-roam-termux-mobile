#!/usr/bin/env bash
# Installs the debug APK over adb and starts it: scripts/install.sh [adb serial]
# MIUI asks on the phone's screen before a new app is installed: unlock it and tap "Install" within about 10 s.
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")/.."
adb=(tools/android-sdk/platform-tools/adb); [ $# -eq 0 ] || adb+=(-s "$1")
"${adb[@]}" install -r android/app/build/outputs/apk/debug/app-debug.apk
"${adb[@]}" shell am start -n org.piroam.mobile/.MainActivity
echo "log: ${adb[*]} shell run-as org.piroam.mobile cat files/log/app.log"
