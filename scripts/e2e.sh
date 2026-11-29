#!/usr/bin/env bash
# End-to-end tests for what a change touches, against the local stack.
#   ./scripts/e2e.sh                    suites picked by .claude/skills/e2e/scope.sh (changes vs main)
#   ./scripts/e2e.sh --base HEAD~1      ... vs another base
#   ./scripts/e2e.sh --all              everything: ios, android, web, api
#   ./scripts/e2e.sh --only ios,web     just these suites (an explicit ios is always run)
#   ./scripts/e2e.sh --both-phones      also run iOS (default during milestones: Android only, the owner 2026-11-18)
#   ./scripts/e2e.sh --themes light,dark   themes to run (default: dark only)
#   ./scripts/e2e.sh --regression       every Maestro flow (default --changed: only the flows the change needs)
#   ./scripts/e2e.sh --flows a,b        just these Maestro flows (names in e2e/mobile/flows, without .yaml)
# Fix/iterate loops: the default. Right before merge, once: ./scripts/e2e.sh --regression
# Final pre-launch run (after all milestones): ./scripts/e2e.sh --all --both-phones --themes light,dark
# Suites:
#   ios / android  Maestro flows in e2e/mobile/flows on the dev app, in each theme from --themes. When both are in
#                  scope they run in parallel (iPhone 17 Pro simulator + Pixel8_API34 emulator). --changed picks
#                  the flows changed vs --base (a changed subflow brings the flows that use it) + smoke_shell;
#                  --regression and --all run them all. Android animations are off during the run (restored after).
#   web            Playwright (e2e/web), desktop + mobile projects.
#   api            /healthz (liveness + version), /readyz (db up), /v1/config (200 + X-Server-Version).
# web starts at once in the background (it needs no devices or stack); ios, android and api start the local stack
# first (scripts/dev-up.sh), and api runs as soon as it is up. Afterwards the design frames of the platforms that
# ran are captured for the design check. Everything lands in e2e/artifacts/<timestamp>/
# (git-ignored) with a summary; the exit code is non-zero if any case failed.
set -euo pipefail
cd "$(dirname "$0")/.."
root="$PWD"

usage() { sed -n '2,23p' "$0" | sed 's/^# \{0,1\}//'; }

base=main
suites=""
explicit=false    # --only: run exactly what was asked
both_phones=false # --both-phones: keep ios in the suites scope.sh / --all pick
themes="dark"
flow_set=changed # changed | regression | list (--flows)
flow_list=""
while [ $# -gt 0 ]; do
  case "$1" in
    --all) suites="ios android web api"; flow_set=regression ;;
    --regression) flow_set=regression ;;
    --changed) flow_set=changed ;;
    --flows) flow_set=list; flow_list="${2//,/ }"; shift ;;
    --only) suites="${2//,/ }"; explicit=true; shift ;;
    --both-phones) both_phones=true ;;
    --themes) themes="${2//,/ }"; shift ;;
    --base) base="$2"; shift ;;
    -h | --help) usage; exit 0 ;;
    *) echo "Unknown option: $1" >&2; usage >&2; exit 2 ;;
  esac
  shift
done
[ -n "$suites" ] || suites="$(.claude/skills/e2e/scope.sh "$base" | tr '\n' ' ')"
if ! $explicit && ! $both_phones && [[ " $suites " == *" ios "* ]]; then
  suites="$(echo " $suites " | sed 's/ ios / /')"
  [[ " $suites " == *" android "* ]] || suites="$suites android" # an iOS-only change still gets a phone run
  echo "==> iOS E2E skipped during milestones (Android only); use --both-phones for the final run"
fi
for theme in $themes; do
  case "$theme" in light | dark) ;; *) echo "Unknown theme: $theme" >&2; exit 2 ;; esac
done
for suite in $suites; do
  case "$suite" in ios | android | web | api | none) ;; *) echo "Unknown suite: $suite" >&2; exit 2 ;; esac
done
has() { [[ " $suites " == *" $1 "* ]]; }
if has none; then
  echo "Nothing to E2E: the change (vs $base) touches no app, web or server code. Use --all to run everything."
  exit 0
fi

out="$root/e2e/artifacts/$(date +%Y%m%d-%H%M%S)"
mkdir -p "$out/results"
echo "E2E suites: $suites"
echo "Artifacts:  $out"

