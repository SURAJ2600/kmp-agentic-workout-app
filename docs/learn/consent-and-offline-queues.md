# Consent, profile uploads and the offline outbox (M04, M05)

Two patterns that repeat in this app: **"the server is the bouncer"** and **"write locally first, send later"**.

## 1. Health consent (M04)
```
phone: PUT /v1/me/consents  health_ai=true, version "health-ai-2026-11"
phone: PATCH /v1/me/profile  height, weight ...
server (ONE transaction): lock profile row -> latest health_ai row -> granted AND current version? -> write
                                                                       no -> 403, nothing written
```
- `HealthAiPolicy.VERSION` is the label of the exact consent text. A new text means a new version, so old grants stop being **current** (recorded, not deleted).
- `HealthAiConsent.isCurrent` is the helper M09/M10 must call before any AI uses health data.
- "Not now" on re-consent keeps data but hides it; a real **withdrawal** wipes body stats and injuries.
- Row lock = `SELECT ... FOR UPDATE`. Without it, withdraw and PATCH racing could leave health data behind.

## 2. Profile upload queue (M04) - like a one-job WorkManager
Send order is always **consent, units, profile**. An offline guest's answers belong to that guest's own anonymous account only; if the user signs in elsewhere they are dropped. A **session generation** number ignores uploads that finish after sign-out. Code: `shared/.../profile/ProfileRepository.kt`.

## 3. Workout outbox (M05) - sync to-do list
```
log set -> ONE transaction: INSERT workout_set + INSERT outbox row
M06 (built): SyncEngine reads the outbox in order -> POST /v1/sync/push -> deletes the rows sent (see sync-across-devices.md)
```
Anything that must survive process death (open workout, rest end time) lives in the DB (`active_session`), not memory. Code: `shared/.../workout/WorkoutRepository.kt`, schema `migrations/2.sqm`.

| Pattern | Android analogy |
|---|---|
| outbox / upload queue | WorkManager queue that survives restarts |
| `2.sqm` | Room `Migration(1,2)` |
| `SecureStore` | EncryptedSharedPreferences |

## SQLite and SQLDelight traps
`INSERT OR REPLACE` deletes the old row first (reuse ids); `ON CONFLICT DO UPDATE` needs API 30; a `return` inside a transaction still commits.
