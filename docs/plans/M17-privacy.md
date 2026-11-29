# M17 — Privacy & data rights: plan

**Worktree:** `<repo>/.claude/worktrees/m17` (branch `m17/privacy`, made from `m11/memory`). **Profile:** `.claude/orchestrate.local.md` (read). **Ticket:** `docs/status/M17-privacy.md` + `docs/MILESTONES.md` › M17. **Migrations:** V016+ (V015 is taken by coach styles). **Phone migration:** none needed.

### Checklist item → plan step

| Status-file item | What it asks | Step | Difference (flagged) |
|---|---|---|---|
| `POST /v1/me/export`, `DELETE /v1/me`, data_requests | export + delete endpoints, the requests table | S1, S2 | **`DELETE /v1/me` and the `data_requests` table already exist (M02)**. This milestone adds export, `GET /v1/me/data-requests` and a file download. There is no email (M15) and no Cloud Storage yet, so the export is **downloaded in the app**, not emailed (C6). |
| `privacy` job: 30-day hard delete, anonymise append-only rows | | S3b | `billing`/`credits` ledgers don't exist yet (M08 is deferred). Only `ai.ai_calls` is anonymised. M08 has to register its tables (C9). |
| Retention cleanup job | | S3c | Chat 12 months (Q6), exports 7 days, idempotency keys 24 h. Tombstone purge and `ai_calls` 13 months stay in M19 (handover). |
| (M06) Purge inactive guests | training rows, `applied_changes`, the user | S3c + S5 | A guest who comes back after being purged has to upload again (S5). The Firebase anonymous user is kept (§3c). |
| Withdraw `health_ai` deletes health data and blocks the companion | | S2 (tests + status gate) | **Already built in M04 and M11** (C8). M17 proves it with tests and closes the "deleting user" hole (C2). |
| Android: Privacy & data screen (export, delete, toggles) | | S5, S6 | 4 toggles vs 2 in the design (C5, Q1). |
| iOS: same | | S7 | Unit tests + build + one launch. No iOS E2E (speed rule). |
| Web: working delete-account page | | S8 | Email confirmation is impossible before M15 (C7, Q4). |
| (M10/M11 Q19) Reset companion | | S4 | Not in the status file. It was carried over from M11. It needs coach styles merged first (Q3). |
| (M04 handover) A 403 on a queued consent never recovers | | S5 | Fixed while we touch consents. |

## 1. Goal
From Profile → Privacy & data, a user can download all their data as a JSON file, change their consents, and delete their account. After the 30-day job runs, no personal data is left anywhere in our database or in Firebase.

