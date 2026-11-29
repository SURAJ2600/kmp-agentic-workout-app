#!/usr/bin/env bash
# M05: is the rest timer's notification in the shade right now? Reads Android's notification list over adb.
#   e2e/mobile/scripts/assert-rest-notification.sh [running|alert] [device]
#   running (default)  the silent countdown while a rest runs (channel rest_timer_running, "Resting")
#   alert              the "Rest done" alert at 0:00 (channel rest_timer: sound + buzz, shown on the lock screen)
# Prints the notification's title and text; exits 1 if it isn't there. Needs notifications allowed for the app
# (adb shell pm grant app.yeahbuddy.dev android.permission.POST_NOTIFICATIONS). Android only: iOS has no adb.
set -euo pipefail
kind="${1:-running}"
device="${2:-${ANDROID_SERIAL:-$(adb devices | awk 'NR > 1 && $2 == "device" { print $1; exit }')}}"
app="${APP_ID:-app.yeahbuddy.dev}"
case "$kind" in
  running) channel=rest_timer_running ;;
  alert) channel=rest_timer ;;
  *) echo "Unknown kind: $kind (running | alert)" >&2; exit 2 ;;
esac

# One block per posted notification: from its "NotificationRecord(" line up to the next one.
record="$(adb -s "$device" shell dumpsys notification --noredact | awk -v app="pkg=$app " -v ch="channel=$channel " '
  /NotificationRecord\(/ { on = index($0, app) && index($0, ch) }
  on' )"
if [ -z "$record" ]; then
  echo "❌ No $kind rest notification ($channel) from $app on $device" >&2
  exit 1
fi
title="$(echo "$record" | sed -n 's/.*android\.title=String (\(.*\))/\1/p' | head -1)"
text="$(echo "$record" | sed -n 's/.*android\.text=String (\(.*\))/\1/p' | head -1)"
echo "✅ $kind rest notification ($channel): \"$title\" / \"$text\""
