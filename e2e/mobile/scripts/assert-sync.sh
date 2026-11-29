#!/usr/bin/env bash
# M06: checks that a phone's workouts reached the server. Counts the user's live (not deleted) rows in Postgres:
# finished workouts, and completed sets — optionally only the sets at one weight × reps. Retries, because the phone
# uploads a few seconds after the network comes back (WorkManager / the sync debounce).
#   e2e/mobile/scripts/assert-sync.sh <uid|email> <workouts> <sets> [<weight_kg> <reps>]
#   e2e/mobile/scripts/assert-sync.sh e2e-sync-123@example.test 1 3 60 12     1 workout, 3 sets of 60 kg × 12
# With an email, the uid is looked up in the local Auth emulator. Counts are "at least", so a re-run on the same
# account still passes; RETRIES (default 20) × 2 s is how long it waits.
# Local stack only (Docker Postgres + the Auth emulator from infra/local); never staging or prod.
# Exit 0 = ok; 1 = not there in time (prints what it found); 2 = bad arguments.
set -euo pipefail

container="${POSTGRES_CONTAINER:-yeahbuddy-postgres-1}"
auth_emulator="${FIREBASE_AUTH_EMULATOR_HOST:-localhost:9099}"
project="${FIREBASE_PROJECT_ID:-demo-yeahbuddy}"
retries="${RETRIES:-20}"

if [ $# -ne 3 ] && [ $# -ne 5 ]; then sed -n '2,10p' "$0" | sed 's/^# \{0,1\}//' >&2; exit 2; fi
who="$1"
want_workouts="$2"
want_sets="$3"
weight="${4:-}"
reps="${5:-}"
for n in "$want_workouts" "$want_sets" ${reps:+"$reps"}; do
  [[ "$n" =~ ^[0-9]+$ ]] || { echo "Not a count: $n" >&2; exit 2; }
done
[ -z "$weight" ] || [[ "$weight" =~ ^[0-9]+(\.[0-9]+)?$ ]] || { echo "Not a weight: $weight" >&2; exit 2; }

if [[ "$who" == *@* ]]; then
  email="$(printf '%s' "$who" | tr '[:upper:]' '[:lower:]')"
  # The emulator's admin API accepts the fixed "owner" token. Lookup by email → the account's localId (= uid).
  uid="$(curl -sf -H 'Authorization: Bearer owner' -H 'Content-Type: application/json' \
    -d "$(jq -cn --arg e "$email" '{email: [$e]}')" \
    "http://$auth_emulator/identitytoolkit.googleapis.com/v1/projects/$project/accounts:lookup" |
    jq -r '.users[0].localId // empty')"
  [ -n "$uid" ] || { echo "❌ no Auth emulator account for $email" >&2; exit 1; }
else
  uid="$who"
fi
# Firebase uids are letters and digits; refuse anything else before it goes near SQL.
[[ "$uid" =~ ^[A-Za-z0-9]{1,128}$ ]] || { echo "Not a Firebase uid: $uid" >&2; exit 2; }

counts() { # prints "<workouts>|<sets>|<matching sets>"; psql variables (:'uid') quote the values safely
  docker exec -i "$container" psql -U app_owner -d yeahbuddy -v ON_ERROR_STOP=1 -At \
    -v uid="$uid" -v weight="${weight:-0}" -v reps="${reps:-0}" <<'SQL'
select
  (select count(*) from training.workouts w
     where w.user_id = :'uid' and not w.deleted and w.ended_at is not null)
  || '|' ||
  (select count(*) from training.sets s
     where s.user_id = :'uid' and not s.deleted and s.completed_at is not null)
  || '|' ||
  (select count(*) from training.sets s
     where s.user_id = :'uid' and not s.deleted and s.completed_at is not null
       and s.weight_kg = :'weight'::numeric and s.reps = :'reps'::int);
SQL
}

found=""
for ((i = 1; i <= retries; i++)); do
  found="$(counts)"
  IFS='|' read -r workouts sets matching <<<"$found"
  if [ "$workouts" -ge "$want_workouts" ] && [ "$sets" -ge "$want_sets" ] &&
    { [ -z "$weight" ] || [ "$matching" -ge "$want_sets" ]; }; then
    echo "✅ server has user $uid's training: $workouts finished workout(s), $sets completed set(s)${weight:+, $matching at $weight kg × $reps}"
    exit 0
  fi
  [ "$i" -lt "$retries" ] && sleep 2
done
IFS='|' read -r workouts sets matching <<<"$found"
echo "❌ user $uid after $((retries * 2)) s: $workouts finished workout(s) (want $want_workouts), $sets completed set(s) (want $want_sets)${weight:+, $matching at $weight kg × $reps}" >&2
exit 1
