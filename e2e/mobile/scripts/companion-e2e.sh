#!/usr/bin/env bash
# M10 companion E2E around the Maestro flows companion_plan_start + companion_report_pause (Android, local stack only).
#   e2e/mobile/scripts/companion-e2e.sh            everything: build + install the dev app FIRST, then the local stack
#                                                  (API :8080), seed, both flows (recorded), DB checks, reset
#   e2e/mobile/scripts/companion-e2e.sh prep       seed only: price + chat route `local/coach` (the scripted fake model,
#                                                  docs/plans/M10-interfaces.md §10), kill switch `companion` ON (= not
#                                                  off), and check the server catalog has published exercises
#   e2e/mobile/scripts/companion-e2e.sh watch      waits for a NEW "not helpful" report on a Bolt reply, then switches `companion` off (the
#                                                  report_pause flow's pause step); gives up after 10 minutes
#   e2e/mobile/scripts/companion-e2e.sh assert <dir>   DB checks for the account in <dir>'s uid-companion-<uid>.png
#   e2e/mobile/scripts/companion-e2e.sh reset      undo prep (the saved chat route back, switch back on, price removed)
# ./scripts/e2e.sh calls prep / watch / assert / reset itself when these flows are in its run.
# Never prints chat text. Local Docker Postgres only (never staging or prod). Exit 0 = all passed.
set -euo pipefail
cd "$(dirname "$0")/../../.."

container="${POSTGRES_CONTAINER:-yeahbuddy-postgres-1}"
state_dir="$PWD/e2e/artifacts/.companion-e2e" # git-ignored: the chat route as it was before prep
model=local/coach

sql() { # sql [psql -v args…] < script: one psql call as the DB owner, unaligned output
  docker exec -i "$container" psql -U app_owner -d yeahbuddy -v ON_ERROR_STOP=1 -At "$@"
}

prep() {
  local published
  published="$(sql <<<"select count(*) from catalog.exercises where status = 'published';")"
  if [ "${published:-0}" -lt 4 ]; then
    echo "❌ the server catalog has $published published exercises; import it first (tools/catalog-import)" >&2
    return 1
  fi
  mkdir -p "$state_dir"
  # Keep the chat route as it was (once: a second prep must not save our own seed as "the original").
  [ -f "$state_dir/route.json" ] ||
    sql <<<"select coalesce((select row_to_json(r) from ai.model_routes r where task = 'chat')::text, '');" \
      >"$state_dir/route.json"
  sql -v model="$model" >/dev/null <<'SQL'
insert into ai.model_prices (model, input_micros_per_mtok, output_micros_per_mtok, source)
values (:'model', 0, 0, 'manual') on conflict (model) do nothing;
insert into ai.model_routes (task, primary_model, fallback_model, max_output_tokens, max_cost_micros, enabled)
values ('chat', :'model', null, 600, 10000, true)
on conflict (task) do update set primary_model = excluded.primary_model, fallback_model = null,
  max_output_tokens = 600, max_cost_micros = 10000, enabled = true, updated_at = now();
update ai.kill_switches set is_off = false, reason = null, updated_at = now() where key = 'companion';
SQL
  echo "✅ seeded: chat → $model, kill switch companion on, $published published exercises"
}

watch() {
  local since found
  since="$(sql <<<"select now();")"
  for ((i = 0; i < 1200; i++)); do
    # Only this flow's report (other lanes' tests write reports into the same local DB).
    found="$(sql -v since="$since" <<<"select count(*) from companion.message_reports r
      join companion.companions c on c.user_id = r.user_id
      where r.created_at > :'since' and r.reason = 'not_helpful' and c.name = 'Bolt';")"
    if [ "$found" -gt 0 ]; then
      sql >/dev/null <<<"update ai.kill_switches set is_off = true, reason = 'companion-e2e pause step', updated_at = now()
        where key = 'companion';"
      echo "✅ report seen → kill switch companion OFF"
      return 0
    fi
    sleep 0.5
  done
  echo "❌ no message report within 10 minutes" >&2
  return 1
}

