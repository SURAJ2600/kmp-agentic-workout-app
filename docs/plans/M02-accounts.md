<!-- M02 plan by the planner agent, 2026-11-18. Decisions answered by the owner appended at the end. -->

# M02 Accounts & sign-in: plan

## 1. Goal
A first-time user sees 3 welcome screens and starts as a guest (Firebase anonymous). Later they "save their progress" by linking Google, Apple (iOS) or email+password. Linking keeps the **same Firebase UID**, and the server stores that user in `identity.users`, verified by the Firebase Admin SDK. Everything runs locally against the Auth emulator (`demo-yeahbuddy`).

## 2. What exists today
- **DB:** `V001__init.sql:11-15` has `identity.users(id, email citext, created_at)` only: no `auth_provider`, `status`, `timezone`, `units` or `updated_at`, and no unique index on email. `V002__roles.sql:44-46` gives `app_api` SELECT/INSERT/UPDATE on new identity tables, **but not DELETE**. That matters for `DELETE /v1/me/devices/{id}`. There is no `ops` schema yet.
- **Server:** `server/core/.../ServiceBasics.kt:11` (`installServiceBasics`). `http/Plugins.kt:79-87` maps 401→`unauthenticated` and 429→`rate_limited`, and `respondError` is at `:103`. `Application.kt:28` `configureApi(appConfig, isDbUp)` is the testable seam. `modules/identity` holds only `Users.kt`, and its build has no Ktor. `application.conf` has no `firebase {}` block.
- **Shared:** the hand-written model + contract-test pattern (`model/ConfigResponse.kt` + `ConfigContractTest.kt`). Generated models live in `app.yeahbuddy.model.api` (`shared/build.gradle.kts:121-139`). The build comment there says to decode enum-like fields as String; the journal (`BUILD-JOURNAL.md:289`) left "unknown enum values crash decoding → decide in M02", and M02 settles it. `ApiClient.kt` has `getConfig` only, with no auth header. `SecureStore.kt` is an interface only. `AppSettings.kt` has only the base-URL keys. `TestIds.kt` covers the shell ids. `platformModule` is expect/actual (`di/SharedModule.kt:27`). `IosDependencies` is at `iosMain/di/IosKoin.kt:16`.
- **Apps:** Android `MainActivity` goes straight to `AppShell` and has no navigation library. `AndroidManifest.xml` has **no backup rules** (allowBackup defaults to true). The dev network config already allows cleartext to `10.0.2.2` and `localhost`. iOS `YeahBuddyApp.swift` goes straight to `AppShell`. Its ATS `NSAllowsLocalNetworking` (dev) covers `localhost:9099`. SPM already holds Sentry (`project.yml`).
- **Infra:** the emulator image is in `infra/local/firebase/` (firebase-tools 15.36.0, singleProjectMode). `.env.example` already has `FIREBASE_AUTH_EMULATOR_HOST` and `FIREBASE_PROJECT_ID`.
- **E2E:** `e2e/mobile/flows/smoke_shell.yaml` expects the app to **open on Today**. It will break once the welcome screens exist.
- **Contradiction:** `docs/status/M02-accounts.md` says "V002 identity: users, user_profiles…", but V002 is already `roles`. The identity tables go in **V003**, and the checklist wording needs fixing.
- **DB design vs API design:** `ops.idempotency_keys` (DB design, around line 1355) has no request-hash column. The API design (p7) says "same key with a different body → 409". I'll add `request_hash` in a new migration. The PDF is not edited.
- **Other branches:** no other `m02/*` branch. The only open PR is a Dependabot node bump on the emulator Dockerfile, which doesn't conflict.

## 3. Approach

**How the apps talk to Firebase Auth**

| Option | For | Against |
|---|---|---|
| **A. Native SDKs per platform behind a shared `AuthGateway` interface** (Android Kotlin impl in `androidApp`; iOS Swift impl of a callback-style `IosAuthBridge`, adapted to `suspend`/`Flow` in `iosMain`) | Official SDKs keep tokens in Keychain/Keystore themselves, refresh tokens, link credentials and have emulator support. Matches the book notes (`book-notes-practical-kmp.md:149`). Shared logic is tested with a `FakeAuthGateway`. | Two small adapters (~150 lines each) |
| B. GitLive firebase-kotlin-sdk 2.5.0 (3.0 still alpha) | One Kotlin API | Third-party wrapper that lags the official SDKs. On iOS it has to link Firebase pods/SPM into the static `Shared` framework, which is fragile with our Gradle → Xcode setup. |
| C. Ktor REST to identitytoolkit | No SDK | We'd own token storage, refresh and linking errors by hand. The book notes reject it. |

