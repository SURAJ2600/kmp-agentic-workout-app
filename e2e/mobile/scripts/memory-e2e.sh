#!/usr/bin/env bash
# M11 memory E2E around the Maestro flows memory_knee_plan + memory_undo_edit (Android, local stack only).
#   e2e/mobile/scripts/memory-e2e.sh               everything: build + install the dev app FIRST, then the local stack
#                                                  (API :8080), seed, both flows (recorded, dark), DB checks, reset
#   e2e/mobile/scripts/memory-e2e.sh prep          seed only: the same as companion-e2e.sh prep (chat → the scripted
#                                                  fake model `local/coach`, which saves memories, M11 interfaces §10)
#   e2e/mobile/scripts/memory-e2e.sh assert <dir>  DB checks for the accounts in <dir>'s uid-memory-*-<uid>.png
#   e2e/mobile/scripts/memory-e2e.sh reset         undo prep (companion-e2e.sh reset)
# Checks counts only (rows, events, markers): never prints memory or chat text. Local Docker Postgres only (never
# staging or prod). Needs the M11 server steps (S3a/S3b). Exit 0 = all passed.
set -euo pipefail
cd "$(dirname "$0")/../../.."

container="${POSTGRES_CONTAINER:-yeahbuddy-postgres-1}"
companion=e2e/mobile/scripts/companion-e2e.sh

sql() { # sql [psql -v args…] < script: one psql call as the DB owner, unaligned output
  docker exec -i "$container" psql -U app_owner -d yeahbuddy -v ON_ERROR_STOP=1 -At "$@"
}

uid_of() { # uid_of <dir> <flow key>: the Firebase id from the flow's uid-memory-<key>-<uid>.png
  local shot uid
  shot="$(find "$1" -name "uid-memory-$2-*.png" | head -n 1)"
  [ -n "$shot" ] || { echo "❌ no uid-memory-$2-<uid> screenshot in $1" >&2; return 1; }
  uid="${shot##*uid-memory-$2-}"
  uid="${uid%.png}"
  [[ "$uid" =~ ^[A-Za-z0-9]{1,128}$ ]] || { echo "❌ not a Firebase uid: $uid" >&2; return 1; }
  echo "$uid"
}

# memory_knee_plan: an active injury from chat with its "created" event by the coach, a started plan card, and no
# ai_calls row that holds the user's words.
assert_knee() {
  local uid row
  uid="$(uid_of "$1" knee)"
  row="$(sql -v uid="$uid" <<'SQL'
select
  (select count(*) from memory.memories m where m.user_id = :'uid' and m.status = 'active'
     and m.category = 'injury' and m.source = 'chat')
  || '|' || (select count(*) from memory.memory_events e where e.user_id = :'uid'
     and e.action = 'created' and e.actor = 'companion' and e.source_message_id is not null)
  || '|' || (select count(*) from companion.cards c where c.user_id = :'uid' and c.status = 'started')
  || '|' || (select count(*) from ai.ai_calls a where a.user_id = :'uid' and row_to_json(a)::text ilike '%knee%');
SQL
)"
  IFS='|' read -r injuries created started leaked <<<"$row"
  echo "knee user $uid: $injuries active chat injury, $created created event(s), $started started card(s)," \
    "$leaked ai_calls row(s) with the text"
  [ "$injuries" -eq 1 ] && [ "$created" -ge 1 ] && [ "$started" -ge 1 ] && [ "$leaked" -eq 0 ]
}

# memory_undo_edit: nothing left after "Delete all", and the markers that keep the coach from saving it again
# (undone, deleted, cleared), with no diet memory brought back.
assert_undo() {
  local uid row
  uid="$(uid_of "$1" undo)"
  row="$(sql -v uid="$uid" <<'SQL'
select
  (select count(*) from memory.memories m where m.user_id = :'uid')
  || '|' || (select count(*) from memory.forgotten f where f.user_id = :'uid' and f.reason = 'undone')
  || '|' || (select count(*) from memory.forgotten f where f.user_id = :'uid' and f.reason = 'deleted')
  || '|' || (select count(*) from memory.forgotten f where f.user_id = :'uid' and f.reason = 'cleared');
SQL
)"
  IFS='|' read -r left undone deleted cleared <<<"$row"
  echo "undo user $uid: $left memory row(s) left, markers: $undone undone, $deleted deleted, $cleared cleared"
  [ "$left" -eq 0 ] && [ "$undone" -ge 1 ] && [ "$deleted" -ge 1 ] && [ "$cleared" -ge 1 ]
}

assert() { # assert <dir with the flows' screenshots>
  local status=0
  assert_knee "$1" || status=1
  assert_undo "$1" || status=1
  return "$status"
}

run_all() {
  local device out status=0
  if lsof -nP -iTCP:8080 -sTCP:LISTEN >/dev/null 2>&1 && [ ! -f build/dev/server.pid ]; then
    echo "❌ something else listens on :8080 (not this worktree's dev-up.sh); stop it first:" >&2
    lsof -nP -iTCP:8080 -sTCP:LISTEN >&2
    return 1
  fi
  ./scripts/dev-up.sh --stop >/dev/null # a build that recompiles shared under a running API crashes it (G7)
  echo "==> Building and installing the dev app"
  device="$(./scripts/run-android.sh --no-launch | tail -n 1)"
  echo "==> Local stack"
  ./scripts/dev-up.sh >/dev/null
  source scripts/dev-app.sh
  out="$PWD/e2e/artifacts/$(date +%Y%m%d-%H%M%S)-memory"
  mkdir -p "$out"
  trap '"$companion" reset' EXIT
  "$companion" prep
  adb -s "$device" shell cmd uimode night yes >/dev/null # dark only during milestones
  maestro --device "$device" test --test-output-dir "$out" -e APP_ID="$dev_app_id" -e RUN_ID="$(date +%s)" \
    e2e/mobile/flows/memory_knee_plan.yaml e2e/mobile/flows/memory_undo_edit.yaml >"$out/maestro.log" 2>&1 ||
    status=1
  assert "$out" | tee "$out/assert.txt" || status=1
  echo "Artifacts: $out"
  return "$status"
}

case "${1:-}" in
  prep) "$companion" prep ;;
  reset) "$companion" reset ;;
  assert) assert "${2:?usage: $0 assert <dir>}" ;;
  -h | --help) sed -n '2,10p' "$0" | sed 's/^# \{0,1\}//' ;;
  "") run_all ;;
  *) echo "Unknown command: $1 (see --help)" >&2; exit 2 ;;
esac