## 2. What exists today
- **Delete request:** `server/modules/identity/.../IdentityRoutes.kt:37-47` → `IdentityService.kt:125`. It sets status `deleting`, adds a `data_requests` row due in 30 days (`IdentityRepository.kt:253-281`) and revokes Firebase sessions (`core/auth/SessionRevoker.kt`). It is idempotent and checks revocation. Identity routes answer 401 for `deleting` (`IdentityService.kt:188-195`). Sync checks status too (`SyncService.kt`).
- **Table:** `identity.data_requests` (V003:72-83: kind, status queued/running/done/failed, `file_path`, `due_at`). The shared `DataRequestDto` exists. `ApiClient.deleteMe` exists (`shared/.../network/ApiClient.kt:127`), but **no screen calls it**.
- **Roles:** `app_privacy` has SELECT and DELETE on identity, memory, companion, training and sync (V002:30,36; V008:51,56; V012:151; V009:214-230) and `UPDATE(user_id)` on `ai_calls` (V011:109). The `ai_calls` trigger allows only a `user_id` change, and only when `app.privacy_job='on'` (V011:59-71). `ops.idempotency_keys` has no FK "on purpose: the privacy job deletes these" (V004:4). `admin.audit_log` is append-only and `admin_id` NULL means "system" (V007:42-75).
- **Every user table cascades from `identity.users`**, except `ops.idempotency_keys` and `ai.ai_calls` (no FK). `memory_events` and `forgotten` cascade (V014:37-60).
- **Withdrawal:** `IdentityRepository.recordConsents` (`:355`) locks the profile, then `wipeHealthData` (`:222`) clears body stats and calls `MemoryHealthData.erase` (`memory/MemoryHealthData.kt:23-27`), which removes all memories, markers and history (cascade) and moves the mark. The companion requires consent (`CompanionRoutes.kt:52-56`, `ContextBuilder`).
- **Worker:** a loopback-only job seam (`worker/tasks/TaskRoutes.kt`, `TaskQueue.kt`, `InProcessTaskQueue.kt`). Jobs are allowed only with `APP_ENV=local` (`WorkerWiring.kt:1-7`). It connects as `app_worker` (`worker/application.conf:17-27`). **It has no Firebase Admin and no `app_privacy` pool.**
- **Clients:** Android `ui/profile/PrivacyDetail.kt` and iOS `Profile/PrivacyDetailView.swift` have only the health switch ("Export, analytics… come with M17/M18", `PrivacyDetail.kt:3`). `SessionStore.signOut` (`:191`) wipes local data. `endSession` (`:324`) handles a 401. Consent queue: `AccountRepository.sendPendingConsents` (`:152-159`) drops items only on Ok. A 403 jams it forever (HANDOVER:55).
- **Web:** `web/delete-account.html` is static with a `mailto:` link (`:28`: "self-serve… ships in M17").
- **Guests:** `users.last_active_at` is set by `POST /v1/me` (`IdentityRepository.kt:146,166`). The phone has `resetForFullResync` (`SyncEngine.kt:198`).
- **Design:** `s-privacy` (2 toggles, "Export my data · JSON", red "Delete account" with "Removes workouts, chats and memories within 30 days. Cancel your subscription in the App Store first."). `s-companion-settings` (Reset alert: "Reset companion" / "Reset and delete memory" / Cancel). DB Design "Account deletion procedure" and System Design "Data inventory and retention".

### Contradictions found
- **C1** `DELETE /v1/me` is already done. The checklist reads as if it were new.
- **C2 (most important)** Companion, memory routes and the M11 nightly consolidation **never check `users.status`**. Only identity and sync do (grep: `deleting` appears only in identity and training files). A deleted user can keep chatting and saving memories until their ID token expires (up to 1 h). The nightly job still reads their chat and spends AI money on them. System Design says "personal data is hidden from all reads".
- **C3** The design's runbook has `app_privacy` write `admin.audit_log`, delete `ops.idempotency_keys` and mark the request done. `app_privacy` has no rights on `admin`/`ops` (V004:21-22, V007:77-80) and no UPDATE on `data_requests` (V002:36). The worker has no `app_privacy` login.
- **C4** The runbook says delete the user (which cascades `data_requests`), *then* delete Firebase and "mark the request done". That row is already gone, so a failed Firebase delete could never be retried. The plan reverses the order (§3b).
- **C5** `s-privacy` shows 2 toggles (AI health, analytics). MILESTONES lists 4 (+ ad tracking, marketing email).
- **C6** The design emails a 7-day signed GCS link. There is no M15 email and no GCS locally. The DB design's export also lists notifications and subscription tables, which don't exist yet.
- **C7** M01 decision 4 planned "Turnstile + emailed confirmation" for the web page. That needs M15.
- **C8** The withdrawal item is already implemented. "Conditions" are memories, not a table.
- **C9** The anonymise list includes `billing.subscription_events` and `credits.credit_ledger`, which don't exist (M08).

## 3. Approach

### 3a. How the export reaches the user
| Option | How | Cost | Risk | User |
|---|---|---|---|---|
| A. Sync | `POST` returns the JSON | low | breaks the 202 contract; big chats time out | instant |
| B. Worker → local folder | the worker writes a file; the API serves it | med | two processes share a disk; doesn't work on Cloud Run; files survive account deletion | same as C |
| **C. Worker → DB table `identity.export_files` (gzip), behind an `ExportStore` interface** | API queues a row → worker builds → app polls `GET /v1/me/data-requests` → `GET …/{id}/file` | med | DB grows (MBs, 7 days) | "Preparing…" → "Download". **Cascades with the account**, works across processes, and M19 swaps in GCS + a signed URL |