**Recommendation: A.** Swift can't reliably implement Kotlin `suspend` interfaces, so iOS implements a **callback** interface and `iosMain` wraps it with `suspendCancellableCoroutine` and `callbackFlow`.

**Firebase config without real keys:** commit **no** `google-services.json` or `GoogleService-Info.plist`. Both apps call `FirebaseApp.initializeApp(context, FirebaseOptions…)` / `FirebaseApp.configure(options:)` **in code**, dev only, with `projectId=demo-yeahbuddy`, a fake `applicationId`/`googleAppID` in the right format, and a fake API key. This is safe to commit because the `demo-` project can't reach real Firebase. It also avoids the google-services Gradle plugin. Staging/prod get real config files in M19; until then those builds show "Sign-in unavailable" instead of crashing.

**Google/Apple sign-in locally:** the emulator accepts a fake IdP `id_token` that is a plain JSON string (`{"sub","email","email_verified"}`) through `signInWithIdp`. The docs only show this for web, but native SDKs make the same REST call, and step 3 proves it before any app work. Dev builds use a `FakeIdpCredentialSource`: a small "Emulator account" dialog where you type an email. The real Credential Manager / GoogleSignIn-iOS / ASAuthorization adapters need client IDs, the Apple capability and a paid team, so they go to M19 behind the same `IdpCredentialSource` interface. I won't write untestable dead code now.

**Server:** Firebase Admin Java **9.12.0**. It verifies ID tokens and, since 9.12.0, App Check tokens (`FirebaseAppCheck.verifyToken`). With `FIREBASE_AUTH_EMULATOR_HOST` set it accepts the emulator's unsigned tokens. Credentials for the emulator are `GoogleCredentials.create(AccessToken("owner", null))`. Tests use a fake `IdTokenVerifier`, plus one emulator-backed integration test.

**Library versions** (checked 2026-11-18): Firebase Android BoM 35.2.0 (firebase-auth 25.0.0), Firebase Apple SDK 13.2.0 (min iOS 15, fine for us), firebase-admin 9.12.0, ktor-server-auth and ktor-server-rate-limit 3.6.1 (same as Ktor), multiplatform-settings 1.3.0 `KeychainSettings` (already a dependency).

## 4. Item classification

| Checklist item | Class | Reason |
|---|---|---|
| Identity tables (really V003) | local | Docker Postgres + Flyway |
| ID-token verification + App Check (monitor) | partial | Tokens are verified against the emulator now. Real App Check providers (App Attest, Play Integrity, debug tokens) need a real project → M19. The monitor plumbing and the Admin verifier are built now. |
| `/v1/me` POST/GET/PATCH/DELETE, `/v1/me/devices` | local | Server + Testcontainers |
| Idempotency keys + 60/min rate limit | local | Server |
| Android: 3 welcome screens | local | — |
| Android: guest sign-in | local | Emulator |
| Android: save-progress sheet | local | — |
| Android: link Google / email | partial | Email works fully on the emulator. Google uses a fake IdP token. A real Google OAuth client ID + Credential Manager → M19. |
| Android: 16+, Terms, sign out | local | Terms links point at `.invalid` until the domain exists (already M19) |
| iOS: same flows + Sign in with Apple | partial | Fake Apple/Google on the emulator. The real Apple capability, paid team and Google client → M19. |
| Tests: tokens, contract, linking keeps UID | local | Fakes + emulator integration test + Maestro |

**New M19 › Cloud setup (deferred) items:** real Firebase projects (staging/prod) with `google-services.json`/`GoogleService-Info.plist` per flavor; Google OAuth client IDs (Android SHA-1, iOS reversed-client-ID URL scheme, web client ID) + Credential Manager / GoogleSignIn-iOS adapters; Apple Developer "Sign in with Apple" capability + entitlement + Services ID in Firebase + ASAuthorization adapter; Firebase settings (one account per email, password policy ≥8, email-enumeration protection decision, authorized domains); App Check registration (App Attest, Play Integrity, debug tokens), then switch `appCheck.mode` from monitor to enforce; Admin SDK service-account credentials on Cloud Run (ADC); a distributed rate-limit store if more than one instance is running.

