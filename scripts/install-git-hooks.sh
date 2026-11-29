#!/usr/bin/env bash
# Installs a git pre-commit hook that auto-formats the files you are committing:
#   staged *.kt / *.kts  -> ./gradlew spotlessApply (ktlint), only on files changed since HEAD
#   staged *.swift       -> swiftformat
# then re-stages those same files. Also a pre-push hook: a push to main needs ./scripts/ci-local.sh green for that
# exact commit (GitHub CI is manual-only until release). Run once per clone:  ./scripts/install-git-hooks.sh
# Note: a file you staged only partly (git add -p) is re-staged whole after formatting.
set -euo pipefail
cd "$(dirname "$0")/.."

hook="$(git rev-parse --git-path hooks)/pre-commit"
cat > "$hook" <<'HOOK'
#!/usr/bin/env bash
set -euo pipefail
cd "$(git rev-parse --show-toplevel)"

kotlin_files=()
swift_files=()
while IFS= read -r file; do
  case "$file" in
    *.kt|*.kts) kotlin_files+=("$file") ;;
    *.swift) swift_files+=("$file") ;;
  esac
done < <(git diff --cached --name-only --diff-filter=ACMR)

if [ ${#kotlin_files[@]} -gt 0 ]; then
  ./gradlew --quiet spotlessApply -PspotlessRatchetFrom=HEAD
  git add -- "${kotlin_files[@]}"
fi

if [ ${#swift_files[@]} -gt 0 ]; then
  swiftformat --quiet "${swift_files[@]}"
  git add -- "${swift_files[@]}"
fi
HOOK
chmod +x "$hook"
echo "Installed pre-commit hook at $hook"

# pre-push: git sends "<local ref> <local sha> <remote ref> <remote sha>" per ref on stdin.
push_hook="$(git rev-parse --git-path hooks)/pre-push"
cat > "$push_hook" <<'HOOK'
#!/usr/bin/env bash
set -euo pipefail
green="$(cat "$(git rev-parse --git-path ci-local-ok)" 2>/dev/null || true)"
while read -r _ local_sha remote_ref _; do
  [ "$remote_ref" = refs/heads/main ] || continue
  [ "$local_sha" = 0000000000000000000000000000000000000000 ] && continue # deleting the branch
  if [ "$local_sha" != "$green" ]; then
    echo "Push blocked: ${local_sha:0:7} has no green local CI run. Run ./scripts/ci-local.sh, then push again." >&2
    echo "(GitHub CI is manual-only until release. To skip once on purpose: git push --no-verify)" >&2
    exit 1
  fi
done
HOOK
chmod +x "$push_hook"
echo "Installed pre-push hook at $push_hook"
