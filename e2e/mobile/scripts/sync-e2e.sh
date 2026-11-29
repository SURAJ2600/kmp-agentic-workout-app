#!/usr/bin/env bash
# M06 "Done when" with the server checked in the middle (Android emulator, local stack only):
#   1. sync_two_devices PHASE=a   phone A logs 3 × 60 kg × 12 offline, network back → "Last backed up just now"
#   2. assert-sync.sh             Postgres has the account's workout and its 3 sets of 60 kg × 12
#   3. sync_two_devices PHASE=b   cleared app ("phone B") signs in → "Last time 60 × 12" → suggests 62.5
#   e2e/mobile/scripts/sync-e2e.sh [device]   default: the first adb device
# Needs ./scripts/dev-up.sh and the dev app installed (./scripts/run-android.sh --no-launch). Evidence lands in
# e2e/artifacts/<timestamp>-sync/ (git-ignored): the flows' recordings and screenshots, summary.txt with durations.
# Exit 0 = every step passed.
set -euo pipefail
cd "$(dirname "$0")/../../.."

device="${1:-$(adb devices | awk 'NR > 1 && $2 == "device" { print $1; exit }')}"
[ -n "$device" ] || { echo "No Android device (start one: ./scripts/run-android.sh --no-launch)" >&2; exit 2; }
source scripts/dev-app.sh
run_id="$(date +%Y%m%d%H%M%S)"
out="$PWD/e2e/artifacts/$(date +%Y%m%d-%H%M%S)-sync"
flow=e2e/mobile/flows/sync_two_devices.yaml
mkdir -p "$out"
echo "Device $device · account e2e-sync-$run_id@example.test · artifacts $out"

result() { echo "$1 $2" | tee -a "$out/summary.txt"; }
phase() { # phase <a|b>: Maestro output in phase-<x>.log, screenshots and recording under phase-<x>/
  local start=$SECONDS
  if maestro --device "$device" test --test-output-dir "$out/phase-$1" -e APP_ID="$dev_app_id" \
    -e PHASE="$1" -e RUN_ID="$run_id" "$flow" >"$out/phase-$1.log" 2>&1; then
    result ✅ "phone $1 ($((SECONDS - start)) s)"
  else
    result ❌ "phone $1 ($((SECONDS - start)) s, see $out/phase-$1.log)"
    tail -n 15 "$out/phase-$1.log" >&2
    return 1
  fi
}

adb -s "$device" shell cmd uimode night yes >/dev/null # dark only during milestones (the owner's speed rules)
phase a
start=$SECONDS
if e2e/mobile/scripts/assert-sync.sh "e2e-sync-$run_id@example.test" 1 3 60 12 >"$out/assert-sync.txt" 2>&1; then
  result ✅ "server has the workout ($((SECONDS - start)) s): $(cat "$out/assert-sync.txt")"
else
  result ❌ "server check: $(cat "$out/assert-sync.txt")"
  exit 1
fi
phase b