## 5. Edge cases (★ = ones you didn't mention)
- ★ **After linking, the cached ID token still says "anonymous".** The repository must call `idToken(forceRefresh = true)` before `POST /v1/me`. Step 8 has a test that checks the order.
- ★ **The server works out the provider from the `firebase.identities` claim, not `sign_in_provider`.** `sign_in_provider` can still read `anonymous` after a link. Never trust the request body for provider or email. Steps 2 and 6 test this with claim fixtures, and step 3 checks it against the real emulator.
- ★ **Credential already in use** (that Google account already has a user). Ask "Switch to that account?", then sign in with the updated credential (Android `FirebaseAuthUserCollisionException.updatedCredential`, iOS `AuthErrorUserInfoUpdatedCredentialKey`). The guest's server row is left orphaned and the M17 job cleans it up. Uploading guest workouts into the existing account is M06. Steps 8–12.
- ★ **Email already in use** when linking email: go to Sign in with the email filled in. Step 8.
- ★ **Offline on first launch.** "Get started" still opens the shell as a local guest. Anonymous sign-in and `POST /v1/me` retry when back online or on the next start. The save-progress sheet says sign-in needs a connection. Step 8 (SessionStore test).
- ★ **iOS Keychain survives uninstall**, so a reinstall would come back signed in, and Maestro `clearState` doesn't clear the Keychain either. On a first run (no `AppSettings.firstRunDone`), sign out of Firebase and wipe SecureStore. Steps 11 and 13.
- ★ **Android Auto Backup** restores prefs whose Keystore key isn't backed up. A decrypt failure must delete the value and return null, not crash. Also exclude secure prefs in `dataExtractionRules`. Step 7.
- ★ **401 → refresh once → retry once → then sign-in-again state** (API design p5). Step 8 (MockEngine).
- ★ **A user whose status is `deleting`**: any authenticated call → 401 `unauthenticated` (their sessions are revoked). `blocked` → 403 `forbidden`. Step 6.
- ★ **`GET /v1/me` before any `POST`** → 404 `not_found`; the app then calls POST. Step 6.
- ★ **Two `POST /v1/me` racing** on first start: `INSERT … ON CONFLICT … RETURNING (xmax = 0)` gives exactly one 201. Step 6 (concurrent test).
- ★ **Email unique violation** (Firebase and DB disagree) → 409 `conflict` and a log line, never a 500. Step 6.
- ★ **The device is registered per user**, so sign out → new guest on the same install gets a new row. Cap at 20 devices per user. Deleting another user's device → 404 (no probing). Step 6.
- ★ **Sign-out order**: `DELETE /v1/me/devices/{id}` (needs the token) → Firebase signOut → clear SecureStore and the user-scoped AppSettings keys. A failure on the first call doesn't block sign-out. Guests get the warning "workouts on this phone will be lost". Step 8.
- ★ **Double tap** on Create account / Continue with Google: the store ignores taps while busy. Step 8.
- **Validation**: email format, password ≥ 8, 16+ and Terms both required, marketing tick off by default. Step 8. **Long display name** > 60 → 400. Step 6.
- **Idempotency**: same key + same body → replayed; same key + different body → 409; a non-UUID key → 400; a key older than 24 h → runs again; a concurrent in-progress key → 409; the same key from different users doesn't collide. Step 5.
- **Rate limit**: the 61st call in a minute → 429 + `Retry-After`; users have separate budgets. Step 2.
- **Companion tab as a guest** opens the save-progress sheet; "Not now" returns to the previous tab. Steps 10 and 12.
- **Light/dark, large font / Dynamic Type, small phone and foldable** for the welcome screens: previews and tests in steps 10 and 12; foldable checked once on the Android E2E.

## 6. Security
- **Emulator bypass in prod:** when `FIREBASE_AUTH_EMULATOR_HOST` is set, Admin accepts **unsigned** tokens. The server refuses to start if that variable is set and the project isn't `demo-*`. It also refuses if the project is `demo-*` and there's no emulator. Step 2 test.
- **Caller's own id only:** every `/v1/me*` query is keyed by the principal's uid, never a path or body uid. The device delete filters by `(id, user_id)` → 404. Step 6.
- **Revocation** is checked on `DELETE /v1/me` (sensitive call, per the System Design). Refresh tokens are revoked after the DB commit.
- **SQL:** Exposed DSL only, no string SQL with user input.
- **Logs:** never log the token, the install ID or the email (log the uid only). The fake-IdP JSON is dev-only code (`dev` source set / `#if DEBUG` + env check). Step 9/11 test that it isn't in prod.
- **Install ID** is stored as SHA-256 on the server (DB design). In the app it lives in SecureStore.
- **Least privilege:** grant `DELETE ON identity.devices` to `app_api`; `REVOKE UPDATE, DELETE ON identity.consents FROM app_api, app_worker` (history is append-only); grant `ops` to `app_api` only. Step 1 test as `app_api`.
- **Rate limits:** per uid, so unauthenticated floods aren't limited. That's noted for Cloud Armor in M19.
- **Committed fake keys:** the fake API key must not match real-key patterns. Use `"demo-local-emulator-key"`, not an `AIza…` string. I'll check whether the iOS SDK requires the `AIza` format. If it does, use a clearly fake 39-character value and add a comment.
- **Secrets:** Firebase SDKs keep their tokens in Keychain/Keystore. Our SecureStore holds the install ID. AppSettings holds only the welcome-seen flag, first-run flag and device id (not secret).