**Recommend C.** The `data_requests` row is the queue (an "outbox"). Locally the worker polls queued exports every 10 s (`APP_ENV=local` only). M19 replaces this with Cloud Tasks.

### 3b. Hard-delete order
| Option | Order | Problem |
|---|---|---|
| Design | DB delete → Firebase → mark done | the row has already cascaded away; a Firebase failure is lost (C4) |
| Pending table | DB delete + insert a `privacy_followups(uid)` row | keeps the uid after deletion |
| **External first** | claim the request → `firebase.deleteUser(uid)` (not-found counts as OK) → one DB transaction as `app_privacy` | none: if the DB step fails, it retries tomorrow; Firebase is already gone and status is `deleting` |

**Recommend external first**, through a list of `AccountEraser`s (Firebase now; RevenueCat and PostHog later).

### 3c. Inactive guests
Delete the server rows only (a re-checked conditional `DELETE` under the advisory lock) and **keep the Firebase anonymous user**. If we deleted it, a returning guest would land in "start over" and the ownership sheet. Instead, a returning guest gets `201` with `created: true` from `POST /v1/me` for a uid this phone synced before, and the phone **re-uploads everything** (S5).

### 3d. Blocking a deleting account (C2)
One check point, following review rule 3: `HealthAiConsent.isCurrent(tx, uid)` also requires `users.status = 'active'`. It is already called at turn start, by memory routes and writes (`MemoryStore.kt:349,378`) and by consolidation. Export and retention filter on `status` too. A `deleting` user then gets 403 `consent_required` (their phone is already signed out). Choosing a join over a new route plugin is the engineering default. **Changed after review (session 10):** every companion route except `/personas` and `/reset` now goes through `CompanionApi.requireActive(uid, withConsent)` and a deleting user gets **401 `account_deleting`** there (memory routes still answer 403 `consent_required`; sync answers 401 `unauthenticated` — follow-up).

## 4. Edge cases (★ = not in the ticket)
| Case | Expected | Covered by |
|---|---|---|
| ★ Double-tap Export, or an export already queued/running | the same request comes back (202). At most 3 per 24 h, then 429 | S2 `ExportRoutesIT` |
| ★ Export, then delete the account before it is built | the job skips it: `failed`, error `account_deleting`. The file never exists | S3a |
| ★ Close the app while "Preparing…" | reopening the screen resumes polling and shows the state (rule 8) | S5 store test, S6 E2E |
| ★ A user with no workouts, no chat, no companion | valid JSON with empty arrays | S3a |
| ★ A very large chat (12 months) | streamed gzip build, no OOM. Test with 20k messages | S3a |
| ★ File expired (> 7 days) or another user's id | 404 (not 403, so it doesn't reveal the id exists) | S2 IDOR test |
| ★ Offline Delete or Export | "You're offline…", nothing changes | S5 |
| ★ Workout in progress when deleting | finished, then all local data wiped (like signOut) | S5 |
| ★ Signing in during the 30 days | 401 `account_deleting` → Welcome + "This account is being deleted. It'll be gone by {date}." | S2, S5 |
| ★ Deleting user with a running chat turn or nightly lease | turn start and consolidation refuse (§3d). The job takes the advisory lock | S2, S3b |
| ★ Hard-delete runs twice, or two workers | `FOR UPDATE SKIP LOCKED` claim; the second run finds no user and finishes OK (idempotent) | S3b |
| ★ Firebase down during the job | request goes back to `queued` with error `eraser_failed`; nothing deleted; next run retries | S3b |
| ★ A purged guest comes back | 201 `created` → full re-upload; no data lost | S3c, S5 |
| ★ A guest becomes active again while being purged | the conditional DELETE re-checks `last_active_at` → 0 rows | S3c |
| ★ Guest deletes the account | same flow; copy says this phone's workouts go too | S5/S6 |
| ★ Chat > 12 months while a memory points to it | `source_message_id` is set to NULL; the memory stays | S3c |
| ★ Reset companion while a reply is streaming | the active turn is cancelled first; no ghost bubble | S4 |
| ★ Reset on phone A, cached chat on phone B | B's next history fetch is empty, so the cache is replaced | S4/S5 |
| ★ Queued `health_ai` grant answered 403 | that grant leaves the queue; the rest still go; state re-read | S5 |
| ★ Older app (no M17) after deletion | gets 401 → existing `endSession` | existing |
| ★ iOS ad tracking | follows ATT; the row opens iOS Settings | S7 |
| ★ Dark/light, small screen, TalkBack/VoiceOver | destructive row ≥ 48 dp; dialog Cancel is the default | S6/S7 |

