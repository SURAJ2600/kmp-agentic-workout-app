#!/usr/bin/env bash
# One real AI call through the local API's gateway (M09 demo): signs in a fresh anonymous user on the Firebase Auth
# emulator, then POSTs /v1/dev/ai/ping (dev source set: local/dev runs only) and prints the JSON answer.
#   ./scripts/ai-ping.sh                 task chat (billed to the user; the dev policy charges nothing)
#   ./scripts/ai-ping.sh memory_upkeep   a system-billed task
# Needs ./scripts/dev-up.sh running. With OPENROUTER_API_KEY empty the API answers with its local fake model.
# Prints no key and no token: only the HTTP status and the API's JSON.
set -euo pipefail

task="${1:-chat}"
case "$task" in chat | memory_upkeep) ;; *) echo "usage: $0 [chat|memory_upkeep]" >&2; exit 2 ;; esac
api="${API_URL:-http://localhost:8080}"
emulator="${FIREBASE_AUTH_EMULATOR_HOST:-localhost:9099}"

sign_up="http://$emulator/identitytoolkit.googleapis.com/v1/accounts:signUp?key=demo-api-key"
id_token="$(curl -sf -X POST "$sign_up" -H 'Content-Type: application/json' -d '{"returnSecureToken":true}' |
  python3 -c 'import json, sys; print(json.load(sys.stdin)["idToken"])')" || {
  echo "Could not sign in on the Auth emulator at $emulator (is ./scripts/dev-up.sh running?)" >&2
  exit 1
}

response="$(mktemp)"
trap 'rm -f "$response"' EXIT
status="$(curl -s -o "$response" -w '%{http_code}' -X POST "$api/v1/dev/ai/ping" \
  -H "Authorization: Bearer $id_token" -H 'Content-Type: application/json' -d "{\"task\":\"$task\"}")"

echo "HTTP $status"
python3 -m json.tool "$response" 2>/dev/null || cat "$response"
echo
[ "$status" = 200 ]