## 7. Gaps and improvements
- `smoke_shell.yaml` will break: update it to tap "Get started" first (step 13).
- Consents: M02 needs to record Terms/Privacy acceptance (GDPR), so `GET/PUT /v1/me/consents` move into M02. M04 adds health/analytics consents.
- No Profile screen yet: build a minimal **Account section** in the Profile tab (signed in as / with, Save your progress for guests, Sign out, dev-only UID line for E2E). The full `s-account` is M04.
- The ops idempotency purge job belongs to the worker. For now, expired rows are ignored and overwritten. Track the hourly purge in the M17/worker milestone.
- Server JSON encoding of the hand-written DTOs is checked against the generated models (strict, both directions), so the contract holds without editing the OpenAPI file.
- CI: the `shared-server` job needs the emulator service for `FirebaseEmulatorIT`. Otherwise that test is skipped. Step 3.
- Docs: `docs/learn/server-and-database.md` and `kmp-project-guide.md` get an auth section (step 14).

## 8. Doubts / decisions for the owner
1. **Apple on Android.** The checklist only has Google + email on Android, but someone who signed up with Apple on iOS can't then sign in on Android. **Recommend:** hide Apple on Android in M02 and add it in M19 using Firebase's web `OAuthProvider("apple.com")` flow (no Apple SDK needed). If you'd rather have it now: the emulator serves that web flow locally, so it's about one extra day.
2. **"You signed up with Google" banner (s-sign-in).** With Firebase's email-enumeration protection (on by default), the app can't look up which method an email used. **Recommend:** show the banner only when the SDK returns *account exists with a different credential*. For a wrong password, show "Wrong email or password. If you signed up with Google or Apple, use that button." Otherwise turn protection off in M19, which lets anyone check whether an email has an account.
3. **"Forgot password?"** Password reset is sent through our email service in M15 (`/v1/auth/password-reset`). **Recommend:** hide the link in M02 and list it as an intentional design mismatch. The other option is the Firebase SDK's own reset email via the emulator now, replaced in M15.

## 9. Plan (one commit per step; ∥ = can run in parallel, disjoint files)

**Step 1 ∥ — Migrations V003/V004 + Exposed tables**
- **Files:** `server/migrations/.../V003__identity_accounts.sql`, `V004__ops_idempotency.sql`; `server/modules/identity/.../{Users,UserProfiles,Consents,Devices,DataRequests}.kt`; `server/core/.../ops/IdempotencyKeys.kt`; `server/core/src/test/.../db/MigrationsIT.kt`.
- **Change:** V003 `ALTER TABLE identity.users ADD` `auth_provider`, `display_name`, `country`, `timezone`, `timezone_changed_at`, `units`, `status`, `blocked_reason`, `deletion_requested_at`, `last_active_at`, `updated_at` (with the DB-design CHECKs). Add a unique index on email and `ix_users_status`. Create `user_profiles`, `consents`, `devices`, `data_requests` exactly as in the DB design. Grant DELETE on devices to `app_api`; revoke UPDATE/DELETE on consents. V004: `CREATE SCHEMA ops`, `ops.idempotency_keys(key, user_id, route, request_hash, status_code, response_body jsonb, created_at, PK(user_id,key))` + index + grants. Never edit V001/V002.
- **Tests first:** the tables exist; CHECKs reject bad values; `app_api` can delete a device but not update or delete consents; `app_readonly` is denied; the existing `DatabaseIT` still passes.
- **Done when:** `./gradlew :server:core:test` is green.

