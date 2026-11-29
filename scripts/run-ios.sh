#!/usr/bin/env bash
# Builds the dev iOS app (scheme iosApp, Debug = dev, app.yeahbuddy.dev → local server at localhost:8080),
# installs it on a simulator and opens it.
#   ./scripts/run-ios.sh               boot "iPhone 17 Pro" if it isn't running
#   ./scripts/run-ios.sh --no-launch   install only (E2E flows launch the app themselves)
#   SIMULATOR="iPhone 17 Pro Max" ./scripts/run-ios.sh
# Prints the simulator UDID on the last line.
set -euo pipefail
cd "$(dirname "$0")/.."

name="${SIMULATOR:-iPhone 17 Pro}"
source scripts/dev-app.sh
app_id="$dev_app_id"

udid="$(xcrun simctl list devices available | grep -E "^ +$name \(" | head -1 | grep -oE '[0-9A-F-]{36}' || true)"
if [ -z "$udid" ]; then echo "No available simulator named \"$name\" (xcrun simctl list devices)." >&2; exit 1; fi
echo "==> Booting $name ($udid)" >&2
xcrun simctl bootstatus "$udid" -b >/dev/null
open -a Simulator --args -CurrentDeviceUDID "$udid"

echo "==> Building the dev app" >&2
(cd iosApp && xcodegen generate --quiet --use-cache) # --use-cache: skip when project.yml and files are unchanged
xcodebuild -project iosApp/iosApp.xcodeproj -scheme iosApp -configuration Debug \
  -destination "id=$udid" -derivedDataPath iosApp/build.noindex CODE_SIGN_IDENTITY=- CODE_SIGNING_REQUIRED=NO -quiet build >&2

echo "==> Installing $app_id" >&2
xcrun simctl install "$udid" iosApp/build.noindex/Build/Products/Debug-iphonesimulator/YeahBuddy.app
if [ "${1:-}" != "--no-launch" ]; then xcrun simctl launch "$udid" "$app_id" >&2; fi
echo "$udid"