# Each case writes one result file, so jobs running in parallel never write to the same file.
record() { # record <case name> <exit code>
  local mark=✅
  [ "$2" -eq 0 ] || mark=❌
  echo "$mark $1" >"$out/results/${1// /_}"
  echo "$mark $1"
}
logged() { # logged <log file> <command...>: runs the command with all its output going to the log file
  local log="$1"
  shift
  "$@" >"$log" 2>&1
}
check() { # check <case name> <command...>: runs the command (set -e doesn't stop on its failure) and records it
  local name="$1"
  shift
  if "$@"; then record "$name" 0; else record "$name" 1; fi
}

source scripts/dev-app.sh
app_id="$dev_app_id"
flows="$root/e2e/mobile/flows"
jobs_started=()

# ---- which Maestro flows: changed (default), regression (all) or a list --------------------------------------
changed_flows() { # the flows changed vs $base, the flows using a changed subflow (at any depth), and smoke_shell
  local dir=e2e/mobile/flows changed file subs grown
  changed="$( {
    git diff --name-only "$base"...HEAD -- "$dir"
    git diff --name-only -- "$dir"
    git diff --name-only --cached -- "$dir"
    git ls-files --others --exclude-standard -- "$dir"
  } | sort -u)"
  # Changed subflows, then every subflow that runs one of them, until nothing new is added.
  subs=" $(sed -n "s|^$dir/subflows/||p" <<<"$changed" | xargs) "
  grown=true
  while $grown; do
    grown=false
    for file in "$flows"/subflows/*.yaml; do
      [[ "$subs" == *" $(basename "$file") "* ]] && continue
      if uses_any "$file" $subs; then subs="$subs$(basename "$file") "; grown=true; fi
    done
  done
  {
    echo smoke_shell
    sed -nE "s|^$dir/([^/]+)\.yaml$|\1|p" <<<"$changed"
    for file in "$flows"/*.yaml; do
      if uses_any "$file" $subs; then basename "$file" .yaml; fi
    done
  } | sort -u | while read -r name; do if [ -f "$flows/$name.yaml" ]; then echo "$name"; fi; done
}
uses_any() { # uses_any <flow file> <subflow file names…>: does the flow run (runFlow) any of them?
  local file="$1" sub
  shift
  for sub in "$@"; do
    if grep -qE "^[[:space:]-]*(runFlow:|file:)[[:space:]]*(subflows/)?$sub[[:space:]]*$" "$file"; then return 0; fi
  done
  return 1
}
case "$flow_set" in
  regression) flow_names="$(ls "$flows"/*.yaml | xargs -n 1 basename | sed 's/\.yaml$//')" ;;
  changed) flow_names="$(changed_flows)" ;;
  list) flow_names="$(printf '%s\n' $flow_list)" ;;
esac
flow_files=()
memory_files=() # M11 + companion_reset (M17): run after the rest, on their own (see memory_run)
for name in $flow_names; do
  [ -f "$flows/$name.yaml" ] || { echo "Unknown flow: $name (no $flows/$name.yaml)" >&2; exit 2; }
  case "$name" in
    memory_* | companion_reset) memory_files+=("$flows/$name.yaml") ;; # need the coach on: after report_pause
    *) flow_files+=("$flows/$name.yaml") ;;
  esac
done
ran() { [[ " $(echo $flow_names) " == *" $1 "* ]]; } # ran <flow>: is it in this run?
if has ios || has android; then echo "Maestro flows ($flow_set): $(echo $flow_names)"; fi

# ---- web: needs no devices or stack, so it runs in the background while the apps build ----------------------
playwright_web() ( # in a subshell, so the cd stays local
  cd e2e/web
  [ -d node_modules ] || npm ci --silent
  PLAYWRIGHT_HTML_REPORT="$out/web/report" npx playwright test --output "$out/web/test-results"
)
if has web; then
  echo "==> Playwright (in the background)"
  mkdir -p "$out/web"
  check "web desktop + mobile" logged "$out/web/playwright.log" playwright_web &
  jobs_started+=($!)
fi

# Builds run one after the other (both drive Gradle, which locks the project), BEFORE the local stack starts: a build
# that recompiles shared code underneath a running API crashes it (handover G7). The Maestro runs then go in parallel.
# install <platform>: prints the device id, or records a failed build and prints nothing.
install() {
  echo "==> Building and installing the $1 dev app" >&2
  mkdir -p "$out/$1"
  local id
  if id="$(./scripts/run-"$1".sh --no-launch 2>"$out/$1/build.log" | tail -n 1)" && [ -n "$id" ]; then
    echo "$id"
  else
    record "$1 build" 1 >&2
    tail -n 20 "$out/$1/build.log" >&2
  fi
}
ios_device=""
android_device=""
if has ios; then ios_device="$(install ios)"; fi
if has android; then android_device="$(install android)"; fi

if has ios || has android || has api; then
  echo "==> Local stack"
  if ! ./scripts/dev-up.sh >"$out/dev-up.log" 2>&1; then
    record "local stack" 1
    tail -n 20 "$out/dev-up.log" >&2
    wait # let a running web suite finish and record its result
    exit 1
  fi
fi

# ---- api smoke --------------------------------------------------------------------------------------------
api_dir="$out/api"
api_url=http://localhost:8080
get() { # get <path> <name>: saves body + headers under $api_dir, succeeds only on HTTP 200
  [ "$(curl -s -D "$api_dir/$2.headers" -o "$api_dir/$2.json" -w '%{http_code}' "$api_url$1")" = 200 ]
}
healthz_ok() { get /healthz healthz && jq -e '.status == "ok" and (.version | test("^[0-9]+\\.[0-9]+\\.[0-9]+"))' "$api_dir/healthz.json" >/dev/null; }
readyz_ok() { get /readyz readyz && jq -e '.db == "up"' "$api_dir/readyz.json" >/dev/null; }
config_ok() { get /v1/config config && grep -qi '^x-server-version: [0-9]' "$api_dir/config.headers"; }
api_smoke() {
  mkdir -p "$api_dir"
  check "api healthz" healthz_ok
  check "api readyz" readyz_ok
  check "api config" config_ok
}
if has api; then
  echo "==> API smoke"
  api_smoke
fi

# ---- mobile ---------------------------------------------------------------------------------------------
set_theme() { # set_theme <platform> <device> <light|dark>
  if [ "$1" = ios ]; then
    xcrun simctl ui "$2" appearance "$3"
  else
    adb -s "$2" shell cmd uimode night "$([ "$3" = dark ] && echo yes || echo no)" >/dev/null
  fi
}

assert_users() { # assert_users <run id>: the accounts the auth flows linked are in Postgres with the right provider
  local run_id="$1" provider flow
  for provider in google password; do
    flow="$([ "$provider" = google ] && echo auth_guest_link_google || echo auth_email_and_sign_out)"
    ran "$flow" || continue # --changed / --flows: only the flows that ran
    e2e/mobile/scripts/assert-user.sh "e2e-$provider-$run_id@example.test" "$provider" || return 1
  done
}

assert_profiles() { # assert_profiles <dir>: the M04 onboarding guests' profiles in Postgres (uid from a screenshot name)
  local dir="$1" kind expect shot uid
  for kind in full declined; do # onboarding_guest_full ends withdrawn → wiped; onboarding_decline_profile → declined
    ran "$([ "$kind" = full ] && echo onboarding_guest_full || echo onboarding_decline_profile)" || continue
    expect="$([ "$kind" = full ] && echo wiped || echo declined)"
    shot="$(find "$dir" -name "uid-onboarding-$kind-*.png" | head -n 1)"
    uid="${shot##*uid-onboarding-$kind-}"
    uid="${uid%.png}"
    [ -n "$shot" ] || { echo "❌ no uid-onboarding-$kind-<uid> screenshot (did the flow run?)"; return 1; }
    e2e/mobile/scripts/assert-profile.sh "$uid" "$expect" || return 1
  done
}

assert_syncs() { # assert_syncs <dir>: the M06 flows' workouts reached Postgres (uid from a screenshot name)
  local dir="$1" kind counts shot uid
  for kind in sync signout; do
    ran "$([ "$kind" = sync ] && echo sync_two_devices || echo sync_sign_out_backup)" || continue
    # sync_two_devices: 1 workout, 3 sets of 60 kg × 12 · sync_sign_out_backup: 2 workouts (one finished on sign-out)
    counts="$([ "$kind" = sync ] && echo "1 3 60 12" || echo "2 2")"
    shot="$(find "$dir" -name "uid-$kind-*.png" | head -n 1)"
    uid="${shot##*uid-$kind-}"
    uid="${uid%.png}"
    [ -n "$shot" ] || { echo "❌ no uid-$kind-<uid> screenshot (did the flow run?)"; return 1; }
    # shellcheck disable=SC2086 # the counts are separate arguments on purpose
    e2e/mobile/scripts/assert-sync.sh "$uid" $counts || return 1
  done
}

# M10: the companion flows need the chat route on the scripted fake model, a watcher that switches the coach off once
# the report_pause flow reported a reply, and DB checks after (e2e/mobile/scripts/companion-e2e.sh). M10 follow-up:
# companion_coach_style needs the same prep (it sorts before report_pause, so the coach is still on).
companion_ran() { ran companion_plan_start || ran companion_report_pause || ran companion_coach_style; }
companion_watcher=""
companion_before() { # companion_before <dir>
  companion_ran || return 0
  e2e/mobile/scripts/companion-e2e.sh prep >"$1/companion-prep.log" 2>&1 || { cat "$1/companion-prep.log"; return 1; }
  e2e/mobile/scripts/companion-e2e.sh watch >"$1/companion-watch.log" 2>&1 &
  companion_watcher=$!
}
companion_after() { # companion_after <dir>
  companion_ran || return 0
  [ -z "$companion_watcher" ] || kill "$companion_watcher" 2>/dev/null || true
  local status=0
  ! ran companion_plan_start || e2e/mobile/scripts/companion-e2e.sh assert "$1" || status=1
  e2e/mobile/scripts/companion-e2e.sh reset || status=1
  return "$status"
}

# M11: companion_report_pause switches the coach off, so the memory flows (and M17's companion_reset, which chats
# first) run after the rest, in their own Maestro call: prep first (the coach on again, chat on the scripted fake),
# then their DB checks and the reset.
memory_run() { # memory_run <device> <dir> <run id>
  local status=0
  [ "${#memory_files[@]}" -gt 0 ] || return 0
  e2e/mobile/scripts/memory-e2e.sh prep >"$2/memory-prep.log" 2>&1 || { cat "$2/memory-prep.log"; return 1; }
  maestro --device "$1" test --test-output-dir "$2" --format JUNIT --output "$2/report.xml" \
    -e APP_ID="$app_id" -e RUN_ID="$3" "${memory_files[@]}" >"$2/maestro.log" 2>&1 || status=1
  if ran memory_knee_plan && ran memory_undo_edit; then # assert checks both flows' accounts
    e2e/mobile/scripts/memory-e2e.sh assert "$2" >"$2/assert-memory.log" 2>&1 || status=1
  fi
  e2e/mobile/scripts/memory-e2e.sh reset >>"$2/memory-prep.log" 2>&1 || status=1
  [ "$status" -eq 0 ] || tail -n 30 "$2/maestro.log" "$2/assert-memory.log" 2>/dev/null
  return "$status"
}

flow_times() { # flow_times <junit report>: one "  <seconds>s  <flow>" line per flow, then the total
  [ -f "$1" ] || return 0
  # Maestro writes one <testcase name="…" time="…"> per flow (name = the flow's `name:`).
  grep -o '<testcase [^>]*' "$1" | sed -E 's/.*name="([^"]*)".*time="([^"]*)".*/\2 \1/' |
    awk '{ t = $1; $1 = ""; total += t; printf "   %6.0fs %s\n", t, $0 } END { printf "   %6.0fs total in Maestro\n", total }'
}