**Step 2 ∥ — Server auth core: ID token, App Check monitor, rate limit**
- **Libraries:** `com.google.firebase:firebase-admin:9.12.0`, `ktor-server-auth`, `ktor-server-rate-limit` (3.6.1), added to `libs.versions.toml`.
- **Files:** `server/core/.../auth/{IdTokenVerifier,FirebaseIdTokenVerifier,VerifiedUser,ProviderFromClaims,FirebaseConfig,FirebaseAdmin,AuthPlugin,AppCheck,RateLimits}.kt`, `application.conf` `firebase {projectId, emulatorHost}` + `appCheck.mode` + `rateLimit.perMinute`, tests.
- **Change:** a Ktor `authentication { provider("firebase") }` that reads `Authorization: Bearer` → `UserPrincipal(uid, provider, email, emailVerified)`. Failures → `respondError(401, "unauthenticated")`. App Check runs before auth: `off|monitor|enforce`; monitor logs `app_check=missing|invalid` and continues; enforce → 401 `app_check_failed`. `RateLimit` named "user", 60/min keyed by uid. The start-up guard from §6. `:server:api` `run` task sets the `FIREBASE_AUTH_EMULATOR_HOST` default.
- **Tests first:** missing header, bad scheme, verifier failure → 401 body shape; provider fixtures (anonymous, google.com, apple.com, password, multiple identities); monitor vs enforce; guard throws; 61st request → 429 `rate_limited` + `Retry-After`.
- **Done when:** core tests are green and detekt is clean.

**Step 3 (after 2) — Emulator integration test: proves fake IdP linking keeps the UID**
- **Files:** `server/api/src/test/.../FirebaseEmulatorIT.kt`, `ci.yml` (start `firebase-auth` from compose in the shared-server job), `server/api/build.gradle.kts` (test env).
- **Change:** if the emulator at `FIREBASE_AUTH_EMULATOR_HOST` is reachable (otherwise the test is skipped): emulator REST `accounts:signUp` (anonymous) → the real verifier gives `anonymous`. Then `accounts:signInWithIdp` with `idToken=<anon>` and `postBody=id_token={"sub":"g1","email":"a@example.test","email_verified":true}&providerId=google.com` → **same localId**. A refreshed token → provider `google`. `revokeRefreshTokens` works. **If the JSON id_token is rejected, stop and report.** The fallback is the emulator's `/emulator/v1/…` fake-OAuth flow, which would change steps 9 and 11.
- **Done when:** the test passes with `./scripts/dev-up.sh` running, and in CI.

**Step 4 ∥ — Shared account DTOs + contract tests**
- **Files:** `shared/.../model/account/{MeResponse,UserDto,ProfileDto,AccessDto,UpsertMeRequest,UpdateMeRequest,ConsentDto,ConsentUpdateRequest,DeviceRegistration,DeviceDto,DataRequestDto}.kt`, `commonTest/.../AccountContractTest.kt`.
- **Change:** hand-written `@Serializable` classes shared by the server and the apps. Enum-like fields (`authProvider`, `status`, `units`, `kind`) are `String` with constants, so a newer server value never crashes an older app. This settles the M01 open point.
- **Tests first:** generated `Me`, `User`, `Device`, `DataRequest`, `Consent` → JSON → DTO and back, strict (like `ConfigContractTest`). An unknown `authProvider` decodes fine.
- **Done when:** `:shared:jvmTest` is green.

**Step 5 (after 1) — Idempotency**
- **Files:** `server/core/.../http/Idempotency.kt` (`IdempotencyStore` interface + Exposed impl + in-memory fake), tests.
- **Change:** `suspend fun ApplicationCall.idempotent(route, requestBody, block)`. It inserts an in-progress row (status 0) first, so concurrent duplicates → 409. It stores status + body after success and replays within 24 h. On failure it deletes the row so the client can retry.
- **Tests first:** every idempotency case in §5, with the fake; one IT with Postgres.
- **Done when:** core tests are green.

**Step 6 (after 2,4,5) — Identity routes**
- **Files:** `server/modules/identity/{build.gradle.kts (+ktor core, :shared, :server:core), IdentityRepository.kt, IdentityService.kt, IdentityRoutes.kt}`, `server/api/.../Application.kt` (`configureApi(…, verifier, appCheck, identity)`), `server/api/src/test/.../IdentityApiIT.kt` (Testcontainers Postgres + fake verifier).
- **Change:** `POST /v1/me` (upsert from the token's claims + body timezone/locale/country/units on create; creates an empty `user_profiles` row; returns 201/200 `Me` with a default `Access`: state none, `isGuest` from the provider, zero credits, `resetsAt` = next local midnight in UTC; `companion: null`). `GET` (404 when there's no row). `PATCH` (displayName ≤ 60 trimmed, IANA timezone via `ZoneId`, units; sets `timezone_changed_at`). `DELETE` (checkRevoked, Idempotency-Key, status deleting + `data_requests` with `due_at` +30 days, then revoke, 202 `DataRequest`; repeat calls return the existing request). `POST /v1/me/devices` (SHA-256 hash, upsert, cap 20). `DELETE /v1/me/devices/{id}` (204/404). `GET/PUT /v1/me/consents` (insert-only, latest per kind, `source` from `X-Platform`).
- **Tests first:** the server-side Done-when: guest POST → 201 provider anonymous, then the same uid with google claims → 200, same row, provider google, email set. Plus every step-6 case in §5. Responses decode strictly into the **generated** models.
- **Done when:** `:server:api:test` is green and the api smoke check passes.

