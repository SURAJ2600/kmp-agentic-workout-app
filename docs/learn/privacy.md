# Privacy and data rights (M17)

> **Status: built in M17.** This guide explains, in simple words, how a user downloads their data, deletes their account, changes consents and resets their coach. Each part has one example and an Android analogy. The story of the build is in [BUILD-JOURNAL.md](BUILD-JOURNAL.md). The plan is `docs/plans/M17-privacy.md` and the contract is `docs/plans/M17-interfaces.md`. Consent basics are in [consent-and-offline-queues.md](consent-and-offline-queues.md) and the coach is in [companion-chat.md](companion-chat.md) and [companion-memory.md](companion-memory.md).

## 1. What it does

From **Profile > Privacy & data** a person can:
1. **Download my data**: "Preparing..." then "Download" (a JSON file, kept 7 days).
2. **Delete my account**: signed out at once, data really gone after 30 days.
3. **Switch consents** on or off: health AI, usage analytics, ad tracking, marketing emails.
4. **Reset companion** (in the Coach area): start over with the coach, keeping or deleting its memory.

Plus a web page, `/delete-account`, for people who no longer have the app.

| Word | Simple meaning | Android analogy |
|---|---|---|
| **data request** | a row in `identity.data_requests` saying "export" or "delete" | a `WorkRequest` saved in Room |
| **worker** | our second server process that runs background jobs | `CoroutineWorker` / WorkManager |
| **grace period** | 30 days between "delete" and the real delete | the Play Store "recently deleted" bin |
| **hard delete** | really removing rows (not a flag) | `@Delete`, not `isDeleted = true` |
| **ON DELETE CASCADE** | deleting a parent row deletes its children | Room `@ForeignKey(onDelete = CASCADE)` |
| **anonymise** | keep a row, but replace the person's id with a one-way code | hashing an id before logging it |
| **HMAC** | a hash mixed with a secret key; without the key nobody can recompute it | `Mac.getInstance("HmacSHA256")` |
| **allow-list** | only fields we name go out; new columns stay private by default | a ProGuard `-keep` list |
| **role / GRANT** | what a database user may do (SELECT, DELETE ...) | per-module visibility, but in Postgres |

## 2. The big picture

```
Export:  Privacy screen -> PrivacyStore -> POST /v1/me/export -> data_requests row (queued)
         worker poller (10 s) -> ExportBuilder -> gzip JSON -> identity.export_files (expires in 7 days)
         screen polls GET /v1/me/data-requests -> "Download" -> GET .../{id}/file -> Downloads

Delete:  Delete account -> DELETE /v1/me -> status 'deleting' + request due in 30 days -> phone wiped
         day 30: worker -> Firebase deleteUser -> ONE transaction as app_privacy -> user row gone (cascade)

Clean:   worker daily -> old chat (12 months), old exports, old idempotency keys, idle guests
```

The database row is the queue. If a process restarts, nothing is lost: the next poll finds the same row. That is the same idea as a WorkManager request that survives a reboot because it lives in Room.

## 3. Data export, step by step

1. **Request.** `POST /v1/me/export` inserts a `data_requests` row with status `queued` and answers `202`. A second tap (or a request already queued/running) returns the *same* row. More than 3 in 24 hours gives `429`.
2. **Build.** `ExportPoller` (in the worker) asks every 10 seconds for queued exports. `ExportJob` marks one `running`, then `ExportBuilder` reads rows by user and writes JSON with a streaming gzip writer, so a year of chat (20 000 messages in a test) does not fill memory.
3. **Allow-list.** `ExportDocument` has an explicit data class per section: account, profile, consents, devices, training, companion, chat, memories, `aiUsage`... Fields are named one by one. Push token, install hash, memory fingerprints and idempotency keys are not in it. A snapshot test checks the JSON keys, so adding a column to a table does **not** leak it into the export.
4. **Store.** The file goes into `identity.export_files` (a `bytea` column) behind an `ExportStore` interface. Why a table and not a folder? It works across two processes, it cascades away with the account, and M19 can swap it for cloud storage + a signed link without touching callers.
5. **Poll.** The phone calls `GET /v1/me/data-requests` every few seconds while the screen is open. Reopen the screen mid-build and polling resumes (a rule from the M10 review).
6. **Download.** `GET /v1/me/data-requests/{id}/file` runs `WHERE user_id = caller AND id = ?`. Someone else's id, or an expired file, gives `404` (not `403`, so it never confirms that an id exists). That is the IDOR check (insecure direct object reference: guessing another user's id).

Example: a user with no workouts and no chat still gets valid JSON with empty arrays. A user who deletes the account before the build runs gets the request marked `failed` with `account_deleting`, and no file ever exists.