### Review checklist (M10 lessons)
| # | Rule | M17 design + test |
|---|---|---|
| 1 | A block must stick | `deleting` stays out of chat, memory, nightly, export, admin views via `isCurrent` + status filters. Test: delete → chat turn 403 and nightly skips that uid |
| 2 | Gate every path to money | the nightly AI spend is gated per user at turn start by `isCurrent`. Test: deleting user, nightly run, 0 `ai_calls` |
| 3 | One consent choke point | status lives inside `HealthAiConsent.isCurrent` and nowhere else |
| 4 | App-scoped work drains | the export poller and privacy jobs join the worker's `drain()` before the DB closes. `WorkerShutdownTest` extended |
| 5 | Write path → read path | failed exports show "Export failed. Try again.", never a dead Download; superseded requests are hidden |
| 6 | Every server field has a reader | `downloadUntil` → row caption; `created` → re-upload; `account_deleting` → Welcome text |
| 7 | Escape for the destination | export is JSON-encoded by kotlinx (no HTML escaping); filenames are generated by us |
| 8 | Reopen mid-operation | polling resumes on reopen (S5 test) |
| 9 | Shared lane: iOS build + launch + Koin graph test | S5 done-when |

## 5. Security
| Issue | Severity | Fix / proof |
|---|---|---|
| IDOR on the export file | High | `WHERE user_id = caller AND id = ?`; 404 otherwise. Mutation: drop the user filter → test red |
| Hard delete hits other users | Critical | every statement binds `:uid`. The "nothing left" IT also checks a second user's rows stay. Mutation |
| Deleting user keeps writing (C2) | High | §3d + tests. Mutation: remove the status join |
| `ai_calls` anonymisation reversible | Med | `anon_id = 'deleted:' + HMAC-SHA256(uid, PRIVACY_ANON_KEY)` in Kotlin. The key is required outside local (refuse to start). Never logged |
| `app_privacy` too broad | Med | V016 grants only: `data_requests` UPDATE(status, completed_at, error); idempotency DELETE; `audit_log` INSERT. Test: `app_privacy` cannot UPDATE `ai_calls.task` |
| Export contains secrets/other users | Med | allow-list of columns: no push token, no install hash, no fingerprints. Snapshot test of the JSON keys |
| Job endpoints exposed | Med | loopback + `APP_ENV=local` (existing seam). M19 adds OIDC |
| Delete with a revoked session / stolen token | Med | `requireNotRevoked` on export, file download and delete (already on delete) |
| Logs | Med | log uid + request id only, never content or email (CLAUDE.md) |
| Web page CSRF/abuse | Med | Firebase ID token in the Authorization header (no cookies) + CORS allow-list for the site origin + App Check web (M19) |
| Sign in with Apple token revocation on deletion (App Store 5.1.1(v)) | Med | needs Apple keys → M19 item (no Apple account locally). Logged as a risk |
| Backups keep deleted data 7 days | Low | privacy policy wording (M19) |
| Rate limits | Low | export 3/24 h; existing per-user limit covers polling (1 call / 3 s) |

## 6. Gaps and improvements
- C2 status gate (S2). The admin reported-reply view still shows a deleting user's reply. The admin reports page filters `status='deleting'` (S2, small).
- Consent-queue 403 recovery (S5).
- Returning purged guest re-upload (S5).
- The `information_schema` guard test makes any **future** table with `user_id` and no cascade or eraser fail CI (S3b). This protects M08, M14 and M15.
- Docs: `docs/learn/privacy.md` + handbook section; M08 status note "register billing tables with the privacy anonymiser"; M19 notes (GCS export store, Cloud Scheduler for 4 jobs, OIDC, Apple token revoke, `sync.purge`, `ai_calls` retention).
- Out of the box: the PRD's "deletion requested/completed" emails wait for M15.

