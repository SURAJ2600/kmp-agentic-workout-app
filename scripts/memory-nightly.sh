#!/usr/bin/env bash
# The nightly memory consolidation (M11), by hand, on the LOCAL stack only (Cloud Scheduler runs it at 03:00 UTC from
# M19). Needs Postgres from ./scripts/dev-up.sh (or docker compose -f infra/local/docker-compose.yml up -d postgres).
#   ./scripts/memory-nightly.sh prep    price "local/memory" (free) + route the memory_upkeep task to it (local DB)
#   ./scripts/memory-nightly.sh run     start the worker on :8091 if needed (APP_ENV=local, fake model), POST
#                                       /jobs/memory/nightly, wait for the run's summary line and print it:
#                                         memory_consolidation users=… ops=… ok=… … paused_by=none
#   ./scripts/memory-nightly.sh reset   stop the worker this script started and undo prep
# The worker log is build/dev/worker.log. It logs ids and counts only, never memory text.
set -euo pipefail
cd "$(dirname "$0")/.."

compose=(docker compose -f infra/local/docker-compose.yml)
log_dir=build/dev
log="$log_dir/worker.log"
pid_file="$log_dir/worker.pid"
port="${WORKER_PORT:-8091}"
worker="http://127.0.0.1:$port"

if [ -f infra/local/.env ]; then
  set -a # the DB passwords etc. the worker reads
  # shellcheck disable=SC1091
  . infra/local/.env
  set +a
fi

sql() { # $1 = SQL, run as the owner inside the LOCAL Postgres container (never a remote database)
  "${compose[@]}" exec -T postgres psql -v ON_ERROR_STOP=1 -q -U app_owner -d "${POSTGRES_DB:-yeahbuddy}" -c "$1"
}

prep() {
  sql "INSERT INTO ai.model_prices (model, input_micros_per_mtok, output_micros_per_mtok, source)
       VALUES ('local/memory', 0, 0, 'manual') ON CONFLICT (model) DO NOTHING;
       INSERT INTO ai.model_routes (task, primary_model, max_output_tokens, max_cost_micros)
       VALUES ('memory_upkeep', 'local/memory', 800, 10000)
       ON CONFLICT (task) DO UPDATE SET primary_model = 'local/memory', fallback_model = NULL,
         max_output_tokens = 800, max_cost_micros = 10000, enabled = true;"
  echo "memory_upkeep -> local/memory (the fake model's memory script)."
}

start_worker() {
  if curl -sf "$worker/healthz" >/dev/null; then
    echo "==> Worker already running on :$port"
    return
  fi
  mkdir -p "$log_dir"
  echo "==> Starting the worker (log: $log)"
  # Fake model: the local/memory route only exists there. `env -u` keeps a real key out of this process.
  APP_ENV=local AI_PROVIDER=fake PORT="$port" \
    nohup env -u OPENROUTER_API_KEY ./gradlew --quiet :server:worker:run >"$log" 2>&1 &
  local gradle_pid=$!
  echo "$gradle_pid" >"$pid_file"
  for _ in $(seq 1 180); do
    if curl -sf "$worker/healthz" >/dev/null; then
      lsof -ti "tcp:$port" -sTCP:LISTEN >>"$pid_file" || true
      return
    fi
    if ! kill -0 "$gradle_pid" 2>/dev/null; then
      echo "The worker exited. Last lines of $log:" >&2
      tail -n 30 "$log" >&2
      exit 1
    fi
    sleep 2
  done
  echo "The worker did not answer $worker/healthz. See $log." >&2
  exit 1
}

run() {
  start_worker
  local before
  before="$(grep -c 'memory_consolidation users=' "$log" 2>/dev/null || true)"
  echo "==> POST /jobs/memory/nightly"
  curl -sf -X POST "$worker/jobs/memory/nightly"
  echo
  for _ in $(seq 1 120); do
    if [ "$(grep -c 'memory_consolidation users=' "$log" 2>/dev/null || true)" -gt "${before:-0}" ]; then
      grep -E 'memory_consolidat(e user|ion users)=' "$log" | tail -n 20
      return
    fi
    sleep 1
  done
  echo "No summary line after 120 s. See $log." >&2
  exit 1
}

reset() {
  if [ -f "$pid_file" ]; then
    # shellcheck disable=SC2046 # one pid per line, split on purpose
    kill $(cat "$pid_file") 2>/dev/null || true
    rm -f "$pid_file"
    echo "Worker stopped."
  fi
  sql "DELETE FROM ai.model_routes WHERE task = 'memory_upkeep' AND primary_model = 'local/memory';
       DELETE FROM ai.model_prices WHERE model = 'local/memory'
         AND NOT EXISTS (SELECT 1 FROM ai.model_routes WHERE primary_model = 'local/memory' OR fallback_model = 'local/memory');"
  echo "prep undone."
}

case "${1:-}" in
  prep) prep ;;
  run) run ;;
  reset) reset ;;
  *) echo "usage: $0 prep|run|reset" >&2; exit 2 ;;
esac
