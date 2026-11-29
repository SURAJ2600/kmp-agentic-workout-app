#!/usr/bin/env bash
# M04 "Done when" with the database checked at each step (Android emulator, local stack only):
#   1. onboarding_guest_full PHASE=onboard, recorded → assert-profile.sh <uid> full   (+ onboarding time in seconds)
#   2. onboarding_guest_full PHASE=withdraw         → assert-profile.sh <uid> wiped
#   3. onboarding_decline_profile                   → assert-profile.sh <uid> declined
#   e2e/mobile/scripts/onboarding-e2e.sh [device]   default: the first adb device
# Needs ./scripts/dev-up.sh and the dev app installed (./scripts/run-android.sh --no-launch). Evidence lands in
# e2e/artifacts/<timestamp>-onboarding/ (git-ignored): onboarding-full.mp4, Maestro output per step, summary.txt.
# Exit 0 = every step passed.
set -euo pipefail
cd "$(dirname "$0")/../../.."

device="${1:-$(adb devices | awk 'NR > 1 && $2 == "device" { print $1; exit }')}"
[ -n "$device" ] || { echo "No Android device (start one: ./scripts/run-android.sh --no-launch)" >&2; exit 2; }
out="$PWD/e2e/artifacts/$(date +%Y%m%d-%H%M%S)-onboarding"
flows=e2e/mobile/flows
mkdir -p "$out"
echo "Device $device · artifacts $out"

result() { # result <✅|❌> <text>: prints and keeps it for summary.txt
  echo "$1 $2" | tee -a "$out/summary.txt"
}
flow() { # flow <step name> <maestro test args…>: Maestro output in <step>.log, screenshots under <step>/
  local name="$1"
  shift
  if maestro --device "$device" test --test-output-dir "$out/$name" "$@" >"$out/$name.log" 2>&1; then
    result ✅ "flow $name"
  else
    result ❌ "flow $name (see $out/$name.log)"
    tail -n 15 "$out/$name.log" >&2
    return 1
  fi
}
screenshot_value() { # screenshot_value <step> <prefix>: what follows <prefix> in a screenshot name the flow took
  find "$out/$1" -name "$2*.png" | head -n 1 | sed -n "s/.*\/$2\(.*\)\.png$/\1/p"
}
check_db() { # check_db <uid> <expectation>
  if e2e/mobile/scripts/assert-profile.sh "$1" "$2" >>"$out/assert-profile.txt" 2>&1; then
    result ✅ "db $2 ($1)"
  else
    result ❌ "db $2 ($1), see $out/assert-profile.txt"
    return 1
  fi
}

adb -s "$device" shell cmd uimode night yes >/dev/null # dark only during milestones (the owner's speed rules)

# 1. Onboarding, recorded (screenrecord stops by itself after 3 minutes; Ctrl-C-style INT ends it cleanly).
adb -s "$device" shell rm -f /sdcard/onboarding-full.mp4
adb -s "$device" shell screenrecord --time-limit 180 /sdcard/onboarding-full.mp4 &
recorder=$!
status=0
flow onboard -e PHASE=onboard "$flows/onboarding_guest_full.yaml" || status=1
adb -s "$device" shell pkill -INT screenrecord || true
wait "$recorder" || true
sleep 1 # the file is finished just after screenrecord exits
adb -s "$device" pull /sdcard/onboarding-full.mp4 "$out/onboarding-full.mp4" >/dev/null && echo "Recording: $out/onboarding-full.mp4"
[ "$status" -eq 0 ] || exit 1

uid="$(screenshot_value onboard uid-onboarding-full-)"
seconds="$(screenshot_value onboard onboarding-full-done-)"
[ -n "$uid" ] || { result ❌ "no user id from the onboard step"; exit 1; }
result ✅ "onboarding took ${seconds%s} s (Get started → Today, Maestro speed)"
check_db "$uid" full || status=1

# 2. Withdraw on the same install.
flow withdraw -e PHASE=withdraw "$flows/onboarding_guest_full.yaml" || status=1
check_db "$uid" wiped || status=1

# 3. Decline + Profile settings.
if flow declined "$flows/onboarding_decline_profile.yaml"; then
  declined_uid="$(screenshot_value declined uid-onboarding-declined-)"
  check_db "$declined_uid" declined || status=1
else
  status=1
fi

echo "Summary: $out/summary.txt"
exit "$status"
