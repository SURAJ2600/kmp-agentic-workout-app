#!/usr/bin/env bash
# Local stand-in for .github/workflows/ci.yml, which is manual-only until release (the free GitHub minutes ran out,
# 2026-11-27). Runs CI's jobs on this Mac: lint and shared/server always; ios, android and web only when their files
# changed since the base (default origin/main), with the same rules as CI's `changes` job. --all runs everything.
# Shared/server also runs the server module and tools tests (the full milestone gate).
# On success it records HEAD in the git dir (ci-local-ok); the pre-push hook (scripts/install-git-hooks.sh) refuses a
# push to main whose commit isn't recorded there. Logs: build/ci-local/<job>.log.
# Usage: ./scripts/ci-local.sh [--all] [--base <ref>]
set -uo pipefail
cd "$(dirname "$0")/.."

all=false
base=origin/main
while [ $# -gt 0 ]; do
  case "$1" in
    --all) all=true ;;
    --base) base="$2"; shift ;;
    *) echo "Unknown option: $1 (use --all or --base <ref>)" >&2; exit 2 ;;
  esac
  shift
done

if [ -n "$(git status --porcelain)" ]; then
  echo "Commit your changes first: the result is recorded for the current commit." >&2
  exit 2
fi
if ! docker info >/dev/null 2>&1; then
  echo "Docker is not running (the server tests need it). Start Docker Desktop and try again." >&2
  exit 2
fi

# Which app jobs run (CI's `changes` job): a missing base or a CI change runs everything.
ios=$all android=$all web=$all
if ! $all; then
  if ! git cat-file -e "$base^{commit}" 2>/dev/null; then
    ios=true android=true web=true
  else
    files="$(git diff --name-only "$base"...HEAD)"
    if grep -q '^\.github/' <<<"$files"; then
      ios=true android=true web=true
    else
      suites="$(.claude/skills/e2e/scope.sh "$base")"
      gradle_build='^(gradle/|build-logic/|build\.gradle\.kts$|settings\.gradle\.kts$|gradle\.properties$)'
      changed() { grep -qx "$1" <<<"$suites" || grep -qE "$2" <<<"$files"; }
      changed ios "$gradle_build" && ios=true
      changed android "$gradle_build" && android=true
      changed web '^docs/design/tokens\.json$' && web=true # the web tests read token values from it
    fi
  fi
fi

logs=build/ci-local
mkdir -p "$logs"
rm -f "$logs"/*.log
failed=0

run() { # run <job> <command...>: one line per job, the output goes to its log
  local job=$1 start=$SECONDS
  shift
  printf '==> %-14s' "$job"
  if "$@" >"$logs/$job.log" 2>&1; then
    echo "ok ($((SECONDS - start)) s)"
  else
    echo "FAILED ($((SECONDS - start)) s), see $logs/$job.log"
    failed=1
  fi
}
skip() { printf '==> %-14s%s\n' "$1" "skipped (nothing changed for it)"; }

shared_server() {
  local tasks=(:shared:jvmTest :shared:testAndroidHostTest :server:api:test :server:admin:test :server:worker:test
    koverXmlReport koverVerify :server:core:test)
  local dir
  for dir in server/modules/*/; do tasks+=(":server:modules:$(basename "$dir"):test"); done
  for dir in tools/*/; do tasks+=(":tools:$(basename "$dir"):test"); done
  docker compose -f infra/local/docker-compose.yml up -d --wait firebase-auth &&
    APP_ENV=local FIREBASE_AUTH_EMULATOR_HOST=localhost:9099 YB_REQUIRE_FIREBASE_EMULATOR=true ./gradlew "${tasks[@]}"
}
android_job() { ./gradlew :androidApp:lintDevDebug :androidApp:testDevDebugUnitTest :androidApp:assembleDevDebug; }
web_job() {
  (cd e2e/web && { [ node_modules -nt package-lock.json ] || npm ci; } && npx playwright test)
}
ios_job() {
  ./gradlew :shared:iosSimulatorArm64Test &&
    (cd iosApp && xcodegen generate) &&
    xcodebuild test -project iosApp/iosApp.xcodeproj -scheme iosApp \
      -destination 'platform=iOS Simulator,name=iPhone 17 Pro' \
      -derivedDataPath iosApp/build.noindex CODE_SIGN_IDENTITY=- CODE_SIGNING_REQUIRED=NO
}

echo "Local CI for $(git rev-parse --short HEAD) (base $base)"
run lint ./scripts/lint.sh
run shared-server shared_server
if $android; then run android android_job; else skip android; fi
if $web; then run web web_job; else skip web; fi
if $ios; then run ios ios_job; else skip ios; fi

if [ "$failed" -ne 0 ]; then
  echo "Local CI FAILED. Fix it before pushing."
  exit 1
fi
git rev-parse HEAD >"$(git rev-parse --git-path ci-local-ok)"
echo "Local CI green for $(git rev-parse --short HEAD). Safe to push."
