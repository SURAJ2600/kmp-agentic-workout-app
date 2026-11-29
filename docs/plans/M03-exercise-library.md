# M03 — Exercise library + admin panel core: plan

Branch `m03/exercise-library`. Planner run 2026-11-18; spot-checked `ConfigRoutes.kt:19`, `ApiClient.kt:136-139`, `Security.kt:27`.

**Done when:** editing an exercise in admin shows up in the app after refresh; the library works offline.

## Decisions (the owner, 2026-11-18)
1. **Images:** `MediaStore` interface → `LocalDiskMediaStore` (`infra/local/media/`, git-ignored, served by API `/media/*` only when `APP_ENV=local|dev`). `GcsMediaStore` + signed URLs → M19. DB and app store a relative media **path**; URL = `mediaBaseUrl + path`.
2. **Offline:** catalog text bundled as a snapshot; images NOT bundled — cached on first view (Coil 3 / iOS `URLCache`), placeholder otherwise.
3. **Featured:** heuristic list in `tools/catalog-import/featured.txt` (compound + common equipment, beginner/intermediate, + every exercise used by a program); editable in admin.
4. **Admin 2FA:** server-side TOTP (RFC 6238) in the admin service, not Firebase MFA (emulator can't do TOTP).
5. **Admin management in M03:** add by email + role, suspend, reset 2FA. Emailed invites → M15.
6. **Programs:** keep DB design (one row per variant); editor groups sibling rows as tabs. No Coach note / Days-per-week / "Copy from Gym" now.
7. **Filters:** body part + equipment as quick chips; level + category in a Filters sheet.
8. **Scope:** full admin panel (not JSON-only).

## Design choices
- **Draft vs published (`pending jsonb`):** edits to a published/hidden row go into `pending`; Publish applies pending, stamps the version, clears it — one transaction under `pg_advisory_xact_lock`. Never-published drafts edit columns directly. API reads only published/hidden values.
- **Admin session:** Firebase JS Google sign-in (emulator) → `POST /session` with ID token. Server checks `sign_in_provider == google.com`, verified email, `auth_time` < 5 min, active `admin_users` row → server-side session row (random id, SHA-256 stored, 8 h absolute, `mfa_verified_at`, CSRF secret), cookie `__Host-…; HttpOnly; Secure; SameSite=Strict`.
- **Admin HTML:** `ktor-server-html-builder` (kotlinx.html escapes) + vendored `htmx.min.js` (`allowEval=false`, `includeIndicatorStyles=false`); CSP `script-src 'self'`, no inline script. API keeps `default-src 'none'`.
- **Snapshot:** `tools/catalog-import export-snapshot` → `shared/catalog/catalog-snapshot.json` (committed, ~1 MB); Android assets srcDir + iOS `project.yml` resource; seed when local DB empty or bundle version > local.
- **Contract delta:** media gets an additive `path` field (record in HANDOVER open items; `6-openapi.yaml` stays unedited).

## Existing code facts
- Migrations V001–V005; V002 uses `ALTER DEFAULT PRIVILEGES` per schema (`V002__roles.sql:44-46`); no `pg_trgm` yet.
- `configureApi` mounts `configRoutes` + `identityRoutes` (`server/api/.../Application.kt:58-61`); `catalogVersion = 1` hard-coded (`routes/ConfigRoutes.kt:19`).
- Admin service is a skeleton on :8090 (`server/admin/.../Application.kt:8-10`).
- `Security.kt:27` sets `default-src 'none'` for every service via `installServiceBasics`.
- `VerifiedUser` lacks `sign_in_provider`/`auth_time` (`core/auth/VerifiedUser.kt:5-12`).
- `ApiClient.call()` treats non-2xx as Failure (`network/ApiClient.kt:136-139`) → 304 must be handled.
- SQLDelight: only `Workout.sq`, schema v1, already on dev devices → add `1.sqm`.
- `Ready(uid = null)` = local guest, can't call API (`session/SessionStore.kt:40,137`). Store pattern: `today/TodayStore.kt:31-65`.
- Workouts tab is a placeholder (`androidApp/.../shell/AppShell.kt:70`, iOS `Shell/AppShell.swift`). No Coil, no navigation lib, no `material3-adaptive`.
- Screens: app `s-exercises`, `s-exercise-detail`, `s-ad-exercises`; admin `s-auth`, `s-ex`, `s-ex-ed`, `s-prog`, `s-prog-ed`, `s-audit`, `s-admins`. Design-doc refs: `3-Database-Design.txt:492-603,1194-1239`, `4-API-Design.txt:782-790,1216-1320`.

## Steps
Order: **1** → (**2** ∥ **2a**) → three parallel lanes with disjoint files — **S**: 3 → 4 · **M**: 5 → (6 ∥ 7) · **A**: 8 → 9 (A may start right after 1) → **10**.

### 1. Migrations V006 + V007
Files: `server/migrations/.../V006__catalog.sql`, `V007__admin.sql`; `server/core/src/test/.../db/MigrationsIT.kt`.
- V006: `CREATE EXTENSION pg_trgm`; catalog schema per DB design + `exercises.pending jsonb`, `programs.pending jsonb`, `program_items.created_at`; `ix_*` indexes incl. trigram on name; grants: `app_api` SELECT, `app_admin` all except DELETE on exercises; default privileges.
- V007: `admin.admin_users` (+ `totp_secret_enc bytea`, `totp_last_step bigint`, `mfa_failed_count`, `mfa_locked_until`, `updated_at`), `admin.admin_sessions`, `admin.audit_log` + indexes + trigger rejecting UPDATE/DELETE; `app_admin` INSERT/SELECT only on audit; `app_api` no access to `admin`.
- Tests: as `app_api` SELECT catalog ok, writes fail, admin unreadable; as `app_admin` audit UPDATE/DELETE fails; CHECKs reject bad status/level/rep_max.

### 2. `server/modules/catalog`
Files: new module (`CatalogTables.kt`, `CatalogRepository.kt`, `CatalogPublisher.kt`, `MediaStore.kt`, `LocalDiskMediaStore.kt`), `settings.gradle.kts`.
- `delta(since)` (published/hidden with `catalog_version > since`; everything if `since > latest`), `latestVersion()`, `publish(adminId, note)`.
- Tests `CatalogRepositoryIT` (Testcontainers): draft never in delta; edit pending invisible until publish; hide+publish → hidden in delta; `since > latest` → all; two concurrent publishes → two versions, nothing lost.

### 2a. Shared catalog DTOs (parallel with 2)
`shared/.../model/catalog/CatalogDeltaDto.kt` (replaces `model/Exercise.kt`), `CatalogContractTest.kt`. Enum-like fields as `String`; media has `path`. Tests: round-trip vs generated `CatalogDelta`; unknown fields/enums don't crash.

### 3. API: `GET /v1/catalog`, `/media/*`, config version
Files: `server/api/.../Application.kt`, `routes/{CatalogRoutes,ConfigRoutes,MediaRoutes}.kt`, `application.conf`, `server/api/build.gradle.kts` (+ catalog module, `ktor-server-compression`).
- Inside `authenticatedUser`; `since` ≥ 0 else 400 `invalid_request`; ETag `"catalog-<latest>-<since>"`; 304 on matching `If-None-Match` or `since == latest`; else 200 + `Cache-Control: private, no-cache`; gzip. `/v1/config` reads latest version. `/media/*` only local/dev.
- Tests `CatalogApiIT`: 401 no token; 200 full at since=0; 304 at since=latest and matching ETag; 200 with only changed rows after publish; hidden carries `status=hidden`; gzip; bad since → 400; contract check. `MediaRoutesTest` (`..` → 404; mounted only local/dev); config returns DB version.

### 4. `tools/catalog-import`
Files: `tools/catalog-import/` (Kotlin CLI, `featured.txt`, README with pinned dataset SHA), `settings.gradle.kts`, `.gitignore` (`infra/local/media/`, dataset clone).
- `import --source <free-exercise-db>`: map fields (body_part/ppl_tag from muscles+category, slug, null equipment → `other`), copy images via `MediaStore`, upsert by `source_key`, never overwrite published fields (write `pending`). `publish-initial` (dev): publish all + mark featured. `export-snapshot`.
- Tests `CatalogImportIT` (3-record fixture): drafts created, media rows, re-run no duplicates, null equipment mapped, admin-edited published row not overwritten; snapshot round-trip.

### 5. Shared: local catalog, sync, Stores
Files: `shared/src/commonMain/sqldelight/app/yeahbuddy/db/Catalog.sq`, `migrations/1.sqm`, `shared/build.gradle.kts` (`verifyMigrations`, `deriveSchemaFromMigrations`); `catalog/{CatalogRepository,CatalogSnapshotSource(+android/ios),ExerciseListStore,ExerciseDetailStore,MediaUrlResolver}.kt`; `network/ApiClient.kt` (`getCatalog(since, etag)` → `Updated | NotModified`); `di/SharedModule.kt`; `testing/TestIds.kt`; snapshot as Android asset + iOS resource.
- Seed from snapshot when newer; `refresh()` only when signed in with uid; apply delta in ONE transaction; full replace when `version < since` or `since = 0`; hidden rows kept with `hidden = 1` but filtered.
- List Store: query, 4 filters (AND), featured first then A–Z, debounced search (`LIKE` on normalised name + muscles, case/accent-insensitive); state `Loading | Content | Empty | NoResults` + `refreshing` + `offline` hint. Detail Store: exercise + ordered media + instructions.
- Tests: `CatalogRepositoryTest` (seed, delta upsert, hidden filtered, rollback mid-apply, reseed rules); `ApiClientCatalogTest` (304 → NotModified, 200 parsed, ETag sent); `ExerciseListStoreTest` (search, filter AND, empty/no-results, offline refresh keeps data); `KoinModulesCheckTest`.

### 6. Android screens (parallel with 7)
Files: `androidApp/.../ui/exercises/{ExerciseListScreen,ExerciseDetailScreen,ExercisesViewModel,ExerciseDetailViewModel,ExercisesPane}.kt`, `shell/AppShell.kt`, `libs.versions.toml`, `androidApp/build.gradle.kts` (Coil 3 + network-ktor, `material3-adaptive`), `strings.xml`.
- Grid of 4:3 image cards, search, chips + Filters sheet, pull-to-refresh; detail: image pager, muscles, numbered steps (no M05/M10/M11 elements, no bookmark); `ListDetailPaneScaffold` on expanded. Placeholder for missing/uncached images; 48 dp targets; TalkBack labels. No Compose Multiplatform.
- Tests: Robolectric Compose (list, empty/no-results, chip filter, ordered steps, placeholder) + ViewModel tests. Design check vs `s-exercises`, `s-exercise-detail`, `s-ad-exercises`.

### 7. iOS screens (parallel with 6)
Files: `iosApp/iosApp/Exercises/{ExerciseListModel,ExerciseListView,ExerciseDetailModel,ExerciseDetailView}.swift`, `Shell/AppShell.swift`, `project.yml`, `iosAppTests/ExerciseListModelTests.swift` + fakes. Same as Android: `AsyncImage` + image `URLCache`, `.searchable`, `NavigationSplitView` on regular width, `.refreshable`.

### 8. Admin auth core (Lane A; can start after step 1)
Files: `server/core/.../http/{Security,ServiceBasics}.kt` (optional CSP param, default stays `'none'`); `core/auth/{IdTokenVerifier,FirebaseIdTokenVerifier}.kt` (+ `signInProvider`, `authTime`; update fake in testFixtures); `server/admin/build.gradle.kts` (core, catalog module, html-builder, ZXing core, Exposed); `server/admin/src/main/kotlin/.../{Application,AdminAuth,AdminSessions,Totp,Csrf,AdminAction,Layout,LoginPages,MfaPages,Bootstrap}.kt`; `application.conf`; `resources/static/{htmx.min.js,firebase-*.js,admin.css,login.js}`.
- `/login` → Google popup (emulator) → `POST /session` → `/mfa/setup` (QR + text secret, confirm code) or `/mfa`. `requireAdmin(role)` on every route except `/login`, `/session`, `/mfa/*`. `adminAction {}` writes the audit row in the same transaction. Audit `sign_in.success|failed`, `mfa.failed`. Reuse `FirebaseConfig.requireSafe()` (`core/auth/FirebaseConfig.kt:37-52`). Bootstrap super admin from env `ADMIN_BOOTSTRAP_EMAIL`. TOTP secret AES-GCM with `ADMIN_TOTP_KEY`, never logged. TOTP ±1 step, replay rejected, 5 fails → 15 min lock. CSRF token via `hx-headers` meta + `Origin` check.
- Tests (**mutation-checked**): `AdminAuthTest` (wrong provider, stale auth_time, unknown email, suspended, unverified → 401/403 + audit row each); `TotpTest` (RFC vectors, ±1, replay, lockout); `AdminRouteGateTest` (every route without full auth → login); `CsrfTest`; `AdminActionIT` (failing audit insert rolls back); `SecurityTest` API still `'none'`.

### 9. Admin editors
Files: `server/admin/.../{ExercisePages,ExerciseService,MediaUploadRoutes,ProgramPages,ProgramService,PublishPages,AuditPages,AdminsPages}.kt`.
- `s-ex` (trigram search, filters, status counts, "Publish catalog vN · k changes"); `s-ex-ed` (all PRD fields, images upload/reorder/delete — ≤5 MB, jpeg/png/webp, magic-byte check, server-generated paths; alternatives; Save / Save and publish; stale `updated_at` → 409); `s-prog`/`s-prog-ed` (published exercises only, rep_max ≥ rep_min, sets 1–10, variant tabs = sibling rows; hiding an exercise used by a program is blocked with the program list); `s-audit` read-only with filters; Admins page (decision 5; last super admin can't be demoted/suspended). Every write via `adminAction` with before/after JSON.
- Tests: `ExerciseEditorIT` (pending invisible until publish; publish → new version; audit before/after; XSS escaped; 409); `ProgramEditorIT`; `RoleTest`; `MediaUploadTest`.

### 10. Wiring, E2E, docs
`scripts/dev-up.sh` (admin :8090), `infra/local/.env.example` (`ADMIN_*`, `MEDIA_DIR`), `e2e/mobile/flows/{catalog_browse_offline,catalog_admin_edit_refresh}.yaml`, `e2e/web/tests/admin-edit-publish.spec.ts`, status/M19/HANDOVER/journal.
- E2E (Android, dark): (1) airplane mode → Workouts → search "row" → filter Barbell → detail shows steps; (2) Playwright admin signs in (TOTP from setup secret), renames an exercise, publishes → Maestro pull-to-refresh → new name visible (the done-when demo). Fallback if the Firebase popup is flaky in Playwright: emulator REST `signInWithIdp` then `POST /session`.

## Verification
Scoped gates per step; full gate once before merge. Mutation checks only for: each admin auth rule, `mfa_verified_at` check, role check, CSRF, audit insert in `adminAction`, audit trigger, TOTP window/replay.

## Add to M19 › Cloud setup (deferred)
GCS media bucket + `media.<domain>` CDN, `GcsMediaStore` + signed uploads, `MEDIA_BASE_URL` per env · admin Cloud Run service + service account, `admin.<domain>`, real Google OAuth web client + authorised domain · `ADMIN_TOTP_KEY`, `ADMIN_BOOTSTRAP_EMAIL` in Secret Manager · prod catalog import + `export-snapshot` from prod before store builds · decide separate Firebase project for admin.

## Out of scope
Real GCS/CDN/signed URLs/resizing · Identity Platform · emailed invites (M15) · audit CSV export · "Trust this browser 12 h" · app programs screens (M05) · detail-screen history/coach/memory elements (M05/M10/M11) · videos (V2).

## Contracts fixed by steps 1–2 (binding for steps 3–9)
1. **`pending` format:** JSON object keyed by column name. A draft is published only when its pending contains `{"status":"published"}`. `"media"` / `"items"` replace child rows. `slug` is immutable. Draft ⇔ `catalog_version = 0`.
2. `CatalogRepository` returns the shared `CatalogDeltaDto` directly; takes `mediaBaseUrl` in its constructor; media `url = base + path`.
3. `CatalogPublisher.publishInCurrentTransaction` lets the admin service write its audit row in the same commit.
4. Extra columns vs DB design: `updated_at` on `exercise_media`, `program_items`; `created_at` on `catalog_versions`; `body_part` CHECK (8 values); position-unique constraints are DEFERRABLE (reorder swaps). `admin` schema has no default privileges — grant each new admin table explicitly.