## 7. Decisions the owner must make first (recommended answer first; the plan uses it)

**ANSWERED (the owner, 2026-11-27): all recommended (a).**
1. **Toggles on Privacy & data:** **(a) 4 rows: AI use of health details · Usage analytics · Ad tracking · Marketing emails.** Analytics, ads and marketing are **off until turned on** (GDPR opt-in). They only record the choice now; M18 and M15 obey it. iOS ad tracking opens iOS Settings (ATT). · (b) the design's 2 only.
2. **Changing your mind within 30 days:** **(a) no undo; signing in shows "This account is being deleted. It'll be gone by {date}."** · (b) "Keep my account" on sign-in (restores status).
3. **Reset companion (design `s-companion-settings`):** **(a) in M17, built after coach styles merges: "Reset companion" deletes name, style, chat and cards and keeps memory; "Reset and delete memory" also clears memory** · (b) a separate follow-up after launch.
4. **Web delete page:** **(a) "Sign in to delete" with Google/Apple/email (Firebase Web SDK) → the same `DELETE /v1/me`; the email link stays as a fallback** · (b) keep `mailto:` only and fix the copy (Play accepts a request link) · (c) emailed confirmation after M15.
5. **Withdrawing health consent and chat:** **(a) chat is kept but the coach is locked; Reset or account deletion removes it** (design: "keeps the logger") · (b) also delete chat.
6. **Chat retention:** **(a) 12 months rolling (design default; lawyer review later)** · (b) 6 months.
7. **Export delivery on the phone:** **(a) Android saves to Downloads ("Saved to Downloads"); iOS opens the share sheet (includes Save to Files)** · (b) share sheet on both.
8. **Clear one body stat (M04 → M17):** **(a) defer; withdrawal still clears all** · (b) add now.
9. **All new copy** in Part 2 §4: **(a) approve as written** · (b) edit.

## 8. Plan
Sizes: S ≤ 2 h, M ≈ half a day, L ≈ 1 day.

**Paste into every executor brief:**
- **B1** Read only your step + Part 2 (interfaces). Use the JSON, copy and test ids exactly as written there.
- **B2** Read `config/detekt/detekt.yml` limits first (ReturnCount 2, MaxLineLength 120, LongMethod 60, LargeClass 600, TooManyFunctions 11, LongParameterList 6/7, CyclomaticComplexMethod 15, MagicNumber). Run `./gradlew spotlessApply` + `./scripts/lint.sh` (and `swiftformat iosApp`) **before the first build**.
- **B3** Per step, run only the affected tests. The full gate runs once per milestone before merge, plus CI's own command (`:server:admin:test :server:worker:test koverVerify`, every `tools:*:test`, Firebase emulator up).
- **B4** **NO mutation checks** except the ones a step lists (user scope, erasure, status gate, anonymisation). Revert each one and show red/green.
- **B5** Text, show/hide rules and the toggle table live in shared `PrivacyText`/`PrivacyUiState`. Never decide them in Android or iOS code.
- **B6** Write the E2E flows while building the screens. Before E2E: `adb shell uptime` + Mac load, and cold-boot an emulator that has been up for hours. Android dark only.
- **B7** Merge small dependent steps into one run. Do the /simplify pass yourself (no 4-agent spawn). Use Sonnet for docs.
- **B8** Never `cmd | tail && git commit`: use `set -o pipefail` or check `$?` from a file.
- **B9** After merging two lanes that edit one class, re-run detekt.
- **B10** `docker info` before DB tests; `./scripts/dev-up.sh --stop` before Gradle builds; at most 3 lanes building at once.
- **B11** Never log uid with content or email. Commit as `feat(M17): …`, no Claude lines.
- **B12** Templates to copy: `IdentityApiIT`, `ProfileApiIT`, `MemoryRoutesIT`, worker `MemoryTasks` + `WorkerShutdownTest`, shared `ProfileRepository` tests, Android `ProfileScreen` tests, iOS `ProfileModel` tests, `KoinModulesCheckTest`.