**Step 7 ∥ — SecureStore, DeviceInfo, AppSettings keys**
- **Files:** `shared/androidMain/.../security/KeystoreSecureStore.kt` (AES/GCM key in AndroidKeyStore, ciphertext in a private prefs file; decrypt failure → delete + null), `iosMain/.../security/KeychainSecureStore.kt` (wraps `KeychainSettings`, service `app.yeahbuddy.secure`, `kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly`), `jvmMain` in-memory, `platform/DeviceInfo.kt` (timezone id, locale, country, model, os version, platform; expect/actual via `platformModule`), `InstallIdProvider`, `AppSettings` (`welcomeSeen`, `firstRunDone`, `deviceId(uid)`, `clearUserScoped()`), `SecureStore.clearUserScoped()`. Android manifest `dataExtractionRules`/`fullBackupContent` exclude the secure prefs.
- **Tests first:** commonTest `FakeSecureStore` semantics; Android host test with an injected software cipher (Robolectric has no Keystore) covering round-trip and corrupt ciphertext → null; iOS simulator test for the Keychain round-trip (if unhosted tests hit `-34018`, move it to `iosAppTests`).
- **Done when:** `:shared:allTests` is green.

**Step 8 (after 4,7) — Shared auth domain**
- **Files:** `shared/.../auth/{AuthGateway,AuthUser,AuthOutcome,IdpCredentialSource,TokenProvider}.kt`, `iosMain/.../auth/{IosAuthBridge,IosAuthGateway}.kt`, `network/ApiClient.kt` (auth header plugin: per-request `idToken(false)`; on 401 `unauthenticated` → `idToken(true)` and retry once; `X-Platform`, `X-Client-Version`; `Idempotency-Key`; new endpoint methods), `account/AccountRepository.kt`, `session/SessionStore.kt` (`Loading | Welcome | Ready(isGuest, email, provider, uid)`), `auth/AuthStore.kt` (sheet, create-account and sign-in form state + validation + outcomes), `di/SharedModule.kt` (`sharedModules(env, authModule)`), `IosKoin.kt` (`setUpKoin(env, bridge, idp)`), `TestIds` additions.
- **Tests first:** `FakeAuthGateway` + MockEngine + Turbine. Link → **force refresh before POST** (order assert) → same uid. Credential in use → `ConfirmSwitch`, and confirming signs in. Email in use → navigate to sign-in. Offline bootstrap → local guest, then retry. 401 retried once. Sign-out order + clearing. Double tap ignored. Validation matrix. Consents PUT carries terms/privacy (+ marketing when ticked) with the policy version constants.
- **Done when:** `:shared:allTests` green, Kover ≥ 80%.

**Step 9 ∥ (after 8) — Android Firebase adapter**
- **Libraries:** `firebase-bom:35.2.0`, `firebase-auth`.
- **Files:** `androidApp/build.gradle.kts` (dev `buildConfigField`s `FIREBASE_PROJECT_ID`, `AUTH_EMULATOR_HOST=10.0.2.2:9099`), `android/auth/{FirebaseSetup,FirebaseAuthGateway,FirebaseErrorMapping}.kt`, `src/dev/.../FakeIdpCredentialSource.kt` (dev source set only), `YeahBuddyApp.kt` wiring; staging/prod → `UnavailableAuthGateway`.
- **Tests first:** exception → `AuthOutcome` mapping (MockK: collision, weak password, invalid credentials, network); the dev env has the emulator host and prod has none.
- **Done when:** `:androidApp:testDevDebugUnitTest` + `lintDevDebug` + `assembleProdRelease` are green.