reset() {
  sql >/dev/null <<<"update ai.kill_switches set is_off = false, reason = null, updated_at = now() where key = 'companion';"
  local saved=""
  [ -f "$state_dir/route.json" ] && saved="$(cat "$state_dir/route.json")"
  if [ -n "$saved" ]; then
    sql -v saved="$saved" >/dev/null <<'SQL'
update ai.model_routes r set primary_model = s.primary_model, fallback_model = s.fallback_model,
  max_output_tokens = s.max_output_tokens, max_cost_micros = s.max_cost_micros, enabled = s.enabled, updated_at = now()
from json_populate_record(null::ai.model_routes, :'saved'::json) s where r.task = 'chat';
SQL
  else
    sql >/dev/null <<<"delete from ai.model_routes where task = 'chat' and primary_model = '$model';"
  fi
  # The price stays when something else still points at it (rows in ai.ai_calls only name the model, no key).
  sql -v model="$model" >/dev/null <<'SQL'
delete from ai.model_prices p where p.model = :'model'
  and not exists (select 1 from ai.model_routes r where r.primary_model = p.model or r.fallback_model = p.model);
SQL
  rm -f "$state_dir/route.json"
  echo "✅ reset: chat route restored, kill switch companion on"
}

assert() { # assert <dir with the flows' screenshots>
  local shot uid row
  shot="$(find "$1" -name 'uid-companion-*.png' | head -n 1)"
  uid="${shot##*uid-companion-}"
  uid="${uid%.png}"
  [ -n "$shot" ] || { echo "❌ no uid-companion-<uid> screenshot in $1 (did companion_plan_start run?)" >&2; return 1; }
  [[ "$uid" =~ ^[A-Za-z0-9]{1,128}$ ]] || { echo "❌ not a Firebase uid: $uid" >&2; return 1; }
  # cards started | ai calls tied to this user's messages | calls whose row mentions the chat text | reports |
  # synced companion workouts. The text check reads the whole row as JSON: no column may hold what the user wrote.
  for ((i = 1; i <= 20; i++)); do
    row="$(sql -v uid="$uid" <<'SQL'
select
  (select count(*) from companion.cards c where c.user_id = :'uid' and c.status = 'started' and c.workout_id is not null)
  || '|' || (select count(*) from ai.ai_calls a
             where a.message_id in (select m.id from companion.chat_messages m where m.user_id = :'uid'))
  || '|' || (select count(*) from ai.ai_calls a where a.user_id = :'uid'
             and (row_to_json(a)::text ilike '%train today%' or row_to_json(a)::text ilike '%your plan%'))
  || '|' || (select count(*) from companion.message_reports r where r.user_id = :'uid' and r.reason = 'not_helpful')
  || '|' || (select count(*) from training.workouts w
             where w.user_id = :'uid' and w.source = 'companion' and not w.deleted and w.ended_at is not null);
SQL
)"
    IFS='|' read -r started calls leaked reports workouts <<<"$row"
    [ "$started" -ge 1 ] && [ "$calls" -ge 1 ] && [ "$leaked" -eq 0 ] && [ "$workouts" -ge 1 ] && break
    sleep 2
  done
  echo "user $uid: $started started card(s), $calls ai_calls row(s) with the message id, $leaked with chat text," \
    "$reports report(s), $workouts synced companion workout(s)"
  [ "$started" -ge 1 ] && [ "$calls" -ge 1 ] && [ "$leaked" -eq 0 ] && [ "$workouts" -ge 1 ] && [ "$reports" -ge 1 ]
}

run_all() {
  local device out status=0 watcher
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
  out="$PWD/e2e/artifacts/$(date +%Y%m%d-%H%M%S)-companion"
  mkdir -p "$out"
  trap reset EXIT
  prep
  watch >"$out/watch.log" 2>&1 &
  watcher=$!
  adb -s "$device" shell cmd uimode night yes >/dev/null # dark only during milestones
  maestro --device "$device" test --test-output-dir "$out" -e APP_ID="$dev_app_id" -e RUN_ID="$(date +%s)" \
    e2e/mobile/flows/companion_plan_start.yaml e2e/mobile/flows/companion_report_pause.yaml >"$out/maestro.log" 2>&1 ||
    status=1
  kill "$watcher" 2>/dev/null || true
  assert "$out" | tee "$out/assert.txt" || status=1
  echo "Artifacts: $out"
  return "$status"
}

case "${1:-}" in
  prep) prep ;;
  watch) watch ;;
  reset) reset ;;
  assert) assert "${2:?usage: $0 assert <dir>}" ;;
  -h | --help) sed -n '2,14p' "$0" | sed 's/^# \{0,1\}//' ;;
  "") run_all ;;
  *) echo "Unknown command: $1 (see --help)" >&2; exit 2 ;;
esac