### Lanes
```
S0 contract (m17/privacy) ─┬─► Server: S1 ─► S2 ─► S3a ─► S3b ─► S3c
                           ├─► Client: S5 shared ─► S6 Android + E2E (E2E after S2/S3a merge)
                           ├─► iOS: (after S5 merges) S7
                           ├─► Web: (after S2) S8
                           └─► Reset: (after coach-styles AND S2 merge) S4 server+shared+apps
S9 integration, Done-when demo, regression, docs (main session)
```

**S0 — Contract (S).** Files: `shared/.../model/account/DataRequestDto.kt` (+`downloadUntil`, `DataRequestListResponse`), `model/account/MeResponse` (+`created`), `model/companion/ResetCompanionRequest.kt`, `shared/.../privacy/PrivacyText.kt`, `account/AccountRepository.kt` (`PolicyVersions.ANALYTICS`, `AD_TRACKING`), `testing/TestIds.kt`, `docs/plans/M17-interfaces.md`. Tests first: `AccountContractTest` round-trips the new DTOs. Done when: `:shared:allTests` passes.

**S1 — V016 migration (S).** File: `server/migrations/.../V016__privacy.sql` (Part 2 §2). Tests first: `PrivacyMigrationIT`: (1) `app_privacy` can update `data_requests.status` but not `.kind`; (2) it can insert into `audit_log` and delete idempotency keys; (3) `app_worker` can select `companion.companions` and delete `chat_messages`; (4) `app_api` cannot insert into `export_files`; (5) deleting a user cascades `export_files`. Done when: IT green.

**S2 — API: export, list, file, status gate, `account_deleting` (M).** Files: identity `IdentityRoutes.kt`, `IdentityService.kt`, `IdentityRepository.kt`, new `ExportFiles.kt`, `HealthAiConsent.kt` (status join), `IdentityService.requireActive` (code `account_deleting`), `upsertMe` (`created`), admin reports filter, `server/api` CORS allow-list (for S8). Tests first: `PrivacyRoutesIT`: export 202 + idempotent + 3/24 h 429; list newest-first; file 200 for the owner, 404 for another user, expired or not done; deleting user → `POST /v1/me` 401 `account_deleting`; **deleting user → `POST /v1/companion/messages` 403 and `GET /v1/memories` 403** (C2); `created` true only on insert; withdrawal regression (body stats null, memories/markers/events 0, companion 403). **Mutation:** the file query's user filter; the status join in `isCurrent`. Done when: `:server:api:test` green.

**S3a — Worker: export builder (M).** Files: `server/worker/.../privacy/ExportJob.kt`, `ExportStore.kt` (DB implementation), `ExportDocument.kt` (allow-listed columns), the local poller in `WorkerWiring`, `PrivacyRoutes.kt` (`POST /jobs/privacy/exports`), `application.conf` `jobs.privacy.*`. Tests first: `ExportJobIT`: a user with data in every area → the JSON has every section and **no** push token, install hash or fingerprints, and none of a second user's rows; empty user → valid empty arrays; deleting user → failed `account_deleting`; 20k messages build under a memory cap; drain on shutdown. Done when: `:server:worker:test` green.

**S3b — Worker: hard-delete job (L).** Files: `privacy/HardDeleteJob.kt`, `AccountEraser.kt` (+ `FirebaseAccountEraser` via `FirebaseAdmin`, not-found = OK), `Anonymiser.kt` (list: `ai.ai_calls`), a second Exposed DB `privacyDb` (`PRIVACY_DB_USER/PASSWORD`, local `app_privacy`), `PRIVACY_ANON_KEY`, `POST /jobs/privacy/hard-delete`, `scripts/privacy-run.sh` (`--due-now <uid>` runs an owner psql `UPDATE due_at=now()` locally, then curls the jobs). Tests first: `HardDeleteIT`: seed user A in **every** table found via `information_schema.columns` where `column_name='user_id'` (+ `identity.users.id`), plus user B → run → **0 rows for A in every table**, `ai_calls` rows show `deleted:<hex>`, the same anon id across rows, B untouched, one `audit_log` `user.deleted`; eraser failure → status `queued`, nothing deleted; run twice → OK; not yet due → untouched; **guard test**: any `user_id` table not cascading and not in the eraser/anonymiser list fails. **Mutation:** drop the `:uid` binding in the anonymise step; skip `set local app.privacy_job`; reverse the external-first order. Done when: worker tests green.