**Step 10 (UI can start on fakes after 8; ∥ with 9) — Android screens**
- **Files:** `android/ui/welcome/{WelcomeRoute,WelcomePager}.kt`, `ui/auth/{SaveProgressSheet,CreateAccountScreen,SignInScreen,EmulatorAccountDialog,AuthViewModel}.kt`, `ui/root/RootRoute.kt` (routes on session state; a small back stack via `rememberSaveable` + `BackHandler`), `ui/profile/AccountSection.kt`, Companion-tab gating in `AppShell.kt`, `MainActivity.kt`, `strings.xml`.
- **Change:** follows `compose-ui`. Tokens only. Orange is **not** used (no Start/Complete here); the primary button is the neutral primary style. Previews in dark, light and large font; 48dp targets; Terms/Privacy links come from `/v1/config` links.
- **Tests first:** Robolectric compose tests per screen (buttons disabled until both ticks are set, error texts, guest sign-out warning) + ViewModel tests.
- **Done when:** Android gates are green and an Impeccable critique has run on each screen.

**Step 11 ∥ (after 8) — iOS Firebase adapter**
- **Libraries:** SPM `firebase-ios-sdk` 13.2.0, product `FirebaseAuth`.
- **Files:** `project.yml`, `Config/Dev.xcconfig` (`FIREBASE_PROJECT_ID`, `AUTH_EMULATOR_HOST=localhost:9099`; staging/prod blank), `Info.plist` keys, `iosApp/Auth/{FirebaseSetup,FirebaseAuthBridge,FakeIdpCredentialSource,FirstRunKeychainReset}.swift`, `YeahBuddyApp.swift`.
- **Tests first** (`iosAppTests`): error-code mapping; first-run reset signs out + wipes once; fake IdP is unavailable when not dev.
- **Done when:** the `xcodebuild` build + test commands from CLAUDE.md are green.

**Step 12 (after 11; ∥ with 10) — iOS screens**
- **Files:** `iosApp/Welcome/*`, `iosApp/Auth/{SaveProgressSheet,CreateAccountView,SignInView,AuthModel}.swift`, `iosApp/Root/RootView.swift`, `iosApp/Profile/AccountSection.swift`, `Localizable.xcstrings`.
- **Change:** twins of step 10, plus "Continue with Apple" (fake in dev). iOS 18 TabView API with an iOS 17 fallback (existing). Dynamic Type; `.accessibilityIdentifier(TestIds…)`.
- **Tests first:** port the step-10 test cases to Swift Testing on the `@Observable` models.
- **Done when:** iOS build + tests are green and the critique has run.

**Step 13 (after 10,12) — E2E**
- **Files:** `e2e/mobile/flows/smoke_shell.yaml` (Get started first), `auth_welcome.yaml` (3 pages by label, Skip, "I already have an account" → Sign in), `auth_guest_link_email.yaml` (`copyTextFrom` dev UID → link email → assert the same UID + email shown), `auth_guest_link_google.yaml` (**Done-when**: fake Google via the Emulator account dialog → same UID), `auth_sign_out.yaml` (guest warning → welcome again; linked sign-out → Sign in works), `e2e/mobile/scripts/assert-user.sh` (psql through docker: the row exists with `auth_provider='google'` and id = UID). iOS flows start from a reset Keychain (first-run reset + `clearState`).
- **Done when:** `./scripts/e2e.sh` passes on iOS + Android, light + dark.

**Step 14 — Docs/status** (orchestrator, after verification): M19 Cloud setup items (§4 list), checklist wording V002→V003, `infra/local/.env.example` comments, journal + learn guides.

## 10. Verification
- **Gates:** `./scripts/lint.sh`; `./gradlew :shared:allTests :server:api:test :server:admin:test :server:worker:test koverVerify`; Android lint/test/assemble (dev + prodRelease); iOS build + test; `:tools:design-tokens:check`.
- **E2E** (`scope.sh` → ios, android, api): every new flow on iPhone 17 Pro + Pixel8_API34 × light + dark. Welcome screens once at large font and once on a foldable (unfolded).
- **Design check:** `s-welcome-1`, `s-welcome-2`, `s-welcome-3`, `s-save-progress`, `s-create-account`, `s-sign-in`, and `s-account` (partial: only the sign-in rows + Sign out). Planned intentional mismatches: no Apple button on Android (if §8.1 stays), Forgot password hidden (§8.3), plain-styled IdP buttons until the official assets come in M19, welcome-2 Rex mock content is static.
- **Done-when demo:** `./scripts/dev-up.sh` → app → Get started (guest) → note the UID → Profile → Save your progress → Continue with Google → Emulator account → same UID shown → `psql … select id, auth_provider, email from identity.users` shows that UID with `google`. Screenshots and recording go in `e2e/artifacts/`.

