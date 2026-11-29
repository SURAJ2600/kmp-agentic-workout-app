#!/usr/bin/env bash
# Starts the local stack: Docker services (Postgres, Firebase Auth emulator, Mailpit), the API server on :8080 and the
# admin panel on :8090.
#   ./scripts/dev-up.sh          start (or reuse) everything and wait until each /readyz says the DB is up
#   ./scripts/dev-up.sh --stop   stop the API and admin servers this script started (Docker services keep running;
#                                stop them with: docker compose -f infra/local/docker-compose.yml down)
# The servers run in the background; logs are build/dev/server.log (API) and build/dev/admin.log.
# Values come from infra/local/.env if present.
set -euo pipefail
cd "$(dirname "$0")/.."

compose=(docker compose -f infra/local/docker-compose.yml)
log_dir=build/dev
api_port="${PORT:-8080}"
admin_port="${ADMIN_PORT:-8090}"

# Stops only what this script started (the pids in the service's pid file), never some other program on the port.
stop_server() { # $1 = name (server | admin), $2 = label
  local pid_file="$log_dir/$1.pid"
  if [ ! -f "$pid_file" ]; then
    echo "No $2 started by dev-up.sh (no $pid_file); nothing stopped."
    return
  fi
  # shellcheck disable=SC2046 # one pid per line, split on purpose
  kill $(cat "$pid_file") 2>/dev/null || true
  rm -f "$pid_file"
  echo "$2 stopped."
}

if [ "${1:-}" = "--stop" ]; then
  stop_server server "API server"
  stop_server admin "Admin panel"
  exit 0
fi

if [ -f infra/local/.env ]; then
  set -a # export every variable the file defines (compose and the servers read them)
  # shellcheck disable=SC1091
  . infra/local/.env
  set +a
fi

echo "==> Docker services (Postgres, Firebase Auth emulator, Mailpit)"
"${compose[@]}" up -d --wait

# The DB owner role was renamed to app_owner in M01. An older local volume still has the old roles, and Postgres
# only creates roles for a NEW volume, so the server can't log in. Detect that and say how to reset.
if ! "${compose[@]}" exec -T postgres psql -U app_owner -d "${POSTGRES_DB:-yeahbuddy}" -tAc \
  "select 1 from pg_roles where rolname = 'app_api'" 2>/dev/null | grep -q 1; then
  echo "The local Postgres volume is from an older setup (role app_owner or app_api is missing)." >&2
  echo "Reset it (deletes LOCAL test data only): ${compose[*]} down -v && ./scripts/dev-up.sh" >&2
  exit 1
fi

# Starts `./gradlew <task>` in the background unless something already answers /readyz on <port>, then waits.
# The pid file holds the gradlew client and the server JVM it forks (whoever listens on the port once ready).
start_server() { # $1 = name (log/pid file), $2 = label, $3 = gradle task, $4 = port, $5... = env vars to drop
  local name=$1 label=$2 task=$3 port=$4
  shift 4
  local unset_args=()
  for var in "$@"; do unset_args+=(-u "$var"); done
  local ready_url="http://localhost:$port/readyz" log="$log_dir/$name.log" pid_file="$log_dir/$name.pid"
  if curl -sf "$ready_url" >/dev/null; then
    echo "==> $label already running on :$port"
  else
    mkdir -p "$log_dir"
    echo "==> Starting the $label (log: $log)"
    # This is the local stack: the only place (with dev) where the servers may trust the Auth emulator.
    # PORT is set per server: both application.conf files read it.
    # `env -u VAR` drops a secret a server doesn't need (the admin panel never calls the AI).
    APP_ENV="${APP_ENV:-local}" PORT="$port" \
      nohup env ${unset_args[@]+"${unset_args[@]}"} ./gradlew --quiet "$task" -Pserver.gitSha="$(git rev-parse --short HEAD)" >"$log" 2>&1 &
    local gradle_pid=$!
    echo "$gradle_pid" >"$pid_file"
    # First run compiles the server, so allow a few minutes.
    for _ in $(seq 1 180); do
      if curl -sf "$ready_url" >/dev/null; then
        # The server JVM is forked by the Gradle daemon, not by gradlew, so record whoever now answers on the port.
        lsof -ti "tcp:$port" -sTCP:LISTEN >>"$pid_file" || true
        break
      fi
      if ! kill -0 "$gradle_pid" 2>/dev/null; then
        echo "The $label exited. Last lines of $log:" >&2
        tail -n 30 "$log" >&2
        exit 1
      fi
      sleep 2
    done
  fi
  if ! body="$(curl -sf "$ready_url")"; then
    echo "The $label did not become ready at $ready_url. See $log." >&2
    exit 1
  fi
  echo "$label ready: $body"
}

# One after the other: the second Gradle build starts once the first has compiled and is serving.
start_server server "API server" :server:api:run "$api_port"
start_server admin "Admin panel" :server:admin:run "$admin_port" OPENROUTER_API_KEY

echo "API http://localhost:$api_port · Admin http://localhost:$admin_port · Auth emulator UI http://localhost:4000" \
  "· Mailpit http://localhost:8025"