**S3c — Worker: retention + guest purge (M).** Files: `privacy/RetentionJob.kt`, `GuestPurgeJob.kt`, `POST /jobs/privacy/retention`. Tests first: `RetentionIT`: chat 12 months + 1 day deleted, memory `source_message_id` set NULL, export files past `expires_at` deleted, idempotency keys > 24 h deleted, batches of 1000; `GuestPurgeIT`: an anonymous user inactive 31 days is fully gone (training, `applied_changes`); 29 days or a real account stays; activity bumped mid-run → 0 rows. Also verify M11 deletes archived memories after 7 days (add if missing). **Mutation:** the `auth_provider='anonymous'` filter. Done when: worker tests green.

**S4 — Reset companion (M, after coach styles).** Server `POST /v1/companion/reset {deleteMemory}`: cancel the active turn (TurnRegistry), delete companion, chat (cards/reports cascade) and summary, move the consolidation mark; `deleteMemory` → `MemoryStore` clear-all. Shared `CompanionStore.reset` clears the local chat cache. Both apps: button + 3-choice alert. Tests: `CompanionResetIT` (+ another user untouched; streaming turn cancelled), a shared store test, Android/iOS UI tests. Done when: `:server:api:test`, `:shared:allTests`, both builds.

**S5 — Shared: PrivacyStore + session (M).** Files: `shared/.../privacy/PrivacyStore.kt`, `PrivacyUiState.kt`, `PrivacyRepository.kt`, `ProfileRepository` (4 consent states), `AccountRepository.sendPendingConsents` (403 → drop the `health_ai` grant; 400 → drop the batch; then re-read), `SessionStore` (`deleteAccount()`: finish the workout → DELETE → forgetUser + `localData.clear()` → Welcome with a one-time message; `account_deleting` → Welcome + message; `created` + previously synced → mark all rows unsent + full resync), Koin. Tests first: `PrivacyStoreTest` (export states and polling every 3 s only while visible and open, resume on reopen, failed → retry, offline text), `SessionDeleteTest`, `ConsentQueueRecoveryTest`, `GuestRepushTest`, `KoinModulesCheckTest`. Done when: `:shared:allTests` + `assembleDebug` + one iOS build and launch (rule 9).

**S6 — Android UI + E2E (M).** Files: `ui/profile/PrivacyDetail.kt` (rows per Part 2 §4), `DeleteAccountDialog`, export saver (MediaStore Downloads on API 29+, SAF below), strings. Tests: Compose UI tests for row states and the dialog. E2E (`.maestro/`): `privacy_export` (export → "Saved to Downloads"), `privacy_delete_account` (delete → Welcome + message), `privacy_toggles` (analytics on → reopen → still on). Done when: `assembleDebug` + the 3 flows on dark.

**S7 — iOS (M).** Files: `Profile/PrivacyDetailView.swift`, `ProfileModel.swift`, a `ShareLink` exporter, ATT row → `openSettingsURLString`. Tests: `PrivacyModelTests`. Done when: xcodegen + build + one launch.

**S8 — Web page (S/M, Q4a).** Files: `web/delete-account.html`, `web/assets/delete-account.js` (Firebase Web SDK modular, emulator when on localhost), `site.css`. States: signed-out → sign in → confirm → done ("Your account is being deleted…") / error. Keep `mailto` as the fallback. Playwright: emulator sign-in → delete → `GET` status shows `deleting`. Done when: works in the browser against the local API.

