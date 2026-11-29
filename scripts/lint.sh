#!/usr/bin/env bash
# Runs every lint check the repo has; CI calls this same script. Fails (non-zero exit) on the first problem.
#   ./scripts/lint.sh          everything
#   ./scripts/lint.sh kotlin   Kotlin + design-token checks only (Gradle; what the Linux CI job runs)
#   ./scripts/lint.sh swift    Swift checks only (SwiftFormat + SwiftLint; what the macOS CI job runs)
# To auto-fix formatting instead: ./gradlew spotlessApply && swiftformat iosApp
set -euo pipefail
cd "$(dirname "$0")/.."

part="${1:-all}"
case "$part" in all | kotlin | swift) ;; *) echo "usage: $0 [kotlin|swift]" >&2; exit 2 ;; esac

if [ "$part" != swift ]; then
  echo "==> Kotlin format (Spotless + ktlint + Compose rules), static analysis (detekt), design tokens up to date"
  ./gradlew --quiet spotlessCheck detekt :tools:design-tokens:check
fi

if [ "$part" != kotlin ]; then
  echo "==> Swift format (SwiftFormat)"
  swiftformat iosApp --lint --quiet

  echo "==> Swift static analysis (SwiftLint)"
  swiftlint --strict --quiet
fi

echo "All $([ "$part" = all ] && echo "" || echo "$part ")lint checks passed."