# Animations off while Maestro runs on Android (screens settle at once; taps don't wait on transitions); the
# device's own values come back when the script exits, whatever happens.
animation_keys="window_animation_scale transition_animation_scale animator_duration_scale"
animations_saved=() # <serial> <key> <value> triples
restore_animations() {
  local i
  for ((i = 0; i < ${#animations_saved[@]}; i += 3)); do
    if [ "${animations_saved[i + 2]}" = null ]; then # never set on this device: back to the default
      adb -s "${animations_saved[i]}" shell settings delete global "${animations_saved[i + 1]}" >/dev/null 2>&1 || true
    else
      adb -s "${animations_saved[i]}" shell settings put global "${animations_saved[i + 1]}" "${animations_saved[i + 2]}" ||
        true
    fi
  done
}
trap restore_animations EXIT
animations_off() { # animations_off <serial>
  local key
  for key in $animation_keys; do
    animations_saved+=("$1" "$key" "$(adb -s "$1" shell settings get global "$key" | tr -d '\r')")
    adb -s "$1" shell settings put global "$key" 0
  done
}

maestro_run() { # maestro_run <platform> <device>: the picked flows (--changed / --regression), each theme
  local platform="$1" device="$2" theme dir run_id
  for theme in $themes; do
    dir="$out/$platform/$theme"
    run_id="$(basename "$out")-$platform-$theme" # the flows' emails: e2e-google-<run id>@example.test
    mkdir -p "$dir"
    set_theme "$platform" "$device" "$theme"
    check "$platform $theme companion seed" companion_before "$dir"
    if [ "${#flow_files[@]}" -gt 0 ]; then
      check "$platform $theme" logged "$dir/maestro.log" \
        maestro --device "$device" test --test-output-dir "$dir" --format JUNIT --output "$dir/report.xml" \
        -e APP_ID="$app_id" -e RUN_ID="$run_id" "${flow_files[@]}"
      flow_times "$dir/report.xml" >"$out/results/~times-$platform-$theme" || true
    fi
    check "$platform $theme users in db" logged "$dir/assert-user.log" assert_users "$run_id"
    check "$platform $theme profiles in db" logged "$dir/assert-profile.log" assert_profiles "$dir"
    check "$platform $theme training synced to db" logged "$dir/assert-sync.log" assert_syncs "$dir"
    check "$platform $theme companion in db" logged "$dir/assert-companion.log" companion_after "$dir"
    mkdir -p "$dir/memory"
    check "$platform $theme memory flows + db" memory_run "$device" "$dir/memory" "$run_id-memory"
    # Flat copies of the flows' takeScreenshot images, named for the design check: screens/ios-dark-today.png
    find "$dir" -path '*/takeScreenshot/*.png' | while read -r shot; do
      mkdir -p "$out/screens"
      cp "$shot" "$out/screens/$platform-$theme-$(basename "$shot")"
    done
  done
}


# M17: privacy_export needs the worker, which builds the file (it polls queued exports every 10 s, APP_ENV=local).
# Started here (and stopped after) only when nothing answers on its port yet.
worker_started=false
if { has ios || has android; } && ran privacy_export && ! curl -sf "http://127.0.0.1:${WORKER_PORT:-8091}/healthz" >/dev/null; then
  echo "==> Privacy worker (for privacy_export)"
  if ./scripts/privacy-run.sh exports >"$out/worker-start.log" 2>&1; then worker_started=true; else record "privacy worker" 1; fi
fi

if [ -n "$ios_device" ]; then
  echo "==> Maestro on iOS ($ios_device), themes: $themes"
  maestro_run ios "$ios_device" &
  jobs_started+=($!)
fi
if [ -n "$android_device" ]; then
  animations_off "$android_device"
  echo "==> Maestro on Android ($android_device), themes: $themes"
  maestro_run android "$android_device" &
  jobs_started+=($!)
fi

for job in "${jobs_started[@]+"${jobs_started[@]}"}"; do wait "$job" || true; done
if $worker_started; then ./scripts/privacy-run.sh stop >/dev/null || true; fi

# ---- design frames for the platforms that ran -------------------------------------------------------------
design_ids=()
[ -z "$ios_device" ] || design_ids+=(s-today s-light-today)
[ -z "$android_device" ] || design_ids+=(s-android-today s-ad-today)
if [ ${#design_ids[@]} -gt 0 ]; then
  echo "==> Design frames (${design_ids[*]})"
  mkdir -p "$out/design"
  shots=() # <id> <out.png> pairs: one browser and one page load for all of them
  for id in "${design_ids[@]}"; do shots+=("$id" "$out/design/$id.png"); done
  check "design frames" logged "$out/design/design-shot.log" node e2e/web/scripts/design-shot.mjs "${shots[@]}"
fi

echo
echo "==> Summary ($out)"
cat "$out"/results/* | tee "$out/summary.txt"
! grep -q ❌ "$out/summary.txt"
