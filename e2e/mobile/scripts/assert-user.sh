#!/usr/bin/env bash
# Checks that the server stored a user correctly after an E2E flow: identity.users has a row whose id is the
# Firebase user id and whose auth_provider is the expected one.
#   e2e/mobile/scripts/assert-user.sh <uid> <provider>            e.g. Xb1…C6 google
#   e2e/mobile/scripts/assert-user.sh <email> <provider>          looks the uid up in the local Auth emulator
# provider: anonymous | google | apple | password. With an email, the row's email must match too (password: the
# row must have no email, as an unverified address isn't stored).
# Local stack only (Docker Postgres + the Auth emulator from infra/local); never staging or prod.
# Exit 0 = ok; 1 = not found or wrong provider/email (prints what it found); 2 = bad arguments.
set -euo pipefail

container="${POSTGRES_CONTAINER:-yeahbuddy-postgres-1}"
auth_emulator="${FIREBASE_AUTH_EMULATOR_HOST:-localhost:9099}"
project="${FIREBASE_PROJECT_ID:-demo-yeahbuddy}"

if [ $# -ne 2 ]; then sed -n '2,8p' "$0" | sed 's/^# \{0,1\}//' >&2; exit 2; fi
who="$1"
provider="$2"
case "$provider" in anonymous | google | apple | password) ;; *) echo "Unknown provider: $provider" >&2; exit 2 ;; esac

email=""
if [[ "$who" == *@* ]]; then
  email="$(printf '%s' "$who" | tr '[:upper:]' '[:lower:]')"
  # The emulator's admin API accepts the fixed "owner" token. Lookup by email → the account's localId (= uid).
  uid="$(curl -sf -H 'Authorization: Bearer owner' -H 'Content-Type: application/json' \
    -d "$(jq -cn --arg e "$email" '{email: [$e]}')" \
    "http://$auth_emulator/identitytoolkit.googleapis.com/v1/projects/$project/accounts:lookup" |
    jq -r '.users[0].localId // empty')"
  if [ -z "$uid" ]; then echo "❌ no Auth emulator account for $email" >&2; exit 1; fi
else
  uid="$who"
fi
# Firebase uids are letters and digits; refuse anything else before it goes near SQL.
if ! [[ "$uid" =~ ^[A-Za-z0-9]{1,128}$ ]]; then echo "Not a Firebase uid: $uid" >&2; exit 2; fi

# psql variables (:'uid') quote the value safely; -At prints bare "provider|email".
row="$(docker exec -i "$container" psql -U app_owner -d yeahbuddy -v ON_ERROR_STOP=1 -At -v uid="$uid" <<'SQL'
select auth_provider || '|' || coalesce(email::text, '') from identity.users where id = :'uid';
SQL
)"
if [ -z "$row" ]; then echo "❌ identity.users has no row with id $uid" >&2; exit 1; fi

found_provider="${row%%|*}"
found_email="${row#*|}"
if [ "$found_provider" != "$provider" ]; then
  echo "❌ user $uid: auth_provider is '$found_provider', expected '$provider'" >&2
  exit 1
fi
# The server keeps a password account's email only once it is verified (IdentityService.storableEmail), and
# emulator sign-ups never are: that row must have no email at all.
[ "$provider" = password ] && email=""
if [ "$provider" = password ] && [ -n "$found_email" ]; then
  echo "❌ user $uid: unverified password account has email '$found_email', expected none" >&2
  exit 1
fi
if [ -n "$email" ] && [ "$found_email" != "$email" ]; then
  echo "❌ user $uid: email is '$found_email', expected '$email'" >&2
  exit 1
fi
echo "✅ identity.users: id $uid, auth_provider $found_provider${found_email:+, email $found_email}"
