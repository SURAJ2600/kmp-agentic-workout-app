# M02 — Accounts & sign-in

**Status:** 🟢 Done · **Launch?** Yes · **Started:** 2026-11-18 · **Done:** 2026-11-18

**Done when:** A guest links Google, keeps the same Firebase UID, and the user row exists in Postgres.

See `../MILESTONES.md` for scope. Design detail: `../text/*.txt`.

## Checklist

### Backend / DB
- [x] V003 identity: users, user_profiles, consents, devices (V002 is the roles migration); V004 ops idempotency keys; V005 `age_confirmed` consent kind
- [x] Firebase ID-token verification + App Check (monitor mode) — verified against the local Auth emulator; real App Check providers + enforce → M19
- [x] `/v1/me` POST/GET/PATCH/DELETE, `/v1/me/devices` (+ `GET/PUT /v1/me/consents`)
- [x] Idempotency keys + per-user rate limit (60/min)

### Android
- [x] 3 welcome screens
- [x] Guest (anonymous) sign-in
- [x] Save-your-progress sheet
- [x] Link Google / email+password — Google is a fake IdP token on the emulator ("Emulator account" dialog); real Google client → M19
- [x] Age 16+ and Terms + Privacy acceptance (recorded as consents with policy version, on the "One last step" screen after sign-up); sign out

### iOS
- [x] Same flows + Sign in with Apple — fake Apple/Google on the emulator; real Apple capability + Services ID → M19

### Tests
- [x] Token verification tests, `/v1/me` contract tests, linking keeps UID (FirebaseEmulatorIT, IdentityApiIT, Maestro `auth_guest_link_google` + `assert-user.sh`)

## Learn (try `/explain <topic>`)
- Firebase Auth & ID tokens
- Anonymous → linked accounts
- App Check
- Idempotency

## Log
- 2026-11-18 — 🟡 In progress: orchestrate: planning
- 2026-11-18 — all checklist items ticked (step 14); cloud parts listed in M19 › Cloud setup (deferred). Waiting for the final gate + security review before done.
- 2026-11-18 — 🟢 Done
- 2026-11-18 — merged to `main` (`2fc9547`) and pushed; CI run 44271415158.
