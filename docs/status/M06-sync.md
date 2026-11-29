# M06 — Sync across devices

**Status:** 🟢 Done · **Launch?** Yes · **Started:** 2026-11-24 · **Done:** 2026-11-25

**Done when:** A workout logged offline on phone A appears on phone B after signing in.

See `../MILESTONES.md` for scope. Design detail: `../text/*.txt`.

## Checklist

### Backend / DB
- [x] Decide: when the session becomes NeedsSignIn (deleted/disabled/revoked), keep unsynced outbox items for the same user signing back in instead of clearing them (M02 clears all user data)
- [x] Next free migration training + sync: server_version sequence + triggers, applied_changes
- [x] `POST /v1/sync/push` (≤500 changes), `GET /v1/sync/pull`
- [x] Tombstones, per-user advisory lock

### Shared (KMP)
- [x] Outbox table, push/pull client, last-write-wins
- [x] Sync triggers: app open, after change, after workout

### Android
- [x] WorkManager background sync

### iOS
- [x] BGTaskScheduler background sync

### Tests
- [x] Testcontainers sync tests (duplicate push, conflicting edits, delete)

## Learn (try `/explain <topic>`)
- Offline-first sync
- Idempotent writes
- Postgres triggers & sequences
- Advisory locks

## Log
- 2026-11-24 — 🟡 In progress
- 2026-11-25 — 🟢 Done
