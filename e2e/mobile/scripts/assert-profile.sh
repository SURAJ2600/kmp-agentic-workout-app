#!/usr/bin/env bash
# Checks what the server stored for a guest after the M04 onboarding flows (local Postgres via docker exec).
#   e2e/mobile/scripts/assert-profile.sh <uid> full       onboarding_guest_full, before the withdrawal
#   e2e/mobile/scripts/assert-profile.sh <uid> wiped      onboarding_guest_full, after Privacy › AI use off
#   e2e/mobile/scripts/assert-profile.sh <uid> declined   onboarding_decline_profile
# full:     the answers (build_muscle, 1_3y, 4 days {1,3,5,6}, 60 min, full_gym), 180 cm, 78 kg, born this year − 29,
#           male, onboarding done; one active onboarding injury memory (knee, left, "sore on deep squats"); latest
#           health_ai = granted for the current policy version; age_confirmed granted.
# wiped:    same answers, but height/weight/birth year/sex empty and no injury memory; latest health_ai = withdrawn
#           after an earlier grant (the consent history is kept).
# declined: lose_fat, new, 3 days, 45 min, home_dumbbells, onboarding done, units lb; no health data or memory;
#           health_ai only ever "no".
# Local stack only (Docker Postgres from infra/local); never staging or prod.
# Exit 0 = ok; 1 = something differs (prints every difference); 2 = bad arguments.
set -euo pipefail
cd "$(dirname "$0")/../../.."

container="${POSTGRES_CONTAINER:-yeahbuddy-postgres-1}"

if [ $# -ne 2 ]; then sed -n '2,15p' "$0" | sed 's/^# \{0,1\}//' >&2; exit 2; fi
uid="$1"
expect="$2"
case "$expect" in full | wiped | declined) ;; *) echo "Unknown expectation: $expect" >&2; exit 2 ;; esac
# Firebase uids are letters and digits; refuse anything else before it goes near SQL.
if ! [[ "$uid" =~ ^[A-Za-z0-9]{1,128}$ ]]; then echo "Not a Firebase uid: $uid" >&2; exit 2; fi

# The health policy version the app sends, read from the shared constant so the two can't drift.
policy="$(sed -n 's/.*const val VERSION = "\(health-ai-[^"]*\)".*/\1/p' \
  shared/src/commonMain/kotlin/app/yeahbuddy/model/account/ConsentDto.kt)"
[ -n "$policy" ] || { echo "Can't find HealthAiPolicy.VERSION" >&2; exit 2; }

# One line of "name=value" pairs (psql variables quote the uid safely; -At prints bare values).
facts="$(docker exec -i "$container" psql -U app_owner -d yeahbuddy -v ON_ERROR_STOP=1 -At -F ' ' -v uid="$uid" <<'SQL'
select
  'profile=' || count(*) over (),
  'goal=' || coalesce(p.goal, '-'),
  'experience=' || coalesce(p.experience, '-'),
  'days=' || coalesce(p.days_per_week::text, '-'),
  'minutes=' || coalesce(p.session_minutes::text, '-'),
  'location=' || coalesce(p.location_type, '-'),
  'training_days=' || coalesce(nullif(array_to_string(p.training_days, ','), ''), '-'),
  'height=' || coalesce(p.height_cm::int::text, '-'),
  'weight=' || coalesce(p.weight_kg::int::text, '-'),
  'birth_year=' || coalesce(p.birth_year::text, '-'),
  'sex=' || coalesce(p.sex, '-'),
  'onboarded=' || (p.onboarding_completed_at is not null),
  'units=' || coalesce(u.units, '-'),
  'injuries=' || (select count(*) from memory.memories m where m.user_id = :'uid' and m.category = 'injury'),
  'onboarding_injury=' || coalesce((select array_to_string(m.entities, ',') || ':' || m.text
      from memory.memories m where m.user_id = :'uid' and m.category = 'injury' and m.source = 'onboarding'
        and m.status = 'active' limit 1), '-'),
  'health_latest=' || coalesce((select c.granted::text || '@' || c.policy_version from identity.consents c
      where c.user_id = :'uid' and c.kind = 'health_ai' order by c.created_at desc, c.id desc limit 1), '-'),
  'health_ever_granted=' || exists(select 1 from identity.consents c
      where c.user_id = :'uid' and c.kind = 'health_ai' and c.granted),
  'age_confirmed=' || exists(select 1 from identity.consents c
      where c.user_id = :'uid' and c.kind = 'age_confirmed' and c.granted)
from identity.users u join identity.user_profiles p on p.user_id = u.id
where u.id = :'uid';
SQL
)"
if [ -z "$facts" ]; then echo "❌ no user/profile row for $uid" >&2; exit 1; fi

# get <name>: the value after " name=" (macOS bash 3.2 has no associative arrays). The injury note has spaces, so it
# runs up to the next field instead of the next space.
get() {
  case "$1" in
    onboarding_injury) printf ' %s' "$facts" | sed -n 's/.* onboarding_injury=\(.*\) health_latest=.*/\1/p' ;;
    *) printf ' %s' "$facts" | sed -n "s/.* $1=\([^ ]*\).*/\1/p" ;;
  esac
}

failures=0
want() { # want <name> <expected value>
  local value
  value="$(get "$1")"
  if [ "$value" != "$2" ]; then
    echo "❌ $1: got '$value', expected '$2'" >&2
    failures=$((failures + 1))
  fi
}

want onboarded true
case "$expect" in
  full | wiped)
    want goal build_muscle
    want experience 1_3y
    want days 4
    want minutes 60
    want location full_gym
    want training_days 1,3,5,6
    want age_confirmed true
    want health_ever_granted true
    ;;
  declined)
    want goal lose_fat
    want experience new
    want days 3
    want minutes 45
    want location home_dumbbells
    want training_days -
    want units lb
    want health_ever_granted false
    ;;
esac
case "$expect" in
  full)
    want height 180
    want weight 78
    want birth_year "$(($(date +%Y) - 29))"
    want sex male
    want injuries 1
    want onboarding_injury "knee,left:sore on deep squats"
    want health_latest "true@$policy"
    ;;
  wiped | declined)
    for field in height weight birth_year sex; do want "$field" -; done
    want injuries 0
    want onboarding_injury -
    want health_latest "false@$policy"
    ;;
esac

if [ "$failures" -gt 0 ]; then
  echo "   (stored: $facts)" >&2
  exit 1
fi
echo "✅ $expect: user $uid — $facts"