## 11. Risks and rules
- **Native SDKs might reject the JSON fake id_token.** Step 3 de-risks this before any app work, with a known fallback.
- **The iOS SDK might reject a fake API key format.** Fall back to a clearly marked 39-character placeholder.
- **firebase-admin pulls Guava/gRPC/Jackson** and could clash with Ktor/Exposed: check `dependencyInsight`; use the slim artifacts if needed.
- **Kotlin/Native unhosted Keychain tests** may fail (`-34018`): move them to `iosAppTests`.
- **The rate limiter is per instance** and Ktor keeps its key map in memory. Fine locally; noted for M19.
- **Rules that apply:** never edit V001/V002 or `6-openapi.yaml`; existing error codes only; UTC Instants; strings in resources; TestIds; orange only for Start/Complete; local-only (cloud parts → M19); one commit per step; no Claude attribution lines; E2E only for what changed.

## 12. Out of scope
Onboarding questions and the full Profile/`s-account` (M04). `PATCH /v1/me/profile` (M04). Uploading guest workouts after an account switch (M06). Email verification and password-reset emails (M15). The delete-account UI, hard-delete job, 30-day guest cleanup and idempotency purge (M17/worker). Real Google/Apple/App Check providers (M19). Push tokens (M14). Access/credits logic beyond the static default (M08/M09). Passkeys (V2).

## 13. How it works: learn this

**Simple.** Firebase is the bouncer that gives every visitor a wristband (the **UID**) the moment they walk in, even a guest. "Saving your progress" adds your name to the *same* wristband instead of handing you a new one, so nothing has to move. Every time the app talks to our server it shows a short-lived pass (the **ID token**, valid for one hour). The server checks the pass's signature with the Admin SDK and reads the UID from it. It never believes a UID the app types itself.

```
App ──signInAnonymously──▶ Firebase (emulator :9099) ── UID u1
App ──POST /v1/me  Bearer <token u1>──▶ Ktor ──verify──▶ users(u1, anonymous)
App ──link(Google cred)──▶ Firebase ── still u1 (now has google identity)
App ──force-refresh token──▶ POST /v1/me ──▶ users(u1, google, email)   ← same row
```

Android analogy: `AuthGateway` is like a Repository interface that Hilt binds to two implementations. Here Koin binds it to the Firebase Android SDK on Android and to a Swift class on iOS. The shared `AuthStore`/`SessionStore` are your ViewModel logic, written once.

**Technical.**
- **Anonymous auth / `linkWithCredential`**: upgrades a user in place. The UID stays the same.
- **ID token**: a JWT. Its `firebase.identities` claim lists the linked providers.
- **Admin SDK `verifyIdToken`**: checks the signature, expiry and audience. In emulator mode it accepts unsigned tokens, which is why the prod guard exists.
- **App Check**: a second token that proves the request came from the real app. *Monitor mode* = log it, don't block.
- **Idempotency-Key**: the client sends a UUID; the server stores the response for 24 h and replays it, so a retried DELETE doesn't run twice.
- **Ktor `Authentication` / `RateLimit` plugins**: like OkHttp interceptors, but on the server.
- **Keychain / Android Keystore**: hardware-backed secret storage. On iOS the Keychain survives an uninstall, which is why we wipe it on the first run.

**Takeaways:**
1. The server trusts only the verified token, never the body.
2. After a link, refresh the token before telling the server.
3. Fakes in tests, plus one real-emulator test, give speed *and* confidence.

## 14. Efficiency
The OpenAPI and `docs/text` greps plus the design-HTML extraction cost the most. A brief that pasted the M02 OpenAPI/DB snippets, or a pre-extracted `docs/design/screens/*.txt`, would cut about 40% of the reading.

## Decisions (the owner, 2026-11-18) — override section 8
1. **Sign in with Apple on Android: add it now** (not M19). Use Firebase's web-based `OAuthProvider("apple.com")` flow on Android (no Apple SDK); in dev it runs against the Auth emulator's fake flow, like Google. Add to steps 9–10 (button, adapter, tests) and step 13 (E2E on Android). Real Apple Services ID / keys stay in M19.
2. **Wrong-password message: generic hint** — "Wrong email or password. If you signed up with Google or Apple, use that button." Keep email-enumeration protection on. Show the specific "you signed up with X" banner only when the SDK itself returns account-exists-with-different-credential.
3. **"Forgot password?": hidden until M15** — listed as an intentional design mismatch.
4. **Re-consent on policy change: yes** (the owner, 2026-11-18) — when the health-data (`health_ai`) policy version changes, users must consent again; M04 adds the policy-version constant and the check.
5. **Blocked users may still delete their account** (GDPR right to erasure).
