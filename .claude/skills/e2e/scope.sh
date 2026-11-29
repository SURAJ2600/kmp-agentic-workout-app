#!/usr/bin/env bash
# Decide which E2E suites a change needs, from the files it touches.
# Usage: .claude/skills/e2e/scope.sh [base]   (default base: main) — prints one line per suite to run, or "none".
#   ios      → Maestro on the iOS simulator   (iosApp/, shared/, e2e/mobile/, Gradle build files)
#   android  → Maestro on the Android emulator (androidApp/, shared/, e2e/mobile/, Gradle build files)
#   web      → Playwright                      (web/, e2e/web/)
#   api      → server smoke check (/healthz, /readyz, /v1/config) — no devices (server/, infra/local/)
# Docs, plans, skills and CI files alone → "none".
set -euo pipefail
base="${1:-main}"
files="$( { git diff --name-only "$base"...HEAD; git diff --name-only; git diff --name-only --cached; } | sort -u)"

needs() { grep -qE "$1" <<<"$files"; }
out=()
# Same list as the ci.yml "changes" job: the wrapper, version catalog and convention plugins build both apps.
gradle_build='^(gradle/|build-logic/|build\.gradle\.kts$|settings\.gradle\.kts$|gradle\.properties$)'
needs "^(iosApp/|shared/|e2e/mobile/)|$gradle_build" && out+=(ios)
needs "^(androidApp/|shared/|e2e/mobile/)|$gradle_build" && out+=(android)
needs '^(web/|e2e/web/)' && out+=(web)
needs '^(server/|infra/local/)' && out+=(api)

if [ ${#out[@]} -eq 0 ]; then echo none; else printf '%s\n' "${out[@]}"; fi