## 9. Verification
- Gates: shared `:shared:allTests`; server `:server:api:test` + `:server:worker:test` (Docker on); Android `assembleDebug`; iOS xcodegen + build. Then CI's command once (incl. `:server:admin:test`, kover, `tools:*`, Firebase emulator) and `./scripts/e2e.sh --regression` once before merge.
- Mutation checks: only those listed in S2, S3b and S3c.
- **Done-when demo:** account with workouts, chat, memory and consents → export downloads (Android) → delete → `scripts/privacy-run.sh --due-now <uid>` → the SQL count script prints 0 for every `user_id` table, the Firebase emulator lookup shows the user gone, and `ai_calls` show `deleted:…`.
- E2E recording: yes (user-visible), Android dark, the 3 flows.

## 10. Risks
- A table added by another milestone without a cascade leaks data. The guard test fails CI for it.
- Two DB pools in the worker. Close order on shutdown (rule 4).
- The status join adds a users lookup per `isCurrent` (PK lookup, cheap).
- Coach styles edits the same companion screens (S4 waits for it).
- Apple token revoke and App Check for web are deferred to M19.
- Rules: never edit V001–V015; consents insert-only; hard-delete personal data; `ai_calls` only `user_id` changes.

## 11. Out of scope
Emailed export link and the deletion emails (M15) · GCS export store, Cloud Scheduler/Tasks, OIDC (M19) · `sync.purge` scheduling, `ai_calls` 13-month aggregation (M19) · RevenueCat/PostHog erasure (M08/M18 add erasers) · analytics SDKs and the first-run privacy prompt (M18) · single body-stat clear (Q8) · iOS E2E.

## 12. How it works — learn this

**Simple.** Three jobs live in this milestone:
```
Export:  Privacy screen → PrivacyStore → POST /v1/me/export → data_requests row (queued)
         worker poller → builds JSON → export_files → screen polls → GET …/file → Downloads
Delete:  Delete account → DELETE /v1/me → status 'deleting' + request due in 30 days → phone wiped
         day 30: worker → Firebase deleteUser → one DB transaction → user row deleted (cascades) → audit row
Clean:   worker daily → old chat, old exports, old idempotency keys, inactive guests
```
- **Android analogy.** The `data_requests` row works like a `WorkManager` work request saved in Room. The screen just observes its status, the same way you'd observe `WorkInfo`. The worker is the `CoroutineWorker` that picks it up.
- **ON DELETE CASCADE** means "when the parent row goes, its children go too", like Room's `@ForeignKey(onDelete = CASCADE)`. Deleting one `identity.users` row removes workouts, chat and memories in one go.
- **Anonymise** means you keep the row (cost records) but replace the person's id with a one-way code (an HMAC: a hash mixed with a secret key) so nobody can trace it back.
- **Grace period** means 30 days between the request and the real delete. The person is signed out at once, and the data is removed for good at the end.

**Technical.** `IdentityRoutes` handles `POST /v1/me/export`, `GET /v1/me/data-requests` and `GET /v1/me/data-requests/{id}/file`, and `IdentityRepository` writes to `data_requests`. On the worker side, `ExportJob`, `HardDeleteJob`, `RetentionJob` and `GuestPurgeJob` all sit behind the local-only `/jobs/privacy/*` routes. `HardDeleteJob` logs in as `app_privacy`, the only role the database trigger lets change `ai_calls.user_id`. Erasing outside services first (Firebase) means a failure leaves a retryable request instead of half-deleted data. The `deleting` status is checked inside `HealthAiConsent.isCurrent`, so every coach path is blocked by one rule. On the phones, the shared `PrivacyStore` holds every text and state, so Android and iOS only draw it.

**Takeaways.** (1) The database row is the queue: no data is lost if a process restarts. (2) Erase outside services first, then delete in one transaction. (3) A test that reads `information_schema` (the database's own list of tables and columns) catches future tables that would leak personal data.

## 13. Efficiency
Most reading went into building the table inventory (which `user_id` tables cascade, and which grants `app_privacy` and `app_worker` really have) and into finding that companion and memory routes skip the status check. A future brief could include "list of `user_id` tables + role grants" from a single `information_schema` query run by the main session. **Tool calls: 41.**
