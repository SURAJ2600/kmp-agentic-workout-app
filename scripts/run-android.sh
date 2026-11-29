#!/usr/bin/env bash
# Builds the dev Android app (app.yeahbuddy.dev → local server at 10.0.2.2:8080), installs it and opens it.
#   ./scripts/run-android.sh               boot the Pixel8_API34 emulator if no device is connected
#   ./scripts/run-android.sh --no-launch   install only (E2E flows launch the app themselves)
#   AVD=Other_AVD ./scripts/run-android.sh
# Prints the device serial on the last line.
set -euo pipefail
cd "$(dirname "$0")/.."

avd="${AVD:-Pixel8_API34}"
source scripts/dev-app.sh
app_id="$dev_app_id"
# The `emulator` on PATH can be a broken shim; use the SDK's own binary.
sdk="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
adb="$sdk/platform-tools/adb"

first_device() { "$adb" devices | awk 'NR > 1 && $2 == "device" { print $1; exit }'; }

serial="${ANDROID_SERIAL:-$(first_device)}" # ANDROID_SERIAL picks one when a phone is also plugged in
if [ -z "$serial" ]; then
  echo "==> Booting emulator $avd" >&2
  nohup "$sdk/emulator/emulator" -avd "$avd" -no-boot-anim -no-snapshot-save >/dev/null 2>&1 &
  "$adb" wait-for-device
  until [ "$("$adb" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ]; do sleep 2; done
  serial="$(first_device)"
fi

echo "==> Installing $app_id on $serial" >&2
ANDROID_SERIAL="$serial" ./gradlew --quiet :androidApp:installDevDebug >&2

if [ "${1:-}" != "--no-launch" ]; then
  "$adb" -s "$serial" shell am start -n "$app_id/app.yeahbuddy.android.MainActivity" >&2
fi
echo "$serial"
