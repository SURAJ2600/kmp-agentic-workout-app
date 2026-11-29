#!/usr/bin/env bash
# The M17 privacy jobs, by hand, on the LOCAL stack only (Cloud Scheduler runs them from M19). Needs Postgres and the
# Firebase Auth emulator from ./scripts/dev-up.sh (or docker compose -f infra/local/docker-compose.yml up -d).
#   ./scripts/privacy-run.sh exports            build every queued export now (the worker also polls every 10 s)
#   ./scripts/privacy-run.sh hard-delete        erase every account whose 30 days are over
#   ./scripts/privacy-run.sh retention          delete old chat, expired exports, old idempotency keys, idle guests
#   ./scripts/privacy-run.sh --due-now <uid>    make <uid>'s deletion request due now (owner SQL on the LOCAL
#                                               database), then run hard-delete: the Done-when demo
#   ./scripts/privacy-run.sh stop               stop the worker this script (or memory-nightly.sh) started
# Each job prints {"processed": n, "failed": m}. The worker (port 8091, APP_ENV=local) is started if needed; its log is
# build/dev/worker.log and holds request and user ids only.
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

start_worker() {
  if curl -sf "$worker/healthz" >/dev/null; then
    return
  fi
  mkdir -p "$log_dir"
  echo "==> Starting the worker (log: $log)"
  # Fake model only: `env -u` keeps a real OpenRouter key out of this process.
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

job() { # $1 = exports | hard-delete | retention
  start_worker
  echo "==> POST /jobs/privacy/$1"
  curl -sf -X POST "$worker/jobs/privacy/$1"
  echo
}

due_now() { # $1 = uid; psql binds it as a variable (:'uid'), so no uid can break or inject SQL
  local uid="$1"
  "${compose[@]}" exec -T postgres psql -v ON_ERROR_STOP=1 -q -U app_owner -d "${POSTGRES_DB:-yeahbuddy}" \
    -v uid="$uid" <<'SQL'
UPDATE identity.data_requests SET due_at = now()
WHERE user_id = :'uid' AND kind = 'deletion' AND status = 'queued';
SQL
  echo "Deletion request of $uid is due now."
}

stop() {
  if [ -f "$pid_file" ]; then
    # shellcheck disable=SC2046 # one pid per line, split on purpose
    kill $(cat "$pid_file") 2>/dev/null || true
    rm -f "$pid_file"
    echo "Worker stopped."
  fi
}

case "${1:-}" in
  exports | hard-delete | retention) job "$1" ;;
  --due-now)
    [ -n "${2:-}" ] || { echo "usage: $0 --due-now <uid>" >&2; exit 2; }
    due_now "$2"
    job hard-delete
    ;;
  stop) stop ;;
  *) echo "usage: $0 exports|hard-delete|retention|--due-now <uid>|stop" >&2; exit 2 ;;
esac
