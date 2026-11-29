# M06 — Sync across devices (approved plan)

**Approved by the owner 2026-11-24 — Execute all.** Decisions: D1 back up then remove on sign-out (dialog only if offline) · D2 guest → existing account: ask [Add to account]/[Delete from this phone] · D3 NeedsSignIn: keep data for the same account; other account → replace if backed up, else ask · D4 workout logs = normal personal data (no health_ai gate) · D5 Done-when demo = 1 emulator + clearState, plus one manual Android→iOS recording. Q1 add `exercise` to server CHECK · Q2 `SyncEntity` mapping, no renames · idempotency complete/release fix stays for M08/M09.

# M06 — Sync across devices: plan

The project profile `.claude/orchestrate.local.md` was found and read. There is no ticket tracker here: the "ticket" is `docs/status/M06-sync.md`, and it has no sub-tickets, so this is not an epic. No open PR touches sync (only Dependabot PRs #1–3 are open).

## 1. Goal
A workout logged offline on phone A is uploaded when A is back online. When the same account signs in on phone B, it is downloaded there and shows up as "Last time 60 × 12", with next session suggesting 62.5 kg. Another person's data must never be uploaded into the wrong account.

## 2. What exists today
- **Phone schema:** `shared/src/commonMain/sqldelight/migrations/2.sqm` (v3) has 5 synced tables. Each has `updated_at`, `server_version` (always 0 so far) and `deleted`.
  - It has an `outbox(change_id, table_name, row_id, op, created_at)`. There is **no owner / user id anywhere in the local database**.
  - `workout.source` CHECK allows `empty, program, exercise, repeat` (`2.sqm:10`).
  - `user_exercise_setting.exercise_id` is UNIQUE.
  - `workout_exercise` has columns that exist only on the phone: `exercise_name`, `rep_min`, `rep_max`, `rest_seconds`.
- **Writes:** `workout/WorkoutRepository.kt:468-473`. Every write is one transaction that also adds an outbox row per changed row. Deletes are tombstones with op `delete`.
  - The open workout is found with `activeWorkout` (`Workout.sq:68`: `ended_at IS NULL AND deleted = 0`). `active_session` is local-only; it is created in `startLocked` (`:503`) and cleared at finish/discard (`:455`, `:739`).
  - PRs are always inserted with a new id (`:787-804`). The setting row reuses its id because of the UNIQUE constraint (`:350-367`).
- **Session:** `session/SessionStore.kt`.
  - `signOut()` → `forgetUser()` (`:162`, `:272`) clears SecureStore and settings but **leaves the training tables**.
  - `endSession` (NeedsSignIn) does the same. Its comment says "There is no offline outbox yet" (`~:262-266`). That is now false.
  - `SessionSyncHook` (`session/SessionSyncHook.kt`) runs `afterSync(uid)` after a successful `POST /v1/me`. It also has `onGuestCreated` and `onUserForgotten`.
  - `retry()` only calls `afterSync` again when `syncedUid != uid` (`:102`). So "app opened" needs its own trigger.
- **Ownership pattern to copy:** `profile/ProfileRepository.kt:76-82, 388-394`. It uses `owner` + `ownedBy()`. A local guest's queue is adopted only by that guest's own anonymous account.
- **Switch-account prompt:** `auth/AuthStore.kt:53` promises "your guest workouts stay on this phone".
- **Server:**
  - Migrations V001–V008 exist; the `training` and `sync` schemas don't.
  - Exposed + Hikari as `app_api` (`core/db/Database.kt`). Feature modules live in `server/modules/{identity,catalog}`, with DTOs taken from `:shared` (`modules/identity/build.gradle.kts`).
  - Account status rule: no row → 404, `deleting` → 401, `blocked` → 403 (`IdentityService.kt:3-4, 185-193`).
  - Rate limit is 60 requests/min per user (`api/.../application.conf:63`). Body limit is 1 MB → 413 (`HttpConfig.kt:14`).
- **Idempotency:** `core/http/Idempotency.kt` keys on the `Idempotency-Key` header. Sync push does **not** use it, because per-change `changeId`s go into `sync.applied_changes`. So the `complete()/release()` ownership bug doesn't affect M06. **Recommendation: don't fix it here; it stays a must-fix before M08/M09.**
- **Catalog ids** are deterministic UUIDs based on the name (`tools/catalog-import/.../SourceExercise.kt:65`). The phone snapshot and the server therefore agree, and the `exercise_id` foreign keys hold.
- **Android minSdk 26** means SQLite 3.18: **no `INSERT … ON CONFLICT DO UPDATE`**. SQLDelight's default dialect will refuse to compile it, which is good.

### Contradictions in the design docs (with evidence)
| # | Where | Problem | Fix in this plan |
|---|---|---|---|
| C1 | `3-Database-Design.txt:1578` "new cursor is the highest server_version returned across tables" | With a 500-row limit per table, rows can be skipped. Example: sets has versions 1–2000; one workout at v1990 moves the cursor past sets 501–1989, and they are never sent. | The cursor is bounded by the lowest "full page" (step 3). |
| C2 | Same page, pull runs as 5 separate queries | A push that commits between two of the queries can move the cursor past a row the first query didn't see. | All 5 queries run in one `REPEATABLE READ` read-only transaction. |
| C3 | `:779` `change_id uuid primary key` | One global key: another user's push could "pre-apply" your change id. | Primary key is `(user_id, change_id)`. |
| C4 | `:1565` upsert guards the row's `user_id` only | A set can point at **another user's** `workout_exercise_id` (the foreign key only checks that it exists): an IDOR via the parent. | Check that the parent row belongs to the caller. |
| C5 | `:788` "purged after 90 days" | The only time column is `updated_at`, which is the phone's clock. | Add `synced_at` (server clock, set by the trigger). |
| C6 | `:618` / openapi `Workout.source` enum | `exercise` is missing. | Add it on the server (Q1). |
| C7 | `SessionStore.kt:262-266`, `AuthStore.kt:53` | "No outbox yet" and "guest workouts stay on this phone". Both become wrong, and they become a data leak once sync exists (next row). | Ownership on the phone (step 4/6). |

**Most important finding:** without an owner, the first signed-in uid uploads whatever is in the local database. Today, sign-out keeps A's workouts. If B then signs in, or the new guest after "Get started", A's workouts would be pushed into B's account. M06 must not ship without the phone-side owner check.

## 3. Approach

**Who owns the local data**
| Option | How | Cost | Risk / what the user gets |
|---|---|---|---|
| **A. One owner per local database (recommended)** | `sync_state.owner_uid`. Sync only runs when owner = signed-in uid, or when a local guest is adopted. Sign-out removes the data once it is backed up. | Small: 1 table + 1 pure rule | Simple and auditable. One person's data on the phone at a time, which is what a personal phone needs. |
| B. `user_id` on every local row | Every query filters by uid | 5-table rebuild + every query in M05 changes | A forgotten filter leaks data; this is the exact bug class CLAUDE.md warns about. |

**Guest data → existing account ("Add to account")**
| Option | How | Cost | Risk |
|---|---|---|---|
| **A. Copy on the phone with new ids (recommended)** | One transaction gives every local row a new UUIDv7 (links between rows are re-mapped), adds an outbox row for each, and sets owner = new uid | Shared code only | The guest's old server copy stays behind (see Gaps G3). |
| B. Server `POST /v1/sync/adopt` with the guest's ID token | The server moves rows from guest uid to account uid | New endpoint that accepts a token for another uid | Security-sensitive; the guest token is lost after the switch in Firebase. |

**Pull cursor:** fetch `limit+1` rows from each table.
- If any table returns more than `limit`, set `upper` = the smallest "limit-th version" among those full tables, drop all rows above `upper`, and return `cursor = upper` with `hasMore = true`.
- Otherwise `cursor` = the highest version returned, or `since` if nothing came back.
- The alternative (one UNION ALL stream across tables) is harder to read in Exposed and gives no real gain.

**Q1 `source='exercise'`:** add it to the server CHECK. V009 creates the table anyway, so it costs nothing. Mapping it to `empty` would lose information on phone B.

**Q2 singular vs plural names:** one mapping layer, no renames. The shared `SyncEntity` enum holds `wire` (`workout`, `workout_exercise`, `set`, `personal_record`, `user_exercise_setting`, as in the openapi), `localTable` (`workout_set`, …), and its parent-first `level`. The server maps `wire` → `training.<plural>`.

**Q3 (sign-out / NeedsSignIn / guest / another user):** this plan builds the mechanism. The product choices are D1–D3 in section 7.

## 4. API contract (shared DTOs in `shared/.../model/sync/`, step 1; both lanes code against this)

**`POST /v1/sync/push`** (auth required)
```json
{ "changes": [
  { "changeId": "0193f0aa-0000-7000-8000-000000000001", "entity": "workout",
    "record": { "id": "0193…w1", "startedAt": "2026-11-24T10:02:11.123Z", "endedAt": "2026-11-24T10:40:00.000Z",
                "source": "exercise", "programId": null, "title": null, "notes": null, "caloriesEst": 212,
                "updatedAt": "2026-11-24T10:40:00.000Z", "deleted": false } },
  { "changeId": "…02", "entity": "workout_exercise",
    "record": { "id": "…e1", "workoutId": "…w1", "exerciseId": "…x1", "position": 0, "notes": null,
                "updatedAt": "…", "deleted": false } },
  { "changeId": "…03", "entity": "set",
    "record": { "id": "…s1", "workoutExerciseId": "…e1", "position": 0, "kind": "working", "reps": 12,
                "weightKg": 60.0, "durationSeconds": null, "distanceM": null, "completedAt": "…", "isPr": false,
                "updatedAt": "…", "deleted": false } },
  { "changeId": "…04", "entity": "personal_record",
    "record": { "id": "…p1", "exerciseId": "…x1", "kind": "e1rm", "value": 84.0, "setId": "…s1",
                "achievedAt": "…", "updatedAt": "…", "deleted": false } },
  { "changeId": "…05", "entity": "user_exercise_setting",
    "record": { "id": "…u1", "exerciseId": "…x1", "restSeconds": 120, "repMin": null, "repMax": null,
                "incrementKg": null, "updatedAt": "…", "deleted": false } } ] }
```
**200:** `{ "applied": ["…01"], "skipped": ["…02"], "rejected": [{ "changeId": "…03", "code": "not_found", "message": "Parent not found" }] }`
- Every changeId appears in exactly one of the three lists.
- The phone deletes all three kinds from the outbox.

**Whole-request errors:**
- 400 `validation_failed`: empty `changes`, duplicate `changeId` in one batch, unknown `entity`, bad JSON.
- 401; 403 (blocked); 404 `not_found` (no users row yet, "call POST /v1/me first").
- 413 `payload_too_large`: more than 500 changes, or more than 1 MB.
- 429 with `Retry-After`.

**Rejected per change:**
- `not_found`: the row or its parent belongs to another user, or the parent doesn't exist.
- `validation_failed`: a range or enum is wrong, or `exerciseId` is not in the catalog.
- An unknown `programId` is **not** rejected: it is stored as null, so a workout is never lost.

**Validation (same limits as the CHECKs):**
- `title` ≤ 80, `notes` ≤ 2000 (workout) / 500 (exercise).
- reps 0–1000, weightKg 0–9999.99, duration ≥ 0, `restSeconds` 0–1800, `position` 0–32767.
- Timestamps between 1970 and 2100.
- `endedAt ≥ startedAt` is **not** enforced: the phone clock may jump.

**`GET /v1/sync/pull?since=<long ≥0>&limit=<1..1000, default 500 per table>`**
```json
{ "cursor": 10512, "hasMore": false, "fullResyncRequired": false,
  "workouts":            [{ "id": "…", "startedAt": "…", "endedAt": null, "source": "program", "programId": "…", "title": "Pull",
                            "notes": null, "caloriesEst": null, "updatedAt": "…", "deleted": false, "serverVersion": 10450 }],
  "workoutExercises":    [{ "id": "…", "workoutId": "…", "exerciseId": "…", "exerciseName": "Barbell Bench Press - Medium Grip",
                            "position": 0, "notes": null, "updatedAt": "…", "deleted": false, "serverVersion": 10451 }],
  "sets": [ … + "serverVersion" ], "personalRecords": [ … ], "userExerciseSettings": [ … ] }
```
- `exerciseName` is read-only. It comes from a join with `catalog.exercises.name` and is ignored on push. It fills the phone's `exercise_name` even when phone B's catalog lacks the exercise.
- `since=0` leaves tombstones out.
- `fullResyncRequired: true` (arrays empty, `cursor: 0`) is returned when:
  - `0 < since < sync.purge_state.min_valid_version` (tombstones were purged), **or**
  - `since > ` the last value of `server_version_seq` (database reset or another environment).
- 400 if `since` or `limit` is out of range.

**Contract deltas to record** (in the plan and journal; the openapi file is not edited): `source` gains `exercise`; `exerciseName` on pull; rejected codes as above; `limit` is per table.

## 5. Database schema

**V009 `server/migrations/src/main/resources/db/migration/V009__training_sync.sql`**
- `CREATE SCHEMA training; CREATE SCHEMA sync; CREATE SEQUENCE sync.server_version_seq;`
- `sync.stamp_server_version()`, a BEFORE INSERT OR UPDATE trigger: `new.server_version := nextval(…); new.synced_at := now();`
- The 5 tables follow the design doc's `training.*` columns, plus `synced_at timestamptz NOT NULL DEFAULT now()` and `created_at`:
  - `workouts.source` CHECK has 7 values, including `exercise`; plus CHECKs on title/notes length.
  - `user_exercise_settings` has `UNIQUE (user_id, exercise_id)`.
  - Every `user_id` references `identity.users ON DELETE CASCADE`.
  - The indexes from the design doc, plus `(user_id, synced_at) WHERE deleted` for the purge.
- `sync.applied_changes(user_id text FK cascade, change_id uuid, created_at timestamptz default now(), PRIMARY KEY (user_id, change_id))` + an index on `created_at`.
- `sync.purge_state(id smallint PK CHECK (id=1), min_valid_version bigint NOT NULL DEFAULT 0, created_at, updated_at)`, seeded with one row.
- `sync.purge(tombstone_days int DEFAULT 90, applied_days int DEFAULT 30)` deletes old tombstones and applied_changes, raising `min_valid_version` to the highest purged version first. Scheduling it is an M19 item (Cloud Scheduler → worker).
- **Grants:**
  - `app_api`: USAGE on both schemas; SELECT/INSERT/UPDATE on `training.*` (**no DELETE**: tombstones only); SELECT/INSERT on `applied_changes`; SELECT on `purge_state`; USAGE+SELECT on the sequence. The trigger runs with the caller's rights, so `nextval` needs USAGE.
  - `app_worker`: SELECT/DELETE plus EXECUTE on purge.
  - `app_privacy`: SELECT/DELETE.
  - `app_readonly`: nothing (personal data).
  - Plus `ALTER DEFAULT PRIVILEGES` like V006/V008.

**Phone `shared/src/commonMain/sqldelight/migrations/3.sqm` (v3→v4)**
- Rebuild `workout` with the 7-value `source` CHECK: `CREATE TABLE workout_new …; INSERT … SELECT *; DROP; ALTER TABLE workout_new RENAME TO workout;` (RENAME TABLE is fine on API 26), then recreate `ix_workout_state`. This lets imported/companion workouts arrive later without failing the CHECK.
- `CREATE TABLE sync_state (id INTEGER PK CHECK (id = 1), owner_uid TEXT, legacy_unowned INTEGER AS Boolean NOT NULL DEFAULT 0, cursor INTEGER NOT NULL DEFAULT 0, last_success_at INTEGER);`
  - Seed it with `legacy_unowned = 1` when M05 data exists. The first signed-in uid adopts it once; this only affects dev devices because nothing has launched yet.
- `CREATE INDEX ix_outbox_row ON outbox(table_name, row_id);`
- The same CREATEs go in `Workout.sq` and a new `Sync.sq`, because `verifyMigrations` checks they match.
- `activeWorkout` becomes `… WHERE id = (SELECT workout_id FROM active_session WHERE id = 1) AND ended_at IS NULL AND deleted = 0`. A workout still open on phone A then never becomes phone B's open session.
- Applying pulled rows uses **UPDATE, then INSERT OR IGNORE** (no UPSERT on API 26). `INSERT OR REPLACE` would wipe the phone-only `workout_exercise` columns, and for settings it would silently delete a row through the UNIQUE constraint.

## 6. Conflict rules
1. **Server: last write wins in the order the server receives changes**, for the whole row (design doc). Each change goes through these checks, under the user's advisory lock and a savepoint:
   - (a) `INSERT INTO applied_changes … ON CONFLICT DO NOTHING RETURNING`; no row back → `skipped`.
   - (b) `SELECT user_id, deleted FROM t WHERE id = ? FOR UPDATE`; another user's row → `rejected not_found`.
   - (c) the parent row (and `personal_records.set_id`) must belong to the caller.
   - (d) **delete wins**: if the existing row has `deleted = true`, nothing changes and the change counts as `applied` (ids are never reused; Discard is final).
   - (e) otherwise insert or update; the trigger stamps the version.
   - If an SQL error happens in one change, its savepoint is rolled back and only that change is `rejected validation_failed`, so one bad change can't block the outbox.
2. **Settings:** the server upserts by `(user_id, exercise_id)` and keeps the first id. When a pulled setting has the same exercise but a different id, the phone re-keys its row to the server id.
3. **PRs** are append-only. Duplicates across devices are allowed; screens read the newest per kind.
4. **Phone pull:** a pulled row whose id still has an outbox entry is skipped; the local unsynced edit wins and is pushed next time. The check and the write happen in the same SQLite transaction. The cursor is saved in that same transaction.
5. **Push before pull, always.** The engine runs one sync at a time (Mutex). If a nudge arrives while a sync is running, it runs once more afterwards.
6. **Clocks:** the phone's `updated_at` is informational only. Order comes from `server_version` (server). Purge uses `synced_at` (server clock). A wrong phone clock only affects how that user's own dates display.
7. **Full resync:** push first, then delete local synced rows that have no outbox entry and are not the active workout, set cursor to 0, and pull.

## 7. Sync triggers
| Trigger | Shared (`SyncScheduler`) | Android | iOS |
|---|---|---|---|
| Session ready | `afterSync(uid)` hook → run now | n/a | n/a |
| App opened / comes to front | `onForeground()` → run now | `ProcessLifecycleOwner` ON_START in `YeahBuddyApp` | `scenePhase == .active` in `RootView` |
| After a change | outbox count goes up → wait 5 s quiet, then run | + one-time unique work `sync` (CONNECTED, 10 s delay, REPLACE) so it survives the app being killed | in-app only |
| After a workout | `WorkoutRepository.finish()` → `requestSync(immediate)` | expedited one-time work | `beginBackgroundTask` (~30 s) |
| Back online with pending outbox | `Connectivity.online` flow off → on | `ConnectivityManager` callback + the WorkManager constraint | `NWPathMonitor` |
| Background, now and then | n/a | `PeriodicWork` 12 h, CONNECTED + battery not low | `BGAppRefreshTask` `app.yeahbuddy.sync`, earliest 4 h, re-scheduled on every run and when the app goes to background |
| Failure | backoff 30 s → 15 min; respect 429 `Retry-After`; on 413 halve the batch | `Result.retry()` | task completes with `success: false` |

Sync only runs when there is a server-known uid, the owner check passes, and the platform is online. Sync calls get a 30 s timeout (other calls keep 10 s).

## 8. Edge cases (★ = not in the brief)
| Case | What should happen | Covered by |
|---|---|---|
| Duplicate push (lost response, retry) | Change comes back in `skipped`; the phone drops it | 3 (IT), 5 |
| Same push sent twice at once (WorkManager + in-app) ★ | Phone Mutex; server advisory lock + `applied_changes` | 3, 5 |
| Conflicting edits from two phones | Last received wins; pending local edit wins until pushed | 3, 5 |
| Delete on A, stale edit from B ★ | Delete wins; B receives the tombstone | 3 |
| Child pushed before parent / parent rejected ★ | Client sends parents first (level sort); a missing parent → `not_found` | 3, 5 |
| Coalescing: 30 edits to one set ★ | One change per row (newest data, newest changeId); delete only the outbox ids that were sent | 5 |
| Edit made during a push ★ | New outbox row survives; pushed next time | 5 |
| >500 changes or >1 MB (long notes) ★ | Batch ≤ 500 and ≤ ~256 KB; 413 → halve | 5 |
| Phone B has an older catalog (exercise missing) ★ | `exerciseName` from pull | 3, 5 |
| Server CHECK rejects a pulled row on the phone (`import` source) ★ | 3.sqm widens the CHECK; unknown enum → skip row + crash breadcrumb (no payload) | 4, 5 |
| A's open workout shows on B ★ | `activeWorkout` is scoped to `active_session` | 4 |
| Two phones create a setting for the same exercise ★ | Server upserts by exercise; phone re-keys | 3, 5 |
| Pull concurrent with push / cursor skipping ★ | Bounded cursor + snapshot read (C1/C2) | 3 |
| Database reset / cursor ahead of server ★ | `fullResyncRequired` | 3, 5 |
| Offline > 90 days | `fullResyncRequired` → full resync keeps unsynced rows | 3, 5 |
| Retry of an already-applied push after 30+ days | Applied again (LWW). Very rare; accepted | Risks |
| Sign-out with unsynced data | D1 dialog | 6, 7, 8 |
| NeedsSignIn, same uid signs back in | Data and outbox kept, push resumes | 6 |
| Different uid signs in with A's data ★ | Never pushed as B; D3 | 6 |
| Local guest (no uid) logged offline, then guest created | Adopted (`onGuestCreated`) | 6 |
| Guest → existing account | D2 ask: copy with new ids / delete | 6, 7, 8 |
| Guest links (same uid) | Nothing to do | 6 |
| M05 phone upgraded with data ★ | `legacy_unowned` adopted once | 4, 6 |
| Account blocked/deleting during sync ★ | 403/401: stop; the session flow takes over | 5 |
| No users row yet (404) ★ | Wait for `afterSync` | 5, 6 |
| Older app ↔ newer server ★ | `ignoreUnknownKeys` (`ApiClient.kt:70`); 404 on old server → back off | 5 |
| 60/min rate limit on a large first download ★ | 2,500 rows per page; obey 429 | 5 |
| Pull during an active workout | Rows apply; the open session is untouched | 4, 5 |
| Process killed mid-pull ★ | Cursor saved in the same transaction → resume safely | 5 |
| Sign-out during an active workout ★ | D1 dialog mentions it; wipe clears `active_session` | 6 |

## 9. Security
| Issue | Severity | Fix / proof |
|---|---|---|
| Phone pushes one user's data into another account (C7) | **High** | `SyncOwnership.canSync(owner, legacy, uid, isGuest)`, a pure function; tests + mutation check |
| Row IDOR (writing another user's row) | High | Ownership SELECT FOR UPDATE → `not_found`; IT + mutation |
| Parent IDOR (C4) | High | Parent + `setId` owner check; IT + mutation |
| Reading another user's data | High | Pull always `WHERE user_id = call.user.uid`; uid only from the token. IT with 2 users |
| Replay / duplicate | Med | `(user_id, change_id)` primary key (C3); IT + mutation (remove the check → duplicate test fails) |
| Lost updates / out-of-order versions | Med | `pg_advisory_xact_lock(1, hashtext(uid))` first in the push transaction. IT: T1 holds the lock, T2 is shown blocked in `pg_locks`; mutation |
| Batch / body abuse | Med | 500 changes, 1 MB, per-field limits, 60/min rate limit; per-change savepoint |
| Delete through the API | Med | `app_api` has no DELETE on `training.*`; grant IT + mutation |
| Free-text notes reaching logs | Low | Log only counts, codes and entity names, never records; `logServerErrorDetail=false` already set |
| SQL injection | Low | Exposed parameters; `since`/`limit` parsed as Long/Int |
| Health data | Low | Workout logs are not gated on `health_ai` (D4); body stats are not synced here |
| Client trust | n/a | `serverVersion`/`exerciseName` from the client are ignored; `user_id` comes from the token |

## 10. Gaps and improvements
- **G1.** The 3 checklist rows "Next free migration training + sync…", "push/pull" and "Tombstones, advisory lock" are all covered by steps 2–3. "Decide NeedsSignIn" is covered by D3 plus step 6.
- **G2.** Stale copy: the `SessionStore.kt` comment and the `AuthStore.kt:53` switch-prompt copy must change (step 6/7).
- **G3.** Server copies of a guest's data stay behind after "Add to account" or "Delete" (old guest uid). → M17 item: purge anonymous users inactive for 30+ days.
- **G4.** The purge job is not scheduled until M19 (function only, with an IT). Add to M19 › Cloud setup.
- **G5.** PRs computed on a phone that hasn't pulled can be "false PRs". Accepted, and documented for M07.
- **G6.** A "Backed up" or "Last synced" line in Profile → Account is cheap and helps D1. Recommended (copy is in D1).
- **G7.** `e2e.sh` starts the API before building, which crashes shared rebuilds (handover §4). Fix it in step 9 since the sync flows need the API.
- **G8.** Add the sync success rate to the M18 analytics list (System Design "Sync success rate").

## 11. Decisions the owner must make first (one batch, recommended answer first)
- **D1 Sign-out.** **(Rec)** First try to back up.
  - If everything is backed up → remove workouts from this phone (they come back when you sign in).
  - If not → dialog "**2 workouts aren't backed up yet.** Signing out deletes them from this phone." with [Try backup again] [Sign out and delete] [Cancel].
  - Alternative: keep everything on the phone, owned by A and hidden until A returns. More complex, and less private on a shared phone.
- **D2 Guest signs into an existing account** (switch prompt or "I have an account"). **(Rec)** Ask "**Add 3 workouts from this phone to name@email?**" with [Add to account] [Delete from this phone]. The switch-prompt copy changes to "…Switch to it? You can add this phone's workouts next."
  - Alternative: always delete. Simpler, but it contradicts System Design ("asks before uploading").
- **D3 NeedsSignIn (account deleted, disabled or revoked).** **(Rec)** Keep data and outbox for the same account signing back in.
  - Another account signs in, or the user taps "Start over": if A's data is all backed up, replace it silently. Otherwise show "**2 workouts from a@x.com aren't backed up.**" with [Sign in as a@x.com] [Delete them and continue].
- **D4 (legal)** **(Rec)** Workout logs (incl. notes and calories) count as normal personal data, not "health data": no `health_ai` gate on sync; covered by M17 export and delete.
  - Alternative: gate notes only.
- **D5 Done-when demo on one Mac.** **(Rec)** Automated: one emulator, where "phone B" is the same app after Maestro `clearState` (≈ +1–2 min per run, no extra RAM). Plus one manual run of Android A → iOS simulator B as cross-platform proof (≈ 5 min iOS build, recorded).
  - Alternative: two Android emulators. A second AVD takes ~6 GB disk and ~4 GB RAM, counts as a heavy build, and Maestro needs one run per device.

## 12. Plan
Lanes:
- **C** = contract
- **SV** = server: `server/**`, `settings.gradle.kts`
- **SH** = shared: `shared/**`
- **AN** = Android: `androidApp/**`, `gradle/libs.versions.toml`
- **IO** = iOS: `iosApp/**`
- **QA** = `e2e/**`, `scripts/e2e.sh`

Steps 1, 2 and 4 can start together. At most 3 heavy builds run at once: server IT + shared jvmTest + one app build.

| # | Lane | Files | Tests (written with the code) | Done when | Depends on |
|---|---|---|---|---|---|
| 1 | C | `shared/src/commonMain/kotlin/app/yeahbuddy/model/sync/{SyncEntity.kt,SyncDtos.kt}` (PushRequest, SyncChange with `record: JsonObject` + `decodeRecord()`, 5 record DTOs, PushResult, PullResult) | `commonTest/.../model/sync/SyncDtosTest.kt`: section 4 JSON round-trips; nulls written explicitly; unknown keys ignored; `entity` ↔ local table names | `./gradlew :shared:jvmTest` | none (land first, ~1 h) |
| 2 | SV | `V009__training_sync.sql` | `server/core/src/test/.../db/TrainingSyncMigrationsIT.kt`: trigger stamps a rising version + `synced_at` on insert/update; `app_api` DELETE denied (mutation); cascade on user delete; `sync.purge` raises the watermark; `source='exercise'` accepted | `:server:core:test` green | none |
| 3 | SV | `server/modules/training/{build.gradle.kts,SyncTables.kt,SyncValidation.kt,SyncRepository.kt,SyncService.kt,SyncRoutes.kt}`, `settings.gradle.kts`, `server/api/build.gradle.kts`, `server/api/.../Application.kt` | `SyncValidationTest` (ranges/enums); `server/api/src/test/.../SyncApiIT.kt`: duplicate push, conflicting edits, delete wins, row IDOR, parent IDOR, 501 → 413, empty → 400, per-change savepoint, 404 no user, 403 blocked, settings by exercise, pull bounded cursor (C1 case), snapshot (C2), since=0 without tombstones, `fullResyncRequired` both ways, `exerciseName`; `SyncConcurrencyIT` (advisory lock). Mutation checks: owner check, parent check, applied_changes, lock | `:server:api:test` green | 1, 2 |
| 4 | SH | `migrations/3.sqm`, `db/Sync.sq` (sync_state, apply UPDATE + INSERT OR IGNORE per table, pending ids, wipe), `Workout.sq` (rebuilt CHECK, `activeWorkout`), `Training.sq` (outbox index) | `jvmTest/db/SyncMigrationTest.kt`: v3 → v4 equals a fresh install; M05 rows kept; `legacy_unowned` set only when data exists; `WorkoutQueriesTest`: pulled open workout is not active | `:shared:jvmTest` + `verifyMigrations` | none |
| 5 | SH | `shared/.../sync/{SyncOwnership.kt,OutboxBatcher.kt,SyncMapper.kt,SyncLocalStore.kt,SyncEngine.kt,SyncOutcome.kt}`, `network/ApiClient.kt` (`syncPush`, `syncPull`, 30 s timeout) | `SyncOwnershipTest` (mutation); `OutboxBatcherTest` (coalesce, parent-first, 500 / bytes cap, halve on 413); `SyncMapperTest` (ms ↔ ISO, kg 2 dp, unknown enum); `SyncEngineTest` (MockEngine + in-memory DB): push → drop applied/skipped/rejected; pending rows skipped on pull; cursor saved in the same transaction; hasMore loop; full resync keeps unsynced + active; setting re-key; 401/403/404/429 stop or back off; single-flight | `:shared:allTests` | 1, 4 |
| 6 | SH | `sync/{SyncScheduler.kt,SyncSessionHook.kt,LocalDataOwner.kt}` (ownership conflict state + `addToAccount()` id-remap / `deleteLocal()`), `platform/{BackgroundSync.kt,Connectivity.kt}` (interfaces + no-ops), `session/SessionStore.kt` (`signOutCheck()` → unsynced count; wipe after a backed-up sign-out; NeedsSignIn keeps; start-over rule; comment fixed), `workout/WorkoutRepository.kt` (`finish` → `requestSync`), `di/SharedModule.kt`, `iosMain/.../di/IosKoin.kt`, `testing/TestIds.kt` | `SyncSchedulerTest` (virtual time: 5 s debounce, foreground, online edge, finish = immediate); `SessionStoreTest` (sign-out wipe vs dialog; NeedsSignIn keep; other uid → conflict, no push); `LocalDataOwnerTest` (remap keeps every parent/child/PR link, new ids, outbox for all rows, owner set) | `:shared:allTests`. **Publish the interface signatures + TestIds first** so 7/8 can start | 5 |
| 7 | AN | `libs.versions.toml` (+`work-runtime-ktx`, `work-testing`), `androidApp/build.gradle.kts`, `androidApp/.../sync/{SyncWorker.kt,AndroidBackgroundSync.kt,AndroidConnectivity.kt}`, `YeahBuddyApp.kt` (Koin, ON_START, periodic enqueue), profile sign-out dialog, root ownership sheet, switch-prompt copy, `src/dev/.../TestSetupActivity.kt` (`email=&password=` → emulator account) | `SyncWorkerTest` (work-testing: success / retry / unknown owner → success, no push); ViewModel tests for the dialog/sheet; Robolectric TalkBack labels | `./gradlew :androidApp:lintDevDebug :androidApp:testDevDebugUnitTest :androidApp:assembleDevDebug` | 6 |
| 8 | IO | `iosApp/project.yml` (`BGTaskSchedulerPermittedIdentifiers: [app.yeahbuddy.sync]`, `UIBackgroundModes: [fetch]`), `iosApp/iosApp/Sync/{IosBackgroundSync.swift,IosConnectivity.swift}`, App entry (register before launch ends), `Root/RootView.swift` (`.background` → `beginBackgroundTask` + schedule), sign-out dialog, ownership sheet (same ids/copy as Android) | iosAppTests: scheduler request built; dialog model states | `xcodegen generate` + iOS build/test commands from CLAUDE.md | 6 (+ copy/ids from 7) |
| 9 | QA | `e2e/mobile/flows/sync_two_devices.yaml`, `sync_sign_out_backup.yaml`, `e2e/mobile/scripts/assert-sync.sh` (psql count of the uid's training rows, with retry), `scripts/e2e.sh` (build before API, G7) | Flow 1 (Done-when): email account → airplane on → 60×12×3 → finish → airplane off → `assert-sync.sh` → `clearState` → sign in → exercise detail "Last time 60 × 12" → session suggests 62.5. Flow 2: unsynced sign-out dialog → Cancel → online → sign out (wipe) → sign in → data back. Android, dark | Both green + recording in `~/Desktop/QA-findings/M06/`; manual Android→iOS run recorded (D5) | 3, 7 |
| 10 | all | `docs/plans/M06-sync.md`, `docs/status/M06-sync.md` (via status.py), `docs/learn/BUILD-JOURNAL.md`, `docs/learn/` topic guides + `handbook.html`, M17/M19 items (G3/G4), contract deltas | n/a | Full gate once + `--regression`; review + `/security-review` | 1–9 |

## 13. Verification
- **Gates:** `:shared:allTests`; `:server:api:test` and `:server:core:test` with Docker on; Android lint/test/assembleDevDebug; iOS xcodegen + build + test; `./scripts/lint.sh`.
- **Mutation checks** (break once, confirm a test fails, restore):
  - server: owner check, parent check, `applied_changes` skip, advisory lock, `app_api` DELETE grant
  - phone: `SyncOwnership` guard, pending-row skip on pull
- **E2E:** yes (user-visible). Android dark, 2 flows plus the Done-when recording. The full `--regression` runs once before merge; `workout_offline_progression` must still pass after the `activeWorkout` change.

## 14. Risks
- **`activeWorkout` change** could break M05 resume after process death, because the row in `active_session` must exist. It does: it's created in `startLocked`. The M05 flow is the guard.
- **Table rebuild in 3.sqm vs `verifyMigrations`:** if the schema compare complains about the renamed table, fall back to creating the table with the final name via temp-copy-back.
- **UPSERT** is not available on Android 26–29: JVM tests run a newer SQLite and won't catch it, so keep the 3.18 dialect.
- **Sequence USAGE grant** is missing → every push fails as `app_api`. ITs must run as `app_api`, not the superuser.
- **Rules in force:** never edit V001–V008 or the openapi file; tombstones only on synced tables; no health data in logs; local-only (Firebase emulator); max 3 heavy builds; stop the API before shared rebuilds.

## 15. Out of scope
Purge scheduling (M19), the idempotency `complete/release` fix (M08/M09), history and Today UI (M07), an endpoint for moving guest data on the server, real-time sync, iOS E2E (M19), field-level merge, anonymous-account cleanup (M17).

## 16. How it works — learn this

**Simple.** Think of the phone's database as your notebook and the server as a photocopy in a safe.
```
log set → WorkoutRepository → SQLite row + outbox note ("set 42 changed")
            ↓ (5 s later / online / app open / finish / WorkManager)
SyncEngine: PUSH outbox → POST /v1/sync/push → Ktor → Postgres (lock user, skip seen changeIds, check owner, upsert → trigger stamps version 10451)
            then PULL → GET /v1/sync/pull?since=10450 → rows with version > 10450 → SQLite; save cursor
phone B: sign in → pull since=0 → same rows → "Last time 60 × 12"
```
- The **outbox** is like a Room table you feed a WorkManager job from: "things not yet uploaded".
- The **cursor** is like a RecyclerView paging key: "I've seen up to version 10450".
- A **tombstone** is a row marked `deleted = 1` instead of removed, so the other phone learns about the deletion.

**Technical.**
- Shared `SyncEngine` (Repository-level, Koin single) uses `ApiClient.syncPush/syncPull` (Retrofit-like Ktor client) and `Sync.sq` queries.
- `SyncScheduler` merges the triggers into one stream with a debounce, like `Flow.debounce` in a ViewModel.
- Android `SyncWorker` (CoroutineWorker) and iOS `BGAppRefreshTask` both call the same shared `sync()`.
- On the server, `SyncRoutes` → `SyncService` → `SyncRepository` (Exposed) does everything inside one transaction:
  - `pg_advisory_xact_lock`: a lock on a *number* (the user's hash) rather than a table row; it is released at commit.
  - A **sequence + trigger** hands each written row a globally rising `server_version`.
  - `applied_changes` makes a retried push harmless (**idempotent**: doing it twice equals doing it once).
- The plan is shaped around three cross-checks the design doc lacked: per-user lock + snapshot read + bounded cursor, so no row is ever skipped; owner checks on both row and parent; and an owner on the phone so one person's data never leaves under another person's account.

**Takeaways**
1. Push before pull, and save the cursor in the same transaction as the rows.
2. Ownership is checked twice: on the phone (whose data is this?) and on the server (is this your row and your parent?).
3. Versions come from the server, never from phone clocks.

## 17. Efficiency
This planning run read about 40 files plus design-text sections. Your notification shows the exact token count; my rough estimate is about 150–250k tokens, ≈ $1–1.40 at the Opus 5.5 blended rate of $5.60/MTok. The most reading went into tracing session/ownership through `SessionStore`, `ProfileRepository` and `AuthStore`, and into the design text's sync pages. Next time, give the brief the `docs/text` line ranges for sync (`3-Database-Design.txt:600-790, 1533-1580`; `4-API-Design.txt:820-865`) and say "phone DB has no owner column" up front; that would save about a third of the reading.

Key files: `<repo>/.claude/worktrees/m06/shared/src/commonMain/kotlin/app/yeahbuddy/session/SessionStore.kt`, `<repo>/.claude/worktrees/m06/shared/src/commonMain/kotlin/app/yeahbuddy/workout/WorkoutRepository.kt`, `<repo>/.claude/worktrees/m06/shared/src/commonMain/sqldelight/app/yeahbuddy/db/{Workout,Training}.sq`, `<repo>/.claude/worktrees/m06/shared/src/commonMain/kotlin/app/yeahbuddy/auth/AuthStore.kt`, `<repo>/.claude/worktrees/m06/server/core/src/main/kotlin/app/yeahbuddy/server/core/http/Idempotency.kt`, `<repo>/.claude/worktrees/m06/docs/text/3-Database-Design.txt`.