Android analogy: `PrivacyStore` just observes the request status, like observing `WorkInfo`.

## 4. Account deletion

**Day 0.** `DELETE /v1/me`:
- sets `users.status = 'deleting'`,
- adds a `data_requests` row with `due_at = now + 30 days`,
- revokes the Firebase sessions,
- the phone wipes its local data (like sign-out; a workout in progress is finished first).

Signing in during the 30 days gives `401 account_deleting` and the Welcome screen shows "This account is being deleted. It'll be gone by {date}."

**The `account_deleting` status gate.** A deleting user must not keep using the coach (it costs AI money and writes health data). Instead of adding checks to every route, there is **one choke point**: `HealthAiConsent.isCurrent(tx, uid)` now also requires `users.status = 'active'`. Chat turns, memory routes and the nightly job already call it, so they all stop with one rule. Export and retention filter on status as well.

**Day 30: `HardDeleteJob`.** Order matters:
1. Claim the due request with `FOR UPDATE SKIP LOCKED` (two workers can't take the same one; a second run finds nothing and is fine).
2. Call every `AccountEraser`. Today that is Firebase `deleteUser` (not-found counts as success). RevenueCat and PostHog will be added later to the same list.
3. Only then run **one transaction** as the `app_privacy` database role: anonymise `ai_calls`, delete idempotency keys, delete the `identity.users` row (cascade removes the rest), write an `admin.audit_log` row.

Why Firebase first? If the database step fails, the request goes back to `queued` and retries tomorrow. If we did the database first, the request row would already be gone and a Firebase failure would be lost forever, leaving a login with no data.

**`ai_calls` is anonymised, not deleted.** It holds cost records we need. `Anonymiser` replaces `user_id` with `'deleted:' + HMAC-SHA256(uid, PRIVACY_ANON_KEY)` in hex. The same user always maps to the same code, but nobody without the key can go back. The key is required outside local (the server refuses to start without it) and is never logged. A database trigger only lets `app_privacy` change `user_id` on that table, and only when `app.privacy_job = 'on'`.

**The `information_schema` guard test.** `HardDeleteIT` asks Postgres's own catalogue (`information_schema.columns`) for every table with a `user_id`-like column and checks that each is either cascaded, deleted, anonymised, or on a short reviewed exception list. Add a new table with personal data and forget the privacy job, and this test turns red. Android analogy: a lint check that fails when a new Room entity has no `@Delete` path.

## 5. Retention and guest purge

`RetentionJob` (daily) deletes: chat older than 12 months (a memory that pointed at it keeps its text and gets `source_message_id = NULL`), expired export files, idempotency keys older than 24 hours.

`GuestPurgeJob` removes inactive guests' server rows after 30 days of no activity. It uses a conditional `DELETE` that re-checks `last_active_at` under the advisory lock, so a guest who just came back is not removed. It **keeps the Firebase anonymous user** on purpose: a returning phone then still has a valid login.

## 6. Consent toggles

`PrivacyStore` (shared Kotlin) holds every text and state; Android and iOS only draw it. Four toggles:

| Toggle | Kind | Notes |
|---|---|---|
| AI use of health details | `health_ai` | turning it on opens the health consent sheet; off asks for confirmation (and erases health data, built in M04/M11) |
| Usage analytics | `analytics` | one write |
| Ad tracking | `ad_tracking` | on iOS this row opens iOS Settings (the system's ATT choice rules) |
| Marketing emails | `marketing` | one write |

Consents are **insert-only**: each change is a new row, and the newest row per kind wins. That gives a history of what the user agreed to and when, like an audit log.

## 7. Phone side recovery

- **Consent queue recovery.** A change made offline waits in a queue on the phone. Before M17, a queued `health_ai` grant that the server refused with `403` stayed at the front for ever and jammed the rest. Now a 403 drops only that item, the others still go, and the state is read again from the server (`ConsentQueueRecoveryTest`).
- **Returning-guest re-upload.** If the purge job removed a guest, the same phone later calls `POST /v1/me` and gets `201` with `created: true` for an id it synced before. The phone then re-uploads all its workouts (`GuestRepushTest`). No data is lost; the purge only freed server space.

## 8. The web delete page

`web/delete-account.html` + `web/assets/delete-account.js`. For someone without the app.

- Three states: signed out, confirm, done.
- The Firebase web SDK (about 175 KB, vendored in `web/assets/vendor/`, no outside host) is loaded **on demand**: only on the first touch or focus in the section. A normal visit downloads nothing extra.
- Sign-in is kept in memory only (`Persistence.NONE`): close the tab and the session ends.
- The page sends the Firebase **ID token** in the `Authorization` header of the same `DELETE /v1/me` the apps call. No cookies, so no CSRF (a trick where another site makes your browser act for you). The API's CORS list must name the site origin.
- A `mailto:` button is the fallback ("Email us to delete your account") for people who can't sign in.

Android analogy: it is a tiny Retrofit client with an interceptor that adds `Authorization: Bearer <token>`.

## 9. Reset companion

Profile > Coach > **Reset companion**, with a choice: **keep memory** or **delete memory too**.

`POST /v1/companion/reset` (`CompanionReset`):
1. Check the account is active.
2. **Cancel the user's running turn** and wait for its last save. Otherwise a late reply could appear in the emptied chat.
3. **One transaction** under the profile lock: delete the companion, summary and chat messages; move the nightly "last processed" mark; clear memories if asked. Moving the mark under the same lock as the nightly job means the job can't rebuild memories from chat that no longer exists.

What stays: the workout log, always. Keep-memory leaves memories in place.

**V017** adds the `DELETE` grants (and `SELECT(user_id)`) the API role needs on companion tables. A Postgres `DELETE ... WHERE user_id = ?` also *reads* `user_id`, so it needs `SELECT` on that column, not just `DELETE`.

**Why no health consent is needed:** removing your own data never needs consent (like deleting a memory). A user who withdrew consent must still be able to reset. So it checks the account status directly and is deliberately not behind `HealthAiConsent`.

## 10. Try it locally

```bash
./scripts/dev-up.sh                          # Postgres, Firebase Auth emulator, API, worker settings
scripts/privacy-run.sh exports               # build queued exports now (worker also polls every 10 s)
scripts/privacy-run.sh --due-now <uid>       # make <uid>'s delete due today, then run the hard delete
scripts/privacy-run.sh retention             # chat/export/guest cleanup
scripts/privacy-run.sh stop                  # stop the worker it started
cd e2e/web && npx playwright test -c playwright.local.config.ts   # web delete-page E2E
./gradlew :server:worker:test :server:modules:companion:test :shared:allTests
```
Each job prints `{"processed": n, "failed": m}`. The worker log is `build/dev/worker.log` (ids only).

Try: sign in on Android, Profile > Privacy & data > Download my data, wait for "Download". Then Delete account, copy the uid from `psql`, run `scripts/privacy-run.sh --due-now <uid>`, and check the user row is gone.

## 11. Gotchas

- **`DELETE ... WHERE user_id = ?` needs `SELECT (user_id)`.** The `WHERE` reads the column. Without it Postgres says "permission denied", though DELETE was granted.
- **Never `gate | tail && git commit`.** A pipe's exit code is the last command's, so a failed gate still commits. Use `set -o pipefail` or no pipe.
- **Least privilege.** `app_privacy` only gets `UPDATE(status, completed_at, error)` on `data_requests`, delete on idempotency keys and insert on `audit_log`. A test checks it cannot update `ai_calls.task`.
- **Job routes** (`/jobs/privacy/*`) are loopback + `APP_ENV=local` only. M19 adds Cloud Scheduler and OIDC.
- **Not done here (M19 / later):** Sign in with Apple token revocation, real email (M15), billing tables (M08 must register them with the privacy job), tombstone purge.

## 12. Rebuild it yourself (checklist)

1. Migration V016: `export_files`, grants for `app_privacy`/`app_worker`, guest-activity index. V017: companion delete grants.
2. Shared: `DataRequestDto`, `created` on `MeResponse`, `PrivacyStore`, `PrivacyText`, consent kinds, `ApiClient` calls.
3. Server: export routes (202, 429, IDOR-safe file route); `isCurrent` also checks `status = 'active'`.
4. Worker: `ExportBuilder` with an allow-list, `ExportPoller`, `HardDeleteJob` (erasers then one transaction), `Anonymiser`, `RetentionJob`, `GuestPurgeJob`; join them to the shutdown `drain()`.
5. Tests: IDOR, "nothing left" for the user and "second user untouched", the `information_schema` guard, key snapshot of the export.
6. Phone: queue recovery on 403, guest re-upload on `created: true`, wipe on delete.
7. Android and iOS screens draw `PrivacyStore` state; Maestro flows in `e2e/mobile/flows/privacy_*.yaml`.
8. Web page with on-demand Firebase SDK and the `mailto:` fallback; Playwright spec `local-delete-account.spec.ts`.
9. `CompanionReset` with cancel-first and one transaction.

## 13. Quiz

1. Why does the hard delete call Firebase before the database transaction?
2. Why does a wrong file id return 404 and not 403?
3. What does the `information_schema` test protect against?
4. Why can a user without health consent still reset the companion?
5. Why does the guest purge keep the Firebase anonymous user?
