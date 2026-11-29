#!/usr/bin/env bash
# M03 "Done when" end to end on the LOCAL stack: app sees exercise FROM → admin renames it to TO and publishes →
# app pulls to refresh and shows TO. Then the admin renames it back (restore runs even if a step fails).
#   e2e/mobile/scripts/catalog-edit-refresh.sh [device-id]
#   FROM="Bent Over Barbell Row" OUT=e2e/artifacts/m03 e2e/mobile/scripts/catalog-edit-refresh.sh emulator-5554
# Needs: ./scripts/dev-up.sh (API :8080, admin :8090), the catalog imported (tools/catalog-import), the dev app
# installed, and an admin whose 2FA is not set up yet or whose secret is in e2e/artifacts/admin-totp/.
set -euo pipefail
cd "$(dirname "$0")/../.."  # e2e/
root="$(cd .. && pwd)"

device="${1:-$(maestro list-devices 2>/dev/null | awk '/emulator-|[0-9A-F-]{36}/ { print $NF; exit }')}"
from="${FROM:-Bent Over Barbell Row}"
to="${TO:-$from QA$(date +%H%M%S)}"
out="${OUT:-e2e/artifacts/m03-edit-refresh-$(date +%Y%m%d-%H%M%S)}"
case "$out" in /*) ;; *) out="$root/$out" ;; esac # a relative OUT is from the repo root (the steps below cd around)
mkdir -p "$out"

for url in http://localhost:8080/readyz http://localhost:8090/readyz; do
  curl -sf "$url" >/dev/null || { echo "Not running: $url (start ./scripts/dev-up.sh)" >&2; exit 1; }
done

admin() { # $1 = from, $2 = to, $3 = output subfolder
  (cd web && EX_FROM="$1" EX_TO="$2" EVIDENCE_DIR="$out/$3" \
    npx playwright test -c playwright.admin.config.ts --output "$out/$3/playwright")
}
restore() {
  if [ "${renamed:-0}" = 1 ]; then
    echo "==> Restore: admin renames \"$to\" back to \"$from\""
    admin "$to" "$from" restore || echo "⚠️  restore failed: rename \"$to\" back by hand in the admin panel" >&2
  fi
}
trap restore EXIT

echo "==> 1/3 app before (device $device): \"$from\" is in the library"
maestro --device "$device" test --test-output-dir "$out/app-before" \
  -e PHASE=before -e FROM="$from" -e TO="$to" mobile/flows/catalog_admin_edit_refresh.yaml

echo "==> 2/3 admin: \"$from\" → \"$to\", publish"
renamed=1
admin "$from" "$to" admin

echo "==> 3/3 app after: pull to refresh shows \"$to\""
maestro --device "$device" test --test-output-dir "$out/app-after" \
  -e PHASE=after -e FROM="$from" -e TO="$to" mobile/flows/catalog_admin_edit_refresh.yaml

echo "✅ Done when: admin edit visible in the app after refresh. Evidence: $out"
