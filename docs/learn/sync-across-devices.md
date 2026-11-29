# Sync across devices (M06)

> **Status: built in M06.** This guide explains how a workout logged offline on phone A reaches phone B, in simple words, with Android analogies. The story of the build is in [BUILD-JOURNAL.md](BUILD-JOURNAL.md); the plan is `docs/plans/M06-sync.md`.

## 1. The big picture
```
phone A  log set -> ONE transaction: workout_set + outbox row      (M05)
         SyncScheduler -> SyncEngine: push outbox -> server -> pull new rows
server   POST /v1/sync/push  ->  training.* tables (+ server_version stamped by a trigger)
phone B  signs in -> SyncEngine: pull since cursor 0 -> rows applied to its SQLite
```
Push always runs **before** pull, and only one sync runs at a time (a mutex).

| Word | Simple meaning | Android analogy |
|---|---|---|
| **outbox** | to-do list of local changes, written in the same transaction as the change | a Room table drained by a WorkManager worker |
| **cursor** | "the highest `server_version` I have seen"; the next pull asks for everything after it | a paging key (Paging 3 `RemoteMediator`) |
| **tombstone** | a delete is a row with `deleted = 1`, so other phones learn about it | a soft-delete flag |
| **advisory lock** | Postgres lock on a made-up key (the user id): two pushes of the same user queue up | a `Mutex` per user |
| **savepoint** | a mark inside a transaction; one bad change rolls back to it without losing the other 499 | a nested transaction |
| **REPEATABLE READ snapshot** | pull reads all 5 tables as they were at one instant | reading from one frozen copy of the DB |
| **server_version** | one global counter the server stamps on every insert/update (a trigger, so phones cannot fake it) | a monotonically increasing row version |
| **re-check who is signed in** | right before sending, ask the auth library "who is signed in now?" and stop if it is not the owner | checking the token owner before every call, not once at job start |

## 2. Shared code (`shared/src/commonMain/.../sync/`)
- `SyncEngine`: push, then pull pages; the cursor is saved in the **same transaction** as the pulled rows, so a crash never moves the cursor past rows we did not write. A pulled row whose id is still in the outbox is skipped (your unsynced edit wins and is pushed next).
- `OutboxBatcher`: one change per row (the newest), parents before children, at most 500 changes and about 256 KB per batch; on HTTP 413 it halves the batch.
- `SyncScheduler`: one loop for every trigger (session ready, app to front, 5 s after a change, workout finished, back online) with backoff and `Retry-After`. It exposes `SyncStatus` for the "Last backed up" line.
- `SyncOwnership` + `LocalDataOwner`: **whose data is on this phone** (`sync_state.owner_uid`). Sync only runs for the owner (or for a guest adopting its own data). Guest meets an account: ask "Add to account" (every row gets a new id, links are re-mapped) or "Delete". Another account's backed-up data is replaced; unbacked-up data asks first.
- `SessionStore`: sign-out backs up first (guests skip it), a server-ended session keeps the data for the same account, signing out mid-workout finishes the workout first. Sign-ins that can switch accounts run inside `whileSyncPaused`.
- Phone SQL: `Sync.sq`, schema v4 (`3 -> 4`). minSdk 26 has SQLite 3.18 (no UPSERT), so a pulled row is `UPDATE`, then `INSERT OR IGNORE`, and the **changed-row count** says whether it was written (0 = refused by a CHECK, reported as "IgnoredByConstraint").

## 3. Android (WorkManager) and iOS (BGTaskScheduler)
| Trigger | Android | iOS |
|---|---|---|
| after a change | unique work `sync`, 10 s delay, CONNECTED, REPLACE | in-app only |
| workout finished | expedited work `sync_now` | `beginBackgroundTask` (~30 s) |
| now and then | `PeriodicWork` 12 h, CONNECTED, battery not low | `BGAppRefreshTask app.yeahbuddy.sync`, earliest 4 h, re-submitted each run |
| online again | `ConnectivityManager` callback | `NWPathMonitor` |
| app to front | `ProcessLifecycleOwner` ON_START | `scenePhase == .active` |
Each job ends by calling the shared `SyncScheduler.syncInBackground()`. `SyncWorker` maps the result to `Result.success()` / `retry()`; iOS to `setTaskCompleted(success:)`. The OS decides **when** background jobs really run, so never promise an exact time.

## 4. Server (`server/modules/training`, migration `V009__training_sync.sql`)
- **Push** (`POST /v1/sync/push`, up to 500 changes, 1 MB): one transaction, the per-user advisory lock, then every change in its own savepoint. The answer lists each `changeId` exactly once as `applied`, `skipped` (already in `sync.applied_changes`) or `rejected` (`not_found`, `validation_failed`). A set whose parent row belongs to another user is `not_found` (otherwise it would be an IDOR through the parent). Deletes win over edits.
- **Pull** (`GET /v1/sync/pull?since&limit`): all 5 tables in one `REPEATABLE READ` read-only transaction. `limit` is **per table**. If a table has more than `limit` rows, the cursor is the lowest "limit-th version" of the full tables, so no row is ever skipped. `since=0` leaves tombstones out. `fullResyncRequired` when the cursor is older than the purge watermark.
- **Triggers and roles:** `sync.stamp_server_version()` stamps `server_version` + `synced_at` on every write; `app_api` can never DELETE training rows; only `app_worker` runs `sync.purge()` (tombstones 90 days, applied changes 30 days).
- Try it: `./gradlew :server:api:test --tests '*SyncApiIT*'` (Testcontainers) and, locally, `e2e/mobile/scripts/assert-sync.sh` (counts a user's synced rows with psql).

## 5. Mistakes we made (and the rule that avoids each)
1. Pushed guest G's outbox with account B's token while Firebase had switched but our session had not: **re-check the live user before every batch.**
2. "Start over" showed the old account's workouts to the next guest: **every exit from signed-in must run the ownership rule.**
3. Sign-out wiped an open workout: **list what is in flight before a wipe.**
4. `INSERT OR IGNORE` hid a CHECK failure: **check the changed-row count, not "no error".**

## 6. Check yourself
1. Why does the server stamp `server_version` instead of using the phone's `updated_at`?
2. Why can a pull page not simply return the highest version it saw across tables?
3. What happens to an outbox row if its id comes back in a pull before it was pushed?
4. Why does a guest's sign-out skip the backup?
5. Which Android class would you use for "run once, 10 s from now, only when online, replace the earlier one"?
