# How it all works - the whole YeahBuddy system in one guide

Read this when you want the **big picture of the code that exists today** (M01 to M05). It is organised by *how the system works*, not by milestone. Open Android Studio next to it and click every path.

All paths are relative to the repo root `yeahbuddy/`. Links in this file are relative to `docs/learn/`, so they open from here.

**Contents:** 1 Big picture - 2 How KMP ties it together - 3 Layers inside the apps - 4 Layers inside the server - 5 Features end to end (shared / Android / iOS / server) - 6 Data map - 7 System design (built) - 8 Planned M06 sync (not built) - 9 Libraries and tools per layer - 10 Commands per task - 11 Tests - 12 Where to start reading - 13 What is not built yet.

**Android words you already know, and our twins:**

| You know (Android) | We use | One line |
|---|---|---|
| Room | SQLDelight | SQL files in, typed Kotlin out. Same SQLite file. |
| Hilt | Koin | Dependency injection, but plain Kotlin DSL (no code generation). |
| Retrofit | Ktor client (`ApiClient`) | One class, one method per endpoint. |
| ViewModel | **Store** | A plain Kotlin class with a `StateFlow<UiState>`. Lives in `shared/`. The Android `ViewModel` just wraps it. |
| WorkManager queue | **outbox** table | "Things to send later." Saved in the same SQLite transaction as the change. |
| EncryptedSharedPreferences | `SecureStore` | Keystore on Android, Keychain on iOS. |
| SharedPreferences | `AppSettings` | Plain key-value. Never for secrets. |

---

## 1. The big picture

```
 ┌──────────────────────┐          ┌──────────────────────┐
 │  Android app         │          │  iOS app             │
 │  androidApp/         │          │  iosApp/             │
 │  Compose + ViewModel │          │  SwiftUI + @Observable│
 └──────────┬───────────┘          └──────────┬───────────┘
            │   both call the SAME Kotlin code│
            └──────────────┬──────────────────┘
                 ┌─────────▼──────────┐
                 │  shared/  (KMP)    │  Stores, Repositories, rules,
                 │  commonMain        │  SQLDelight DB, Ktor ApiClient,
                 │  + androidMain     │  Koin graph, DTOs
                 │  + iosMain         │
                 └───┬──────────┬─────┘
     local SQLite    │          │  HTTPS + Firebase ID token
  (yeahbuddy.db,     │          ▼
   SecureStore,      │   ┌─────────────────┐   sign-in    ┌──────────────────┐
   AppSettings)      │   │ Ktor API :8080  │◄────────────►│ Firebase Auth     │
                     │   │ server/api      │  verify ID   │ emulator :9099    │
                     │   └───────┬─────────┘  token       └──────────────────┘
                     │           │ SQL (role app_api)              ▲
                     │           ▼                                 │ Google sign-in
                     │   ┌─────────────────┐  SQL (role app_admin) │ + ID token
                     │   │ Postgres 16     │◄───────────┐          │
                     │   │ (Docker :5432)  │            │   ┌──────┴───────────┐
                     │   └─────────────────┘            └───┤ Admin panel :8090│
                     │                                      │ Ktor + htmx      │
        GET /media/* │   ┌─────────────────┐  writes images │ server/admin     │
        (images)  ◄──┴───┤ media folder    │◄───────────────┤                  │
                         │ infra/local/media│               └──────────────────┘
                         └─────────────────┘
   static pages: web/ (landing, privacy, terms, delete-account)   worker :8091 (empty shell)
```

One paragraph per box.

**Android app** - `androidApp/`. Jetpack Compose screens, thin `ViewModel`s, a Firebase adapter and the Android-only bits (rest-timer foreground service). Three flavors `dev`, `staging`, `prod` (`androidApp/build.gradle.kts`); `dev` talks to `http://10.0.2.2:8080` (the emulator's name for your Mac). Start it with `./scripts/run-android.sh` (boots `Pixel8_API34`, installs, opens) or the Run button in Android Studio.

**iOS app** - `iosApp/`. SwiftUI views and `@Observable` models. The Xcode project is *generated* from `iosApp/project.yml` by XcodeGen. Start it with `./scripts/run-ios.sh` or from Xcode.

**Shared module** - `shared/`. One Kotlin codebase compiled three ways: an Android library, an iOS framework called `Shared`, and a JVM jar (the server reuses its DTOs and rules). Section 2 explains how.

**API server** - `server/api` (+ `server/core`, `server/modules/identity`, `server/modules/catalog`). Ktor on port 8080. What the phones call: `/v1/me*`, `/v1/catalog`, `/v1/config`, `/media/*`, `/healthz`, `/readyz`.

**Postgres** - Docker container from `infra/local/docker-compose.yml` (image `pgvector/pgvector:pg16`). Tables are created by Flyway migrations in `server/migrations/`.

**Firebase Auth emulator** - Docker container, port 9099 (UI on 4000). Locally there is no real Firebase project. The emulator pretends to be Google's sign-in so "Continue with Google" works offline.

**Admin panel** - `server/admin`. A separate Ktor service on port 8090 that renders HTML and uses htmx for partial updates. It is where the owner edits exercises and programs. It uses its **own** DB role (`app_admin`) on the **same** Postgres.

**Worker** - `server/worker`, port 8091. Only `/healthz` today (`server/worker/src/main/kotlin/app/yeahbuddy/server/worker/Application.kt`). Real jobs come later.

**Static web** - `web/` (`index.html`, `privacy.html`, `terms.html`, `support.html`, `delete-account.html`). Plain files, served by any file server. Playwright tests them.

**Media folder** - `infra/local/media/exercises/...`. Exercise images. The API serves them at `/media/*` in local/dev only (`server/api/src/main/kotlin/app/yeahbuddy/server/routes/MediaRoutes.kt`); the admin writes them (`server/admin/src/main/kotlin/app/yeahbuddy/server/admin/MediaUploadRoutes.kt`).

**Local Docker stack** - one command starts the lot:

```sh
./scripts/dev-up.sh          # Docker (Postgres, Firebase emulator, Mailpit) + API :8080 + admin :8090
./scripts/dev-up.sh --stop   # stops the two servers it started (Docker keeps running)
```

What the script does: `docker compose up -d --wait`, checks the DB roles exist, then runs `./gradlew :server:api:run` and `:server:admin:run` in the background, waiting for each `/readyz`. Logs: `build/dev/server.log`, `build/dev/admin.log`. Docker also gives you Mailpit (:8025, a fake inbox) and Adminer (:8081, a web SQL browser).

---

## 2. How KMP ties it together

This is the part that is new to you, so we go slowly.

### 2.1 One module, three outputs

`shared/build.gradle.kts` declares targets: Android, `iosArm64` + `iosSimulatorArm64`, and JVM. Code lives in **source sets**:

| Folder | Compiled for | What goes here |
|---|---|---|
| `shared/src/commonMain` | everything | 95% of the code: Stores, Repositories, rules, `ApiClient`, DTOs, `.sq` files |
| `shared/src/androidMain` | Android only | Keystore `SecureStore`, OkHttp engine, asset snapshot reader |
| `shared/src/iosMain` | iOS only | Keychain `SecureStore`, Darwin engine, bundle snapshot reader, Koin accessors for Swift |
| `shared/src/jvmMain` | JVM (tests, server) | in-memory stand-ins |

### 2.2 expect / actual - "an interface the compiler checks"

Common code *declares* what it needs. Each platform *provides* it. Real examples:

```kotlin
// shared/src/commonMain/kotlin/app/yeahbuddy/platform/CurrentYear.kt
internal expect fun localCalendarYear(): Int

// shared/src/androidMain/kotlin/app/yeahbuddy/platform/CurrentYear.android.kt
internal actual fun localCalendarYear(): Int = Year.now().value

// shared/src/iosMain/kotlin/app/yeahbuddy/platform/CurrentYear.ios.kt   (uses NSCalendar)
internal actual fun localCalendarYear(): Int = ...
```

The big one is the whole platform bundle:

```kotlin
// shared/src/commonMain/kotlin/app/yeahbuddy/di/SharedModule.kt
internal expect val platformModule: Module   // HttpClientEngine, SqlDriver, Settings, SecureStore, DeviceInfo, CatalogSnapshotSource
```

| | Android (`androidMain/.../di/PlatformModule.android.kt`) | iOS (`iosMain/.../di/PlatformModule.ios.kt`) |
|---|---|---|
| HTTP engine | `OkHttp.create()` | `Darwin.create()` (NSURLSession) |
| SQLite driver | `AndroidSqliteDriver(..., "yeahbuddy.db")` | `NativeSqliteDriver(..., "yeahbuddy.db")` |
| `Settings` (AppSettings) | `SharedPreferencesSettings` | `NSUserDefaultsSettings` |
| `SecureStore` | `keystoreSecureStore(...)` (AES-GCM, key in Keystore) | `keychainSecureStore()` |
| catalog snapshot | `AssetCatalogSnapshot` (Android assets) | `BundleCatalogSnapshot` (app bundle) |

Android analogy: it is like binding an interface in a Hilt `@Module` per build variant, except the compiler *forces* each platform to provide it.

The second way to reach platform code is an **interface with the app implementing it**. Example: `RestAlarm` (`shared/src/commonMain/kotlin/app/yeahbuddy/platform/RestAlarm.kt`). Shared code decides *when* a rest ends. Android implements it with `AndroidRestAlarm`; iOS with Swift class `IosRestAlarm`. Same for `AuthGateway` (Firebase): Android `FirebaseAuthGateway`, iOS `FirebaseAuthBridge.swift` through `IosAuthGateway`.

### 2.3 How the iOS app gets the shared code

1. `shared/build.gradle.kts` builds a **static framework named `Shared`** (`baseName = "Shared"`).
2. `iosApp/project.yml` has a *pre-build script* that runs `./gradlew :shared:embedAndSignAppleFrameworkForXcode` before Swift compiles. The framework lands in `shared/build/xcode-frameworks/<config>/<sdk>` (a `FRAMEWORK_SEARCH_PATHS` entry points there) and is linked with `-framework Shared`.
3. Swift does `import Shared` and sees Kotlin classes as Swift classes.
4. The **SKIE** Gradle plugin (`alias(libs.plugins.skie)`) improves the Kotlin-to-Swift bridge:

| Kotlin | Swift (after SKIE) |
|---|---|
| `StateFlow<T>` | `AsyncSequence` - `for await x in store.state { ... }` |
| `suspend fun f()` | `async throws` function - `try await store.f()` |
| `sealed interface SessionState` | a Swift `enum` you can `switch` on (`case .ready(let account)`) |

Why the XcodeGen/Gradle dance: Xcode cannot compile Kotlin. Gradle builds a binary and Xcode links it.

### 2.4 Koin: Android vs iOS

One graph for both: `shared/src/commonMain/kotlin/app/yeahbuddy/di/SharedModule.kt`, function `sharedModules(env, authModule)`. It says things like:

```kotlin
single { SessionStore(auth = get(), account = get(), settings = get(), secureStore = get(), afterSync = getAll()) }
factory { ExerciseListStore(repo = get()) }       // a NEW store each time someone asks
```

`single` = one instance for the app. `factory` = a new one per request (per screen).

| | Android | iOS |
|---|---|---|
| Start Koin | `androidApp/src/main/kotlin/app/yeahbuddy/android/YeahBuddyApp.kt` (`startKoin { modules(sharedModules(env, FlavorAuth.module(...)) + androidModule + restAlarmModule) }`) | `iosApp/iosApp/App/YeahBuddyApp.swift` calls `IosKoinKt.setUpKoin(env:auth:idp:restAlarm:)` from `shared/src/iosMain/kotlin/app/yeahbuddy/di/IosKoin.kt` |
| Get a Store | `viewModelOf(::TodayViewModel)` in `androidModule`; Compose calls `koinViewModel()` | Swift cannot use Kotlin's `get<T>()`, so `IosKoin.kt` exposes plain functions: `IosDependencies.shared.sessionStore()`, `.exerciseListStore()`, `.activeWorkoutStore()`. Profile/onboarding ones are in `shared/src/iosMain/kotlin/app/yeahbuddy/di/IosProfileDependencies.kt` |
| Platform override | `restAlarmModule` listed last: a later definition of the same type wins | `alarmModule(restAlarm)` does the same |

The shared graph has a safe default `NoopRestAlarm`; each app overrides it. `shared/src/jvmTest/kotlin/app/yeahbuddy/di/KoinModulesCheckTest.kt` checks the graph resolves.

### 2.5 How Swift watches a Kotlin StateFlow

```swift
// iosApp/iosApp/Root/RootModel.swift
extension SessionStore: SessionSource {
    func observeStates(_ onState: (SessionState) -> Void) async {
        for await newState in state { onState(newState) }   // `state` is a Kotlin StateFlow
    }
    func signOutAndWait() async { try? await store.value.signOut() }  // Kotlin `suspend` = Swift `async`
}
```

The `@Observable` model stores the latest state; SwiftUI re-renders when it changes. The view starts the loop in `.task { await model.observe() }` (cancelled when the view goes away). Each model talks to a small Swift `protocol` (e.g. `SessionSource`, `TodayStateSource`, `ActiveWorkoutSource`) and the Kotlin Store *conforms* to it in an extension. Tests swap a Swift fake - like handing a fake repository to a ViewModel.

Android uses `collectAsStateWithLifecycle()` on the same `StateFlow`.

---

## 3. The layers inside the apps

```
 Screen (Compose / SwiftUI)             draws state, sends taps
        │  state in, events out
 Android ViewModel / iOS @Observable    thin wrapper: forwards calls, owns lifecycle
        │
 Store  (shared)   StateFlow<UiState>   all screen logic
        │
 Repository (shared)                    rules + where the data lives
   ├─ SQLDelight DB  (yeahbuddy.db)     catalog, workouts, outbox
   ├─ SecureStore                       secrets, health cache
   ├─ AppSettings                       small flags, pending consents
   └─ ApiClient (Ktor)                  HTTP with Firebase ID token
```

### 3.1 One tiny real example - the server card on Today

**Store** (all logic): `shared/src/commonMain/kotlin/app/yeahbuddy/today/TodayStore.kt`

```kotlin
class TodayStore(private val config: ConfigRepository, private val showServerVersion: Boolean,
                 private val scope: CoroutineScope = MainScope()) {
    private val _state = MutableStateFlow(TodayState())
    val state: StateFlow<TodayState> = _state.asStateFlow()
    fun refresh() { refreshJob?.cancel(); ...; refreshJob = scope.launch { ... config.fetchConfig() ... } }
}
```

**Android ViewModel** (`androidApp/.../ui/today/TodayViewModel.kt`): 5 lines. It builds the store with `viewModelScope` so work is cancelled with the screen.

```kotlin
class TodayViewModel(config: ConfigRepository, env: AppEnvironment) : ViewModel() {
    private val store = TodayStore(config, env.showsServerVersion, viewModelScope)
    val state: StateFlow<TodayState> = store.state
    fun refresh() = store.refresh()
}
```

**Compose** (`androidApp/.../ui/today/TodayScreen.kt`): `TodayRoute` gets the ViewModel with `koinViewModel()`, collects `state`, and calls `TodayScreen(state, onRefresh, ...)` - pure UI, easy to preview.

**iOS** (`iosApp/iosApp/Today/TodayModel.swift` + `TodayView.swift`): `@Observable final class TodayModel` holds `state`, `observe()` loops over the Kotlin `StateFlow`. `TodayView` reads `model.server`.

**Repository** (`shared/src/commonMain/kotlin/app/yeahbuddy/repository/ConfigRepository.kt`) calls `ApiClient.getConfig()` -> `GET /v1/config` -> `server/api/src/main/kotlin/app/yeahbuddy/server/routes/ConfigRoutes.kt`.

### 3.2 The three kinds of local storage

| Class | Where | Use |
|---|---|---|
| SQLDelight `YeahBuddyDatabase` | `shared/src/commonMain/sqldelight/app/yeahbuddy/db/` (`Catalog.sq`, `Workout.sq`, `Training.sq`; migrations `1.sqm`, `2.sqm`) | catalog, workouts, outbox. Like Room. A change to a table = a new `N.sqm`, like a Room `Migration`. |
| `SecureStore` (`shared/.../security/SecureStore.kt`) | Keystore / Keychain | secrets and health data cache. Keys start with `user.` for per-user values. |
| `AppSettings` (`shared/.../settings/AppSettings.kt`) | SharedPreferences / UserDefaults | flags like `welcomeSeen`, `onboardingPending`, appearance, queued consents |

### 3.3 `ApiClient` (the Retrofit)

`shared/src/commonMain/kotlin/app/yeahbuddy/network/ApiClient.kt`. One method per endpoint, always returns `ApiResult<T>` (`Ok` or `Failure`), never throws for HTTP/network problems.

```kotlin
suspend fun upsertMe(request: UpsertMeRequest): ApiResult<MeResponse> =
    call(build = { base -> jsonBody(HttpMethod.Post, base + "v1/me", request) }) { it.body() }
```

The private `call()` does the plumbing: adds `Authorization: Bearer <Firebase ID token>`, `X-Platform`, `X-Client-Version`; on 401 `unauthenticated` it refreshes the token **once** and retries (like an OkHttp `Authenticator`); maps failures: network -> `AppError.Offline`, error status -> `AppError.Api(code, message, requestId)`. The token comes from `TokenProvider` (= `AuthGateway`).

---

## 4. The layers inside the server

```
HTTP request
   │ plugins (every service):  request id, JSON, error shape, security headers, body limit, CORS
   ▼
Route            server/modules/identity/.../IdentityRoutes.kt     only HTTP: read body, call, respond
   │  authenticatedUser { }  =  App Check -> Firebase ID token -> per-user rate limit
   ▼
Service          .../IdentityService.kt                            rules, validation, status checks
   ▼
Repository       .../IdentityRepository.kt                         Exposed (Kotlin SQL DSL) + transactions
   ▼
Postgres         schemas: identity, catalog, admin, ops, memory
```

Compare with Android: route = Retrofit interface seen from the other side; service = use case; repository = DAO.

Where is what:

| Folder | Holds |
|---|---|
| `server/core` | things every service shares: auth plugin, errors, idempotency, health, DB connect (`server/core/src/main/kotlin/app/yeahbuddy/server/core/`) |
| `server/modules/identity` | accounts, consents, devices, profile, memories |
| `server/modules/catalog` | exercises, programs, publisher, media store |
| `server/api` | wires it: `server/api/src/main/kotlin/app/yeahbuddy/server/Application.kt` |
| `server/admin` | the admin panel |
| `server/migrations` | Flyway SQL only |

Note: the server **reuses the phone's DTOs**. `server/modules/identity/build.gradle.kts` has `api(project(":shared"))`, so `MeResponse`, `ConsentDto` and even `ProfileRules` (validation) are the same Kotlin classes on both sides. They cannot drift apart. (The catalog route skips the service layer: `CatalogRoutes.kt` -> `CatalogRepository` directly, because it only reads.)

### 4.1 Schemas and migrations (Flyway, `server/migrations/src/main/resources/db/migration/`)

One Postgres *schema* (a namespace, like a folder of tables) per module.

| Migration | What it adds |
|---|---|
| `V001__init.sql` | extensions (`citext`, `pgcrypto`, `vector`), schema `identity`, `identity.users` |
| `V002__roles.sql` | DB roles and their grants |
| `V003__identity_accounts.sql` | rest of `users`, plus `user_profiles`, `consents`, `devices`, `data_requests` |
| `V004__ops_idempotency.sql` | schema `ops`, `ops.idempotency_keys` |
| `V005__consent_age_confirmed.sql` | consent kind `age_confirmed` |
| `V006__catalog.sql` | schema `catalog`: `exercises`, `exercise_media`, `programs`, `program_items`, `catalog_versions` |
| `V007__admin.sql` | schema `admin`: `admin_users`, `admin_sessions`, `audit_log` |
| `V008__onboarding_profile.sql` | profile columns + CHECKs, schema `memory`, `memory.memories` |

Rule: **never edit a migration that ran**. Add `V009__...`. Flyway runs once per file and remembers in `flyway_schema_history`. Server start-up runs them (`server/core/src/main/kotlin/app/yeahbuddy/server/core/db/Database.kt`, as `app_owner`), then the pool logs in as the service's own role.

### 4.2 Roles - least privilege

Defined in `V002__roles.sql` and extended in later files.

| Role | Used by | Can |
|---|---|---|
| `app_owner` | Flyway only | DDL (create/alter tables) |
| `app_api` | API | read/write user rows; `REVOKE UPDATE, DELETE ON identity.consents` (V003) so consents are insert-only; no access to `admin` schema |
| `app_admin` | admin panel | write `catalog.*`, `admin.*`; only SELECT on `identity.users`; cannot delete exercises |
| `app_worker` | worker | like `app_api` |
| `app_privacy` | future erasure job | `DELETE` user rows, incl. `memory.memories` |
| `app_readonly` | you, for analysis | catalog only, no personal tables |

This is real security: even a bug in the admin panel cannot read health data or rewrite consents - the database says no.

### 4.3 Request pipeline pieces

| Piece | File | What it does |
|---|---|---|
| Auth plugin | `server/core/.../auth/AuthPlugin.kt` | `authenticatedUser { }` = App Check -> Firebase ID token -> `VerifiedUser` (`call.user`) -> rate limit. Any token problem = 401 `unauthenticated`. The token is never logged. |
| ID token check | `.../auth/FirebaseIdTokenVerifier.kt`, `FirebaseAdmin.kt` | verifies signature/expiry with the Firebase Admin SDK (emulator locally) |
| App Check | `.../auth/AppCheck.kt` | proves the request came from our real app. Modes `off` / `monitor` / `enforce`; locally **monitor** (logs `app_check=missing`, lets through) because real App Check needs a real Firebase project (M19) |
| Rate limit | `.../auth/RateLimits.kt` | 60 requests/min per user (429 + `Retry-After`); admin sign-in has a per-IP limit |
| Idempotency | `.../http/Idempotency.kt`, `ops/IdempotencyKeys.kt` | header `Idempotency-Key: <uuid>` on retryable writes (e.g. `DELETE /v1/me`). A repeat within 24 h replays the stored answer. Same key + different body = 409. Stored in `ops.idempotency_keys`. |
| Error shape | `.../http/ErrorResponse.kt`, `ApiException.kt` | always `{"error":{"code":"not_found","message":"...","requestId":"..."}}`. The phone parses exactly this in `ApiClient.apiError`. |
| Health | `.../http/HealthRoutes.kt` | `/healthz` = alive (never touches DB). `/readyz` = ready (checks DB, 503 when down). |
| Security headers | `.../http/Security.kt` | CSP `default-src 'none'`, no referrer, body limit, `X-Server-Version` header |

---

## 5. Features end to end, side by side

For each feature: an arrow trace, then a table: **Shared | Android | iOS | Server / DB**. Open the files in that order.

### 5.1 First launch, "Get started" as a guest

```
Welcome screen ──tap Get started──▶ SessionStore.getStarted()
   state = Ready(uid = null, guest)     ◀── app opens at once, even offline
   │
   ▼ signInAsGuest()
 AuthGateway.signInAnonymously()  ──▶ Firebase (emulator) creates an anonymous user
   │ ProfileRepository.onGuestCreated(uid)
   ▼ state = Ready(uid)
 sync(): AccountRepository.upsertMe() ─▶ ApiClient.upsertMe ──POST /v1/me──▶ API
                                         IdentityRoutes ─▶ IdentityService.upsertMe
                                         ─▶ IdentityRepository.upsertUser
                                         INSERT identity.users + identity.user_profiles
   ◀── 201 MeResponse ── registerDevice (POST /v1/me/devices) ── afterSync hooks
   ▼
 SessionStore.state = Ready  (onboardingPending = true, so onboarding shows first)
```

| | Files |
|---|---|
| **Shared** | `session/SessionStore.kt` (`getStarted`, `signInAsGuest`, `sync`; states `Loading / Welcome / Ready / NeedsConsent / NeedsSignIn`), `account/AccountRepository.kt` (`ApiAccountRepository.upsertMe`, `registerDevice`), `auth/AuthGateway.kt` (interface), `network/ApiClient.kt` (`upsertMe`), `settings/AppSettings.kt` (`welcomeSeen`, `onboardingPending`) |
| **Android** | `YeahBuddyApp.kt` (Koin), `MainActivity.kt` (hosts Compose), `ui/root/RootRoute.kt` + `RootViewModel.kt` (switch on `SessionState`), `ui/welcome/WelcomePager.kt` (the 3 pages), `auth/FirebaseAuthGateway.kt` (`signInAnonymously`), `auth/FirebaseSetup.kt` (dev: emulator, fake project `demo-yeahbuddy`) |
| **iOS** | `App/YeahBuddyApp.swift` (`@main`; configure Firebase, `FirstRunKeychainReset`, `setUpKoin`), `Root/RootModel.swift` (observes `SessionStore`), `Root/RootView.swift`, `Welcome/WelcomeView.swift`, `Auth/FirebaseAuthBridge.swift` (Firebase iOS SDK, callback style) <- called by `shared/src/iosMain/.../auth/IosAuthGateway.kt` |
| **Server / DB** | `server/modules/identity/.../IdentityRoutes.kt` (`post` on `/v1/me`), `IdentityService.upsertMe` (validates, keeps email only if verified or Google/Apple), `IdentityRepository.upsertUser` (`INSERT ... ON CONFLICT DO NOTHING` decides "created" atomically), tables `identity.users`, `identity.user_profiles` (V001, V003) |

Notes worth knowing:
- The **guest is created lazily**. Offline "Get started" keeps `uid = null` (a *local guest*); `SessionStore.retry()` (called when the app returns to the foreground by `LifecycleResumeEffect` in `RootRoute.kt`) makes the Firebase guest later. A guest can log workouts the whole time.
- iOS only: `iosApp/iosApp/Auth/FirstRunKeychainReset.swift` - the iOS Keychain survives uninstall, so on first run after install we sign out and wipe `SecureStore`. Android needs none: uninstall deletes Keystore keys.
- Swift cannot reliably implement Kotlin `suspend` functions, so the iOS bridge uses callbacks (`signInAnonymously(completion:)`) and `IosAuthGateway` wraps each into a suspend call.

### 5.2 Create account / link Google, then "One last step"

```
Save-progress sheet ─▶ AuthStore.continueWith(GOOGLE)
   IdpCredentialSource ─▶ AuthGateway.linkWithIdp()   (same Firebase uid, new provider)
   AuthStore.finish ─▶ SessionStore.onSignedIn(user)
        sync(forceRefreshToken = true) ── POST /v1/me ──▶ users.auth_provider='google', email set
        settle(): required consents known? no ─▶ state = NeedsConsent
   "One last step" screen ─▶ ConsentStore.accept() ─▶ SessionStore.acceptConsents()
        queue in AppSettings (pending_consents.<uid>) ─▶ PUT /v1/me/consents
        ─▶ IdentityService.recordConsents ─▶ INSERT identity.consents (one row per kind)
   state = Ready
```

| | Files |
|---|---|
| **Shared** | `auth/AuthStore.kt` (`continueWith`, `signInWith`, handles `CredentialInUse` / `EmailInUse` / offline), `auth/IdpCredentialSource.kt`, `session/SessionStore.kt` (`onSignedIn`, `settle`, `acceptConsents`, `queueAndSend`), `auth/ConsentStore.kt` (Continue needs 16+, Terms, Privacy), `account/AccountRepository.kt` (`SignUpConsents`, `PolicyVersions`, `queueConsents`, `sendPendingConsents`), `settings/AppSettings.kt` (`pendingConsents`, `consentedVersions`) |
| **Android** | `ui/auth/SaveProgressSheet.kt`, `CreateAccountScreen.kt`, `SignInScreen.kt`, `AuthViewModel.kt` (wraps `AuthStore`), `ConsentScreen.kt` + `ConsentViewModel.kt`, `auth/FirebaseAuthGateway.kt` (`linkWithIdp`), dev-only fake Google dialog `src/dev/.../auth/EmulatorAccountDialog.kt` |
| **iOS** | `Auth/AuthModel.swift`, `Auth/ConsentModel.swift`, `Auth/SaveProgressSheet.swift`, `CreateAccountView.swift`, `SignInView.swift`, `ConsentView.swift`, `Auth/FakeIdpCredentialSource.swift` + `EmulatorAccountPresentation.swift` (dev account picker) |
| **Server / DB** | `IdentityRoutes.kt` (`put("/consents")`), `IdentityService.recordConsents`, `IdentityRepository.recordConsents` (**insert only**), `Consents.kt` (table mapping), `identity.consents` (V003; `REVOKE UPDATE, DELETE` from `app_api`; `age_confirmed` added in V005) |

Why "insert-only"? For GDPR you must be able to show *what the user agreed to, when, to which text*. Every change is a **new row** with a `policy_version`. The *latest row per kind* is the current answer:

```
identity.consents:  user, kind=privacy, granted=true,  policy_version='privacy-2026-11', created_at
```

Bump a version in `PolicyVersions` and every user is asked again (`SignUpConsents.versionKey`). The queue exists so the tap never fails offline: the answer is saved on the phone first, sent when the server is reachable (`needsFreshToken` makes the retry use a fresh token so the server sees the new provider).

### 5.3 Onboarding, health consent (16+), profile, and withdrawal

This is the most security-sensitive flow. Body stats and injuries are **health data**.

```
Onboarding (6 questions) ─▶ OnboardingStore  ─▶ health consent screen (HealthConsentStore)
  "I agree" + 16+ box ─▶ ProfileRepository.recordHealthConsent(granted=true, confirmAge=true)
        queue in SecureStore  (user.profile_pending)  ──▶ requestFlush ──▶ flush()
   order is ALWAYS:  1) PUT /v1/me/consents  (health_ai + age_confirmed)
                     2) PATCH /v1/me          (units)
                     3) PATCH /v1/me/profile  (goal, ... height, weight, injuries)
 server, ONE transaction for step 3:
   lockProfile()  = SELECT ... FOR UPDATE on user_profiles row
   HealthAiConsent.isCurrent(tx, uid)?  latest health_ai row granted AND version == "health-ai-2026-11"
        no  ─▶ 403 consent_required, nothing written
        yes ─▶ UPDATE user_profiles; replace injuries in memory.memories
 Withdrawal (Profile ▸ Privacy switch off):
   recordHealthConsent(granted=false) ─▶ PUT consents ─▶ server: lockProfile, INSERT row,
   wipeHealthData(): DELETE injury memories, NULL height/weight/birth_year/sex
```

| | Files |
|---|---|
| **Shared** | `onboarding/OnboardingStore.kt` (questions, `finish()`), `onboarding/OnboardingGate.kt` (show onboarding instead of the app? show re-consent prompt?), `profile/HealthConsentStore.kt` (`agree`, `notNow`), `profile/ProfileRepository.kt` (cache + **upload queue**: `saveProfile`, `recordHealthConsent`, `flush`, `sendConsents`/`sendUnits`/`sendPatch`, `afterSync`, `onUserForgotten`), `profile/ProfileStore.kt` (`withdrawHealthConsent`), `profile/ProfileRules.kt` (validation, `touchesHealthData`), `profile/BodyMap.kt` (joint table), `profile/BodyUnits.kt` (kg/lb, cm/ft-in), `settings/AppearanceStore.kt` |
| **Android** | `ui/onboarding/OnboardingRoute.kt`, `OnboardingViewModel.kt`, `ChoiceSteps.kt`, `ScheduleStep.kt`, `InjuriesStep.kt`, `BodyMapCanvas.kt` (Canvas + 48 dp toggles), `BodyStatsStep.kt`; `ui/consent/HealthConsentScreen.kt` + `HealthConsentViewModel.kt`; `ui/profile/ProfileScreen.kt`, `PrivacyDetail.kt`, `BodyStatsDetail.kt`, `ProfileViewModel.kt`; theme from `MainActivity.kt` + `ui/theme/YeahBuddyTheme.kt` |
| **iOS** | `Onboarding/OnboardingGateModel.swift`, `OnboardingModel.swift`, `OnboardingView.swift`, `OnboardingSteps.swift`, `BodyMapView.swift`; `Consent/HealthConsentModel.swift` + `HealthConsentView.swift`; `Profile/ProfileModel.swift`, `ProfileView.swift`, `PrivacyDetailView.swift`, `BodyStatsEditor.swift`; `App/AppearanceController.swift` (sets each window's `overrideUserInterfaceStyle`); Koin accessors `shared/src/iosMain/kotlin/app/yeahbuddy/di/IosProfileDependencies.kt` (called from `App/YeahBuddyApp.swift`) |
| **Server / DB** | `IdentityRoutes.kt` (`patch("/profile")`), `IdentityService.updateProfile`, `IdentityRepository.updateProfile` / `lockProfile` / `replaceOnboardingInjuries` / `wipeHealthData`, **`HealthAiConsent.kt`** (the one check every future health reader must call), `UserProfiles.kt`, `Memories.kt`, tables `identity.user_profiles`, `memory.memories` (V008) |

Key ideas, one by one:

1. **The server is the bouncer.** The UI hides things, but the *server* refuses health writes without a current consent. The check is in the same transaction as the write (`IdentityRepository.updateProfile`):

   ```kotlin
   val locked = lockProfile(uid, now)                       // SELECT ... FOR UPDATE
   val consentCurrent = HealthAiConsent.isCurrent(this, uid)
   if (health && !consentCurrent) return@inTransaction ProfileUpdateOutcome.ConsentRequired
   ```

   The row lock matters: without it a *withdraw* and a *PATCH* racing could leave health data behind. Withdrawal (`recordConsents`) takes the same lock first.
2. **"Current" means current text.** `HealthAiPolicy.VERSION = "health-ai-2026-11"` (`shared/.../model/account/ConsentDto.kt`). An older grant is kept as history but does not count; the data stays stored, hidden, until the user re-consents.
3. **16+ is enforced twice**: UI checkbox, and the server rejects a `health_ai` grant without `age_confirmed` (`ConsentsOutcome.AgeNotConfirmed` -> 403).
4. **Never in logs.** `IdentityService.updateProfile` logs `profile_update=ok uid=... health=true`, never a value.
5. **Encrypted on the phone.** The profile cache and pending upload live in `SecureStore` (keys `user.profile`, `user.profile_pending`), not in `AppSettings`.
6. **The queue = a one-job WorkManager.** `ProfileRepository` keeps one `PendingProfileUpload`, retries after the next sync, and uses a **session generation** number so an upload that finishes after sign-out is ignored. A local guest's answers are adopted only by *that guest's own* anonymous account (`takeOver`).
7. **Soft failure handling**: 403 drops the health part and sends the rest; 400 drops the bad patch (retrying cannot help) and reports `ProfileUploadRejected` to the crash reporter without values.

### 5.4 Exercise library - snapshot, delta sync, images

```
first start:  catalog-snapshot.json (in the app, 876 exercises, version 1)
   ExerciseListStore.init ─▶ CatalogRepository.seedIfNeeded() ─▶ apply(delta, since=0)   ONE transaction
   grid reads SQLite only (works offline)
then:         ExerciseListStore.startRefresh() ─▶ CatalogRepository.refresh()
   ApiClient.getCatalog(since = local version, etag)
       GET /v1/catalog?since=N   If-None-Match: "catalog-7-5"
   server: since == latest ?  ─▶ 304 (no rows read)   else  CatalogRepository.delta(since) ─▶ 200 + ETag
   phone: 304 ─▶ UP_TO_DATE;  200 ─▶ apply(delta) in one transaction, save version + etag
images:  path "exercises/x/0.jpg" ─▶ MediaUrlResolver ─▶ http://.../media/exercises/x/0.jpg
         Android Coil AsyncImage (disk cache)   iOS URLSession + URLCache
```

| | Files |
|---|---|
| **Shared** | `catalog/CatalogRepository.kt` (`seedIfNeeded`, `refresh`, `apply`, `observeExercises`), `catalog/CatalogSnapshotSource.kt` (interface), `catalog/ExerciseListStore.kt` (search + filters done in SQL), `catalog/ExerciseDetailStore.kt`, `catalog/MediaUrlResolver.kt`, `model/catalog/CatalogDeltaDto.kt`, `sqldelight/.../Catalog.sq` (`catalog_exercise`, `catalog_exercise_media`, `catalog_program`, `catalog_program_item`, `catalog_state`), `network/ApiClient.kt` (`getCatalog`, `CatalogFetch.Updated / NotModified`), bundled file `shared/catalog/catalog-snapshot.json` |
| **Android** | `ui/exercises/ExercisesPane.kt` (list-detail layout), `ExerciseListScreen.kt`, `ExerciseDetailScreen.kt`, `ExercisesViewModel.kt`, `ExerciseDetailViewModel.kt`, `ExerciseVisuals.kt` (`ExercisePhoto` = Coil `AsyncImage` over a placeholder), `shared/src/androidMain/.../catalog/AssetCatalogSnapshot.kt` (reads Android assets) |
| **iOS** | `Exercises/ExerciseListModel.swift`, `ExerciseListView.swift`, `ExerciseDetailModel.swift`, `ExerciseDetailView.swift`, `ExercisePhoto.swift` (own `URLSession` + `URLCache`, `returnCacheDataElseLoad`), `shared/src/iosMain/.../catalog/BundleCatalogSnapshot.kt` (reads the app bundle; listed in `iosApp/project.yml`) |
| **Server / DB** | `server/api/.../routes/CatalogRoutes.kt` (ETag `"catalog-<latest>-<since>"`, `Cache-Control: private, no-cache`, gzip), `server/modules/catalog/.../CatalogRepository.kt` (`latestVersion`, `delta`), `MediaRoutes.kt` (`/media/*`, local/dev only), tables `catalog.exercises`, `exercise_media`, `catalog.catalog_versions` (V006) |

How it works, simply:

- The **catalog version** is a number that goes up on every Publish. The phone stores the last version it has (`catalog_state`). "Delta" = everything published or hidden after that number. `since=0` = everything.
- **ETag** = a label for "this exact answer". The phone sends it back in `If-None-Match`. If nothing changed the server answers `304 Not Modified` with no body, and reads no rows.
- `apply()` writes in **one SQLite transaction**: a crash in the middle leaves the old catalog intact (same promise as a Room `@Transaction`).
- On a full replace, exercises that a workout used are **hidden, not deleted**, so old workouts keep their names.
- A **local guest has no uid**, so `CatalogAccess` says no to the network call (`GET /v1/catalog` needs an account) and the guest uses the bundled snapshot only.
- Images: the DB stores only the *path*; `MediaUrlResolver` adds the base URL. Moving images to a CDN later changes one string, not any row.

### 5.5 Admin panel - edit, Publish, and the phone picks it up

```
Browser ─▶ /login (Google popup via Firebase JS SDK, login.js) ─▶ POST /session {ID token}
   checks: token valid, provider google.com, email verified, auth_time < 5 min, active admin_users row
   ─▶ server-side session (cookie __Host-yb_admin, only the SHA-256 stored)  ─▶ /mfa (TOTP code)
   requireAdmin(): cookie ok + TOTP done + role
Edit exercise ─▶ POST /exercises/{id}  (X-CSRF-Token header, Origin check)
   ExerciseService.save: row lock + updated_at check ─▶ changed keys go to  catalog.exercises.pending (jsonb)
   adminAction { }  = change + audit_log row in ONE transaction
Publish ─▶ POST /publish ─▶ CatalogPublisher.publishInCurrentTransaction
   pg_advisory_xact_lock ─▶ INSERT catalog_versions ─▶ lock rows with pending ─▶ copy pending into columns,
   stamp catalog_version = N, clear pending ─▶ audit_log "catalog.publish"
Phone: next ExerciseListStore refresh ─▶ GET /v1/catalog?since=N-1 ─▶ delta contains the edit ─▶ grid updates
```

| | Files |
|---|---|
| **Admin server** | entry `server/admin/src/main/kotlin/app/yeahbuddy/server/admin/Application.kt` (route list), sign-in `AdminAuth.kt` + `LoginPages.kt` + `static/login.js`, 2FA `MfaPages.kt` + `Totp.kt`, sessions `AdminSessions.kt`, CSRF `Csrf.kt`, audit `AdminAction.kt` + `AuditPages.kt`, first admin `Bootstrap.kt`, HTML shell `Layout.kt` (kotlinx.html, everything escaped, no inline scripts), exercises `ExercisePages.kt` + `ExerciseService.kt`, images `MediaUploadRoutes.kt`, programs `ProgramPages.kt` + `ProgramService.kt`, publish `PublishPages.kt` |
| **Catalog module** | `server/modules/catalog/.../CatalogPublisher.kt`, `CatalogTables.kt`, `MediaStore.kt`, `LocalDiskMediaStore.kt` |
| **DB** | `V006__catalog.sql` (`pending` jsonb columns on `exercises` and `programs`), `V007__admin.sql` (`admin_users`, `admin_sessions`, `audit_log`; the audit table refuses UPDATE/DELETE) |
| **Phone side** | shared `catalog/CatalogRepository.kt`, `program/ProgramListStore.kt` (its `init` calls `catalog.refresh()` quietly); Android `ui/exercises/*`, `ui/workout/ProgramListScreen.kt`, `ProgramDetailScreen.kt`, `ProgramsViewModel.kt`; iOS `Exercises/*`, `Workout/ProgramListView.swift`, `ProgramDetailView.swift`, `ProgramModels.swift` |

Why a `pending` column? Phones must keep seeing the **published** values until the admin clicks Publish. So a change to a published row is stored as `{"name": "Bent-over row"}` in `pending`; Publish copies it into the real columns. A never-published **draft** is edited in its columns directly. "Hidden" is a status, not a delete: hidden rows still go to phones so they can remove them.

Why the advisory lock? Two Publish clicks must run one after the other, so versions commit in order and a phone at `?since=N` can never miss a late version.

Security layers on the admin (each one blocks a different attack):

| Layer | Stops |
|---|---|
| Google-only + verified email + fresh sign-in (`auth_time` < 5 min) | stolen old token |
| TOTP second step (`Totp.kt`, 30 s code, works once, 5 wrong = locked 15 min) | stolen laptop session |
| Cookie `__Host-yb_admin`, 8 h absolute, DB-stored hash | cookie theft from a DB leak |
| CSRF: exact `Origin` + `X-CSRF-Token` HMAC | another site posting as the admin |
| `adminAction { }` (change + audit row together) | changes with no history |
| DB role `app_admin` | admin code reading user data |

**Programs** work the same way (`ProgramService.kt`): one row per variant (gym / home dumbbells / bodyweight), items (sets, rep range, rest) replaced from `pending.items` at Publish. On the phone they arrive in the same delta (`catalog_program`, `catalog_program_item`) and show on the Workouts tab > Programs. The bundled snapshot has **0 programs** today; the owner writes them in the admin panel.

### 5.6 Workout logging (offline) - the biggest feature

```
Start ─▶ ActiveWorkoutStore.startEmpty() / startProgram(id)
        ─▶ WorkoutRepository.start(): ONE transaction: workout + exercises + planned sets (+ outbox rows)
           planned weights come from ProgressionRule.suggest(history)
Tap "Complete set" ─▶ ActiveWorkoutStore.onCompleteSet() ─▶ WorkoutRepository.completeSet(setId)
   ONE SQLite transaction:
      UPDATE workout_set completed_at         ┐
      INSERT outbox row (workout_set, upsert) ┘  "row X of table Y changed"
      PrDetector.detect(...)  -> mark is_pr, INSERT personal_record + outbox
      startRest(): save rest_ends_at in active_session
   ─▶ ActiveWorkoutStore.scheduleAlarm(restEndsAt) ─▶ RestAlarm.schedule(...)
        Android: AndroidRestAlarm ─▶ RestTimerService (foreground) + AlarmManager backup
        iOS:     IosRestAlarm ─▶ one UNUserNotificationCenter request ("rest-timer")
   UI: PR celebration event, rest panel countdown
Finish ─▶ WorkoutRepository.finish(): tombstone planned sets, save PRs, Calories.estimate,
          set ended_at, outbox row ─▶ Finished event ─▶ summary (WorkoutSummaryStore reads the DB)
Next session: insertExercise() calls ProgressionRule.suggest -> planned sets pre-filled (+2.5/5 kg or repeat/deload)
```

| | Files |
|---|---|
| **Shared** | `workout/ActiveWorkoutStore.kt` (app-wide single; intents `onCompleteSet`, `onWeightStep`, `onSkipRest`, `onFinishConfirmed`; one-shot events), `workout/WorkoutRepository.kt` (every write is `write { }` = one transaction + `outbox(...)`), `workout/RestTimer.kt`, `workout/WorkoutSummaryStore.kt`, `workout/ExerciseHistory.kt`, `rules/ProgressionRule.kt`, `rules/PrDetector.kt`, `rules/Calories.kt`, `rules/RestPolicy.kt`, `rules/SetInput.kt`, `program/ProgramRepository.kt`, `program/ProgramListStore.kt`, `program/ProgramDetailStore.kt`, `platform/RestAlarm.kt`, schema `sqldelight/.../Workout.sq`, `Training.sq`, `migrations/2.sqm` (`workout`, `workout_exercise`, `workout_set`, `personal_record`, `user_exercise_setting`, `outbox`, `active_session`) |
| **Android** | `ui/workout/ActiveWorkoutHost.kt` (full session or mini bar over the tabs), `SessionViewModel.kt` (forwards to the **one** store), `SessionScreen.kt`, `SessionLayouts.kt` (compact / expanded / tabletop by window + fold posture), `SetRow.kt`, `Stepper.kt`, `RestPanel.kt`, `PrCelebration.kt`, `FinishSheet.kt`, `SummaryScreen.kt` + `SummaryViewModel.kt`, `MiniBar.kt`, `NotificationPrompt.kt`, `WorkoutsTab.kt`. **Android-only**: `workout/AndroidRestAlarm.kt`, `RestTimerService.kt` (short foreground service + wake lock), `RestAlarmFallback.kt` (`AlarmManager` + `RestAlarmReceiver`), `RestNotifications.kt` (channels), `OpenSessionRequests.kt` (tap on the notification reopens the session) |
| **iOS** | `Workout/ActiveWorkoutModel.swift` (one app-wide `@Observable`, passed with `.environment`), `ActiveWorkoutSource.swift` (the Swift protocol the Kotlin store conforms to), `ActiveWorkoutHost.swift`, `SessionView.swift`, `CurrentExerciseView.swift`, `SetRowView.swift`, `StepperView.swift`, `RestPanel.swift`, `PrCelebration.swift`, `FinishSheet.swift`, `SummaryView.swift` + `WorkoutSummaryModel.swift`, `MiniBarView.swift`, `WorkoutsView.swift`. **iOS-only**: `Workout/IosRestAlarm.swift` (implements the shared `RestAlarm` directly in Swift; local notification, fires even when the app is suspended) |
| **Server / DB** | nothing yet. The server has no workout tables; M06 adds them |

How it works, simply:

- **Offline-first.** The phone SQLite file is the source of truth. No network call is on the "Complete set" path (20-75 ms measured).
- **The outbox** (`outbox` table in `2.sqm`: `change_id`, `table_name`, `row_id`, `op` upsert/delete, `created_at`) is a to-do list for sync. Because the row and its outbox row are written **in one transaction**, you can never have a change without its sync entry. It is WorkManager's queue, but crash-proof by construction.
  **The outbox is not sent anywhere yet.** Rows pile up. M06 (sync) will read them in order, send them, and delete them.
- **Rules are pure Kotlin** in `shared/.../rules/` (no I/O), so one unit test covers Android and iOS:
  - progression: all sets hit the top of the rep range -> +2.5 kg (upper body) or +5 kg (lower); misses repeat the weight; 3 misses in a row -> deload 10%.
  - PRs only after a baseline exists (Epley estimated 1RM for 1-12 reps).
  - calories = MET x kg x hours (70 kg fallback, 3 h cap).
  - rest time: user setting > program item > isolation 60 s > catalog default 90 s.
- **Empty weight means unknown, not 0** (except bodyweight and timed exercises).
- **Survives process death.** The open workout and the rest end time live in `active_session`. `ActiveWorkoutStore` is created in `YeahBuddyApp.onCreate` (Android) so a running rest gets its alert back even before any screen opens.
- **Who decides what.** Shared code decides *when* the rest ends (a timestamp in the DB). Each platform decides *how* to alert. That is why `RestAlarm` is an interface.
- **Android needs two mechanisms.** A `shortService` foreground service lives ~3 minutes; rests go up to 5, so `AlarmManager` is a backup for the same moment. Whichever fires first alerts; the other is cancelled.

### 5.7 Sign out - what goes, what stays

```
Profile ▸ Sign out ─▶ RootViewModel.signOut() / RootModel.signOut() ─▶ SessionStore.signOut()
  1. account.removeDevice(uid)         DELETE /v1/me/devices/{id}   (best effort)
  2. forgetUser():
       auth.signOut()                                   Firebase
       secureStore.clearUserScoped()                    all keys starting "user."
       settings.clearUserScoped()                       welcome_seen, needs_fresh_token, onboarding_pending,
                                                        device_id.*, pending_consents.*, consented_versions.*
       ProfileRepository.onUserForgotten()              memory copy cleared, session generation++
  3. state = Welcome
```

| Cleared | Kept |
|---|---|
| Firebase session | **Workouts, sets, outbox, PRs on the phone** (SQLite is not touched) |
| `SecureStore` `user.*`: profile cache, pending profile upload (this is where health data lives) | The catalog |
| Queued consents, device id, consented versions (`AppSettings`) | Appearance (System/Dark/Light), height unit (install-level) |
| `welcomeSeen`, `onboardingPending` | `SecureStore` `install_id` (the install, not the user) |

Code: `SessionStore.forgetUser()`, `AppSettings.clearUserScoped()` (`USER_PREFIXES`), `SecureStore.clearUserScoped()`. Open question for M06 (in `docs/HANDOVER.md`): keep or drop unsynced outbox rows on sign-out.

"Please sign in again" (`NeedsSignIn`) uses the same `forgetUser()` when the server answers 401 after a token refresh.

---

## 6. Data map

| Data | Lives in | Who can read it | Synced to server? |
|---|---|---|---|
| Firebase user + tokens | Firebase SDK storage (Keystore/Keychain) | the app | Firebase itself |
| Account row (provider, email, timezone, units, status) | Postgres `identity.users` | `app_api`; `app_admin` read-only | yes (`POST /v1/me`) |
| Devices (hashed install id, model, OS) | `identity.devices` | `app_api` | yes |
| Consents (terms, privacy, age, marketing, **health_ai**) | Postgres `identity.consents` (insert-only); queue in `AppSettings` `pending_consents.<uid>` | `app_api` (insert/select) | yes |
| Onboarding answers (goal, experience, days, location) | `identity.user_profiles`; cache in `SecureStore` `user.profile` | `app_api` | yes (`PATCH /v1/me/profile`) |
| **Health: height, weight, birth year, sex** | `identity.user_profiles`; encrypted cache `user.profile` | `app_api` only with current `health_ai` consent | yes, consent checked in the write transaction |
| **Health: injuries** | `memory.memories` (category `injury`); in `user.profile` | `app_api`, `app_privacy` (never admin) | yes; **hard-deleted** on withdrawal |
| Pending profile upload | `SecureStore` `user.profile_pending` | the app | no (it *is* the queue) |
| Exercise catalog, programs | Postgres `catalog.*` -> phone `catalog_*` tables | everyone signed in | server -> phone (delta) |
| Exercise images | `infra/local/media` -> `/media/*` -> Coil/URLCache | public | server -> phone |
| Workouts, sets, PRs, rest state | phone SQLite only (`workout*`, `personal_record`, `active_session`) | the app | **not yet** (M06) |
| Outbox | phone SQLite `outbox` | the app | **not yet** (M06 sends it) |
| Appearance, welcome flag, height unit | `AppSettings` | the app | no |
| Admin accounts, sessions, audit log | Postgres `admin.*` | `app_admin` only (audit is insert-only) | no |
| Idempotency keys | `ops.idempotency_keys` | `app_api` | no (24 h) |

**How health data is protected**
- **Consent check on the server**, in the same transaction and under a row lock (`HealthAiConsent.isCurrent`, `IdentityRepository.updateProfile`). A not-current consent also *hides* health fields in `GET /v1/me`.
- **Never in logs or analytics**: logs say only `health=true`; crash reports get field *names*, never values.
- **Encrypted on the phone**: `SecureStore` (AES-GCM + Keystore / Keychain `ThisDeviceOnly`), excluded from Android backup.
- **Deleted on withdrawal** (server and phone) and on account deletion (cascade, `app_privacy`).
- **Admin cannot see it**: the `app_admin` role has no grant on `memory`, and only SELECT on `identity.users`.

---

## 7. System design: how and why (what is BUILT)

Each item: **problem**, **design**, **why this and not the alternative**, **where in code**. Everything in this section exists today. The sync server (section 8) does not.

### 7.1 Offline-first: the phone database is the source of truth
- **Problem:** a gym has bad signal. Logging a set must take under 3 seconds and never wait for a server.
- **Design:** screens read the local SQLite (SQLDelight) through `Flow`s. Writes go to SQLite first. The network only *backs up* and *shares*.
- **Why not "server first" (like a normal web app):** every tap would need a spinner and an error path. Offline-first removes the whole class of "failed to save" bugs.
- **Where:** `shared/src/commonMain/kotlin/app/yeahbuddy/workout/WorkoutRepository.kt` (`write { }`), `catalog/CatalogRepository.kt` (`observeExercises`), schema `shared/src/commonMain/sqldelight/migrations/2.sqm`.

### 7.2 Bundled catalog snapshot + delta sync (ETag / 304 / `catalog_versions`)
- **Problem:** 876 exercises (~1.2 MB JSON) must work on first launch with no network, and edits must reach phones cheaply.
- **Design:** the app ships `shared/catalog/catalog-snapshot.json`. After that the phone asks `GET /v1/catalog?since=<its version>`. The server answers "nothing new" with a bodyless `304` (the ETag is `"catalog-<latest>-<since>"`, so no rows are read), or only the rows with `catalog_version > since`. The delta is applied in one SQLite transaction.
- **Why not "download everything each time":** wasteful on mobile data. **Why not timestamps instead of a version number:** clocks drift; a monotonically increasing integer cannot miss a change.
- **Where:** `server/api/.../routes/CatalogRoutes.kt`, `server/modules/catalog/.../CatalogRepository.kt` (`delta`), table `catalog.catalog_versions` (V006), phone `CatalogRepository.apply()`.

### 7.3 Admin `pending jsonb` + Publish under an advisory lock
- **Problem:** the admin edits a published exercise. Phones must not see half-finished edits, and two admins must not publish at once.
- **Design:** edits to a published row go into a `pending` JSON column. **Publish** copies `pending` into the real columns, stamps a new `catalog_version`, and clears `pending`, all in one transaction that first takes `pg_advisory_xact_lock`. Rows with `pending` are locked `FOR UPDATE`, so an edit that arrives mid-publish lands *after* it instead of being wiped.
- **Why not "edit live":** phones would show half-saved edits. **Why not a separate "drafts" table:** every query would need a join and a merge; a single jsonb diff keeps the live row untouched and is easy to show as "k changes" on the Publish page.
- **Where:** `server/modules/catalog/.../CatalogPublisher.kt`, `server/admin/.../ExerciseService.kt`, `PublishPages.kt`.

### 7.4 Consent: the server is the bouncer
- **Problem:** health data is only allowed with a *current* `health_ai` consent. A hacked or buggy app must not be able to skip it.
- **Design:** the check lives in the server write transaction, under a row lock (`SELECT ... FOR UPDATE` on `user_profiles`). "Current" = latest `health_ai` row is granted **and** its `policy_version` equals `HealthAiPolicy.VERSION`. Consents are **insert-only** (`REVOKE UPDATE, DELETE`), so there is a full history for GDPR; the newest row per kind wins.
- **Why not check only in the UI:** the UI can be bypassed. **Why a row lock:** otherwise a withdrawal and a write racing could leave health data behind.
- **Where:** `server/modules/identity/.../HealthAiConsent.kt`, `IdentityRepository.updateProfile` / `recordConsents`, `V003__identity_accounts.sql`, `V008__onboarding_profile.sql`.

### 7.5 Profile upload queue (consent -> units -> profile)
- **Problem:** the user answers onboarding offline, and the profile must never reach the server before the consent that allows it.
- **Design:** one pending upload saved encrypted in `SecureStore` (`user.profile_pending`), always sent in order consent, units, profile; stops at the first step that fails. Its **owner** is a uid: a local guest's answers are adopted only by *that guest's own* anonymous account (`takeOver`). A **session generation** number (`session++` on sign-out) makes late results from an old session do nothing (`inSession`).
- **Why not fire-and-forget calls:** an offline tap would be lost. **Why not WorkManager:** the queue is tiny (one object), and ordering rules matter more than a scheduler.
- **Where:** `shared/.../profile/ProfileRepository.kt`.

### 7.6 The workout outbox
- **Problem:** every change must reach the server later, even after a crash, with no half-states.
- **Design:** every write is one SQLite transaction that changes the row **and** inserts an `outbox` row (`table_name`, `row_id`, `op` = upsert or delete). Deletes are **tombstones** (`deleted = 1`), not removals, so other devices can learn of them. Every synced table carries `updated_at`, `server_version`, `deleted`.
- **Why not "write rows, and later diff":** you cannot tell what changed. **Why one transaction:** a crash between the two writes would lose the change forever.
- **Where:** `WorkoutRepository.kt` (`outbox(...)`, `write { }`), `2.sqm` (`outbox`, `ix_outbox_created`).

### 7.7 `Idempotency-Key` with an in-progress lease
- **Problem:** a retried `DELETE /v1/me` (bad connection) must not run twice.
- **Design:** the app sends a UUID key. The server claims it with a row (`status_code = 0` = running), runs the action, stores the answer; a repeat gets the stored answer; same key + different body = 409; a claim stuck "running" for 2 minutes is taken over (a deploy killed the first process). Keys are per user and expire after 24 h.
- **Why not "just don't retry":** mobile networks drop the *answer* after the work was done.
- **Where:** `server/core/.../http/Idempotency.kt`, `ops/IdempotencyKeys.kt`, table `ops.idempotency_keys` (V004). Known gap: `complete()/release()` do not check claim ownership after a takeover (`docs/HANDOVER.md`).

### 7.8 One Postgres schema per module, and one DB role per service
- **Problem:** limit damage from bugs and make ownership obvious.
- **Design:** schemas `identity`, `catalog`, `admin`, `ops`, `memory` (later `training`, `sync`, `companion`, ...). Roles `app_api`, `app_admin`, `app_worker`, `app_privacy`, `app_readonly` with the minimum grants (section 4.2). The migrate step logs in as `app_owner`; services log in as their own role.
- **Why not one all-powerful DB user:** an admin-panel bug could read health data. Now Postgres itself refuses.
- **Where:** `V002__roles.sql`, `Database.kt` (`migrate` vs normal credentials), `server/admin/src/test/.../RoleIT.kt`.

### 7.9 UUIDv7 ids generated in Kotlin
- **Problem:** the phone must create rows offline, and ids must not clash.
- **Design:** `UuidV7IdGenerator` makes ids on the phone (timestamp first, then random), so the row exists with its final id before the server ever sees it. Only `identity.users.id` is not a UUID: it is the Firebase uid.
- **Why not auto-increment ids:** a phone cannot know the next number. **Why v7 not v4:** time-ordered ids index better and sort by creation.
- **Where:** `shared/.../core/IdGenerator.kt`, server `Uuid.generateV7()` in `IdentityRepository.kt` and `CatalogPublisher.kt`.

### 7.10 Rest end time stored in the DB (process death)
- **Problem:** Android kills your process. A rest timer in memory would be lost.
- **Design:** `active_session.rest_ends_at` holds the end time as a timestamp. Memory only shows a countdown computed from it. At process start `ActiveWorkoutStore.init` restores the alarm.
- **Why not a running timer object:** it dies with the process.
- **Where:** `2.sqm` (`active_session`), `WorkoutRepository.startRest/restoreRest`, `ActiveWorkoutStore.kt`, `YeahBuddyApp.kt` (creates the store at start).

### 7.11 Firebase anonymous auth, then link
- **Problem:** the app must work before sign-up, and sign-up must not orphan the user's data.
- **Design:** "Get started" creates an anonymous Firebase user (a stable uid). Linking Google/email attaches a credential **to the same uid**, so no data moves. If the credential already belongs to another account, the app offers to switch (`AuthOutcome.CredentialInUse` -> `AuthStore.confirmSwitch`).
- **Why not "no account until paywall":** a uid is needed for server rows from day one.
- **Where:** `auth/AuthStore.kt`, `session/SessionStore.kt`, `androidApp/.../auth/FirebaseAuthGateway.kt`.

### 7.12 The server reuses the phone's types
- **Problem:** phone and server DTOs drift apart and break at runtime.
- **Design:** the server depends on `:shared` (`server/modules/identity/build.gradle.kts`: `api(project(":shared"))`), so `MeResponse`, `ConsentDto`, `UpdateProfileRequest` and `ProfileRules` are single definitions. Test code also decodes server answers into models **generated from `docs/6-openapi.yaml`** (`./gradlew :shared:openApiGenerate`), so the contract is checked.

---

## 8. PLANNED (M06): outbox -> server sync - NOW BUILT

> **Update (M06 is built).** The sections below were the plan. What shipped is explained in [sync-across-devices.md](sync-across-devices.md) and `docs/plans/M06-sync.md`; where they differ (ownership on the phone, per-table pull limit, `exercise` source, `exerciseName` on pull) the new guide wins. Treat the "nothing exists" wording below as history.

> **Read this first.** Nothing in this section exists in code today. There is no `/v1/sync/push`, no `/v1/sync/pull`, no `training` or `sync` schema, no sync engine, and no WorkManager or BGTaskScheduler job. Workouts live **only on the phone**; the `outbox` table fills up and nothing reads it. This is what the original design documents say M06 will build. Every statement below is **planned (M06)**.
>
> Sources (all in this repo):
> - `docs/text/2-System-Design.txt`, heading **"Offline-first sync"**
> - `docs/text/4-API-Design.txt`, heading **"Sync"** (Push, Pull) and the table row "changeId per sync change"
> - `docs/text/3-Database-Design.txt`, headings **"Shared columns"**, **"Training and sync schemas"**, and **"Integrity, concurrency and sync mechanics"** (sub-headings "Per-user write lock", "Sync push", "Sync pull")
> - `docs/6-openapi.yaml`: paths `/v1/sync/push`, `/v1/sync/pull`, schemas `PushRequest`, `PushResult`, `PullResult`
> - `docs/MILESTONES.md` "M06 - Sync across devices", `docs/status/M06-sync.md`, `docs/HANDOVER.md` section 4 "M06 must decide"

### 8.1 What the phone already has (built in M05)
| Piece | Where | Matches the design? |
|---|---|---|
| `outbox(change_id, table_name, row_id, op, created_at)` | `shared/.../migrations/2.sqm` | `change_id` is the design's `changeId` |
| Outbox row written in the same transaction as the change | `WorkoutRepository.write { }` | yes |
| Tombstones `deleted`, `updated_at`, `server_version DEFAULT 0` on the five synced tables | `workout`, `workout_exercise`, `workout_set`, `personal_record`, `user_exercise_setting` | yes |
| UUIDv7 ids made on the phone | `IdGenerator.kt` | yes |
| Hook to run work after the account sync | `session/SessionSyncHook.kt` | the profile uses it today; sync will too ("the workout sync later" in its comment) |

Note: the outbox stores *which row changed*, not the row's content. The engine will read the current row when it sends, so ten quick edits of one set go out as one change (inference from the table shape; the design says "each local change writes a row to an outbox table").

### 8.2 WHEN the phone syncs (planned)
From the System Design ("When it runs") and API Design ("When the app syncs"):
1. on app open;
2. a few seconds after a local change, if online;
3. after a workout finishes;
4. opportunistically in the background: **WorkManager on Android, BGTaskScheduler on iOS**.

**Push always runs before pull.** Sign-in itself and sync need a connection; logging does not. (Today `androidx.work` is not even a dependency in `gradle/libs.versions.toml`, and iOS has no `BGTaskScheduler` code.)

### 8.3 WHAT it sends (planned)
`POST /v1/sync/push`, up to **500** outbox changes per request, with `Authorization` and `X-Firebase-AppCheck` like every call:

```json
{ "changes": [
  { "changeId": "0193...a1", "entity": "workout",
    "record": { "id": "...", "startedAt": "...", "source": "program", "updatedAt": "...", "deleted": false } },
  { "changeId": "0193...a2", "entity": "set",
    "record": { "id": "...", "workoutExerciseId": "...", "reps": 8, "weightKg": 60, "updatedAt": "...", "deleted": false } } ] }
```
Rules from the API Design: **parents before children inside a batch** (workout, then exercise, then set); `deleted: true` is how a row is removed; more than 500 gets `413`. The answer lists `applied`, `skipped` (already applied earlier: drop from the outbox) and `rejected` (with a code). The phone deletes an outbox row only after the server says applied or skipped.

### 8.4 HOW the server applies it (planned)
From the Database Design ("Integrity, concurrency and sync mechanics"):
1. **Per-user write lock** - `select pg_advisory_xact_lock(1, hashtext(:user_id))`. Why: without it, transactions could take server versions 10 and 11, commit 11 first, and a pull in between would move the cursor past 10 and never see it. With one user's writes serialised, versions commit in order.
2. **Idempotency by change id** - `insert into sync.applied_changes (change_id, user_id) ... on conflict (change_id) do nothing returning change_id`. No row back = already applied = report `skipped`.
3. **Upsert into the caller's own row only** - `insert into training.sets ... on conflict (id) do update ... where training.sets.user_id = excluded.user_id`. A row owned by another user is rejected as `not_found`.
4. **Stamp the version** - a `before insert or update` trigger `sync.stamp_server_version()` sets `server_version := nextval('sync.server_version_seq')` (one global sequence). The phone's own `server_version` is ignored.
5. One transaction per pushed batch. Rows older than 30 days in `sync.applied_changes` are purged (a phone never retries that old).

New migration (next free number, V009 or later): schemas `training` and `sync`, the five synced tables with `(user_id, server_version)` indexes, the sequence, the trigger and `sync.applied_changes`.

### 8.5 HOW the phone gets other devices' changes (planned)
`GET /v1/sync/pull?since=<cursor>&limit=500`: for each synced table, `where user_id = :user_id and server_version > :cursor order by server_version limit 500`. The answer has `cursor` (the highest `server_version` returned across tables), `hasMore`, `fullResyncRequired`, and one list per table (`workouts`, `workoutExercises`, `sets`, `personalRecords`, `userExerciseSettings`). The phone applies them in one SQLite transaction (like `CatalogRepository.apply`), saves the cursor, and **keeps pulling while `hasMore`**. If `fullResyncRequired` (cursor older than the 90-day tombstone window), clear the synced tables and pull from `since=0`.

### 8.6 Conflicts and deletes (planned)
- **Conflict rule: last write wins per row, in the order the server receives changes** (System Design "Conflicts", OpenAPI `/v1/sync/push` description). Reason given: training data is almost always edited on one phone, so clashes are rare. It is whole-row, not per field.
- **Deletes** are tombstones (`deleted = true`) that sync like any other change. A nightly job purges tombstones after 90 days.
- **Guest to account:** linking keeps the same uid, so nothing moves. If a guest signs into an *existing* account, the app **asks** before uploading the guest's workouts into it (System Design "Guest to account"; PRD "Account rules": guest data lives only on the device, signing out as a guest warns that unsynced workouts are lost).

### 8.7 Sequence (planned)

```
 Phone (shared sync engine)                                   API                         Postgres
   │  trigger: app open / change+few s / workout finished / WorkManager / BGTask
   │  read outbox ORDER BY created_at LIMIT 500 (parents first), load each row
   │──── POST /v1/sync/push {changes:[{changeId,entity,record}]} ──▶ auth, App Check, rate limit
   │                                                              │  BEGIN
   │                                                              │  advisory lock (user)
   │                                                              │  per change: INSERT sync.applied_changes ... ON CONFLICT DO NOTHING
   │                                                              │     new?  UPSERT row WHERE user_id = caller  (trigger stamps server_version)
   │                                                              │     seen? -> skipped ;  other user's row? -> rejected not_found
   │                                                              │  COMMIT
   │◀─── 200 {applied:[..], skipped:[..], rejected:[..]} ─────────│
   │  delete applied+skipped outbox rows (rejected: record + keep/inspect)
   │──── GET /v1/sync/pull?since=cursor&limit=500 ────────────────▶ SELECT ... WHERE user_id AND server_version > cursor
   │◀─── {cursor, hasMore, fullResyncRequired, workouts[], workoutExercises[], sets[], ...}
   │  ONE SQLite transaction: upsert rows (incl. tombstones), save cursor
   │  hasMore ? pull again : done
```

### 8.8 Open decisions and known gaps M06 must fix
These are listed in `docs/HANDOVER.md` section 4 and `docs/status/M06-sync.md`.

| Gap | Today | What M06 must do |
|---|---|---|
| Sign-out / `NeedsSignIn` with unsynced items | `SessionStore.forgetUser()` clears user data but **keeps workouts and the outbox on the phone**; `endSession` says "no offline outbox yet, so nothing unsynced is lost" | **decide** whether to keep unsynced outbox rows for the *same uid* signing back in (checklist item in `M06-sync.md`), and what to do when a *different* account signs in |
| `workout.source` | phone allows `empty, program, exercise, repeat` (`Workout.sq`, `WorkoutSource`) | the server design's CHECK is `empty, program, today_card, companion, repeat, import`: **add `exercise` on the server or map it** |
| Table names | phone is singular (`workout_set`, `workout_exercise`; `set` is an SQL keyword) | server design is plural (`training.sets`, `training.workout_exercises`): the engine maps `entity` names (`workout`, `set`, ...) |
| Time types | phone `updated_at` / `completed_at` are integer epoch milliseconds | server uses `timestamptz` (UTC); convert at the edge |
| Idempotency takeover | `complete()/release()` do not check claim ownership | fix before any slow idempotent route |
| Consent queue deadlock | a queued `health_ai` grant refused with 403 never recovers | add recovery when touching consents again |

---

## 9. Libraries and tools, per layer

Versions are read from `gradle/libs.versions.toml` (single source of truth), `iosApp/project.yml`, `e2e/web/package.json`, `infra/local/docker-compose.yml` and `server/admin/VENDORED.md`. Change a version in one place only.

### 9.1 Build system

| Tool | Version | What it does here | Where | Android equivalent |
|---|---|---|---|---|
| Gradle wrapper | 9.9.1 | builds everything; always `./gradlew` | `gradle/wrapper/gradle-wrapper.properties` | the same Gradle |
| Kotlin | 2.4.21 | the language on all three platforms | `gradle/libs.versions.toml` | Kotlin |
| Android Gradle Plugin | 9.5.1 (compileSdk 37, minSdk 26) | builds the Android app and the shared Android target | `androidApp/build.gradle.kts` | AGP |
| Version catalog | - | one list of all versions (`libs.xxx`) | `gradle/libs.versions.toml` | the same |
| Convention plugins | - | shared server build rules `yb.jvm-library`, `yb.ktor-service` | `build-logic/src/main/kotlin/` | `buildSrc` |
| SQLDelight plugin | 2.4.1 | turns `.sq` files into Kotlin | `shared/build.gradle.kts` | Room's KSP |
| OpenAPI Generator | 7.27.0 | builds API model classes from `docs/6-openapi.yaml` (checks server answers in tests) | `shared/build.gradle.kts` (`openApiGenerate`) | like generating Retrofit models from Swagger |
| Jib | 3.5.4 | builds the server container image with no Dockerfile | `server/api/build.gradle.kts` | none |
| XcodeGen | 2.45.3 | `iosApp/project.yml` -> `iosApp.xcodeproj` | `iosApp/project.yml` | like generating the project from a spec |
| `tools/design-tokens` | - | `docs/design/tokens.json` -> Compose / Swift / CSS tokens | `tools/design-tokens/` | generated theme file |
| `tools/catalog-import` | - | imports the exercise dataset, publishes, exports the app snapshot | `tools/catalog-import/` | a data-seeding script |

### 9.2 Shared KMP module (`shared/`)

| Library | Version | What it does here | Where | Android equivalent |
|---|---|---|---|---|
| kotlinx.coroutines | 1.11.0 | `StateFlow`, `launch`, `Mutex` everywhere | all Stores | coroutines |
| kotlinx.serialization | 1.13.0 | JSON in/out of DTOs | `shared/.../model/**` | Moshi / Gson |
| Ktor client | 3.6.1 | HTTP; OkHttp engine (Android), Darwin (iOS), CIO (JVM) | `network/ApiClient.kt`, `di/PlatformModule.*.kt` | Retrofit + OkHttp |
| SQLDelight | 2.4.1 | local SQLite, typed queries, `asFlow()` | `shared/src/commonMain/sqldelight/**` | Room |
| Koin | 4.2.2 | dependency injection | `di/SharedModule.kt` | Hilt |
| multiplatform-settings | 1.3.0 | key-value (`SharedPreferences` / `NSUserDefaults`) | `settings/AppSettings.kt`, `security/SettingsSecureStore.kt` | SharedPreferences |
| SKIE | 0.10.16 | Kotlin `Flow`/`suspend`/sealed -> Swift `AsyncSequence`/`async`/enum | `shared/build.gradle.kts` | none (iOS-only bridge) |
| sentry-kotlin-multiplatform | 0.29.0 | crash reports (no-op while the DSN is blank) | `crash/CrashReporter.kt` | Firebase Crashlytics |
| `kotlin.time.Clock`, `kotlin.uuid` | stdlib | time and UUIDv7 (injected for tests) | `core/IdGenerator.kt`, `SharedModule.kt` | `java.time`, `UUID` |

### 9.3 Android app (`androidApp/`)

| Library | Version | What it does here | Where | Android equivalent |
|---|---|---|---|---|
| Jetpack Compose (BOM) + Material 3 | 2026.09.00 | all screens | `androidApp/.../ui/**` | the same |
| Material 3 adaptive (navigation-suite, adaptive-layout) | from BOM | bottom bar vs rail; list-detail panes; foldables | `ui/shell/AppShell.kt`, `ui/exercises/ExercisesPane.kt` | the same |
| Activity Compose | 1.13.0 | `setContent`, edge-to-edge, back handling | `MainActivity.kt` | the same |
| Lifecycle ViewModel / runtime Compose | 2.11.0 | `ViewModel`, `collectAsStateWithLifecycle` | `ui/**/*ViewModel.kt` | the same |
| Koin Android / Compose | 4.2.2 | `viewModelOf`, `koinViewModel()` | `YeahBuddyApp.kt` | Hilt `@HiltViewModel` |
| Coil | 3.6.3 (+ Ktor network) | image loading, memory + disk cache | `ui/exercises/ExerciseVisuals.kt` | Coil / Glide |
| Firebase Auth (BoM 35.2.0) | 35.2.0 | anonymous, link, sign-in | `auth/FirebaseAuthGateway.kt` | Firebase Auth |
| coroutines-play-services | 1.11.0 | `Task.await()` for Firebase | `FirebaseAuthGateway.kt` | the same |
| Android Keystore | OS | AES key for `SecureStore` | `shared/src/androidMain/.../KeystoreSecureStore.kt` | EncryptedSharedPreferences |
| ForegroundService, AlarmManager | OS | rest-timer alert | `workout/RestTimerService.kt`, `RestAlarmFallback.kt` | the same |
| Product flavors | - | `dev`, `staging`, `prod` side by side | `androidApp/build.gradle.kts` | flavors |

Not used yet: `androidx.work` (WorkManager), Navigation Compose (screens switch on state in `RootRoute.kt`).

### 9.4 iOS app (`iosApp/`)

| Tool / library | Version | What it does here | Where | Android equivalent |
|---|---|---|---|---|
| Xcode / Swift | Xcode 26.1.1, Swift 6 language mode, iOS 17+ | build and run | `iosApp/project.yml` | Android Studio / Kotlin |
| SwiftUI | OS | all screens | `iosApp/iosApp/**` | Compose |
| Observation (`@Observable`) | OS | state holder per screen | `*Model.swift` | ViewModel + StateFlow |
| `Shared.framework` | built by Gradle | the whole KMP module | `iosApp/project.yml` (pre-build script) | an AAR dependency |
| Firebase iOS SDK (SPM) | 12.19.3 | anonymous, link, sign-in | `Auth/FirebaseAuthBridge.swift` | Firebase Auth |
| sentry-cocoa (SPM) | 9.30.2 | crash reports; must match sentry-kmp | `project.yml` | Crashlytics |
| Keychain | OS | `SecureStore` | `shared/src/iosMain/.../KeychainSecureStore.kt` | Keystore |
| UNUserNotificationCenter | OS | rest-timer alert | `Workout/IosRestAlarm.swift` | AlarmManager + notifications |
| URLSession + URLCache | OS | photo caching | `Exercises/ExercisePhoto.swift` | Coil's disk cache |
| Swift Testing | Xcode | unit tests | `iosApp/iosAppTests/` | JUnit |
| SwiftLint / SwiftFormat | brew | lint / format | `.swiftlint.yml`, `.swiftformat` | detekt / ktlint |
| Config `*.xcconfig` + 3 build configs | - | dev / staging / prod | `iosApp/Config/` | flavors |

### 9.5 Server API (`server/api`, `server/core`, `server/modules/*`)

| Library | Version | What it does here | Where | Android equivalent |
|---|---|---|---|---|
| Ktor server (Netty) | 3.6.1 | HTTP server and routing | `server/api/.../Application.kt` | the server side of Retrofit |
| Ktor plugins: content-negotiation, status-pages, call-id, cors, body-limit, call-logging, compression, auth, rate-limit | 3.6.1 | JSON, error shape, request ids, headers, gzip, token auth, 60/min limit | `server/core/.../http/Plugins.kt`, `auth/AuthPlugin.kt`, `RateLimits.kt` | OkHttp interceptors, mirrored |
| Exposed | 1.6.1 | Kotlin SQL DSL | `IdentityRepository.kt`, `CatalogRepository.kt` | Room DAOs (but code, not annotations) |
| HikariCP | 7.1.0 | connection pool (5 connections) | `server/core/.../db/Database.kt` | none |
| Flyway | 13.12.2 | runs `V00x__*.sql` once each | `Database.kt` | Room migrations |
| PostgreSQL JDBC | 42.7.14 | the driver | runtime | SQLite driver |
| Firebase Admin SDK | 9.12.0 | verify ID + App Check tokens, revoke sessions | `server/core/.../auth/FirebaseAdmin.kt` | Firebase Auth (server side) |
| Logback + logstash encoder | 1.6.7 / 9.0 | JSON logs | `server/core/src/main/resources/logback.xml` | Timber |
| Sentry | 8.64.0 | server error reports | `server/core/.../Observability.kt` | Crashlytics |
| Jib | 3.5.4 | container image | `server/api/build.gradle.kts` | none |

### 9.6 Admin panel (`server/admin`)

| Library | Version | What it does here | Where | Android equivalent |
|---|---|---|---|---|
| Ktor server + `ktor-server-html-builder` (kotlinx.html) | 3.6.1 | HTML pages built in Kotlin; every value escaped | `Layout.kt`, `*Pages.kt` | Compose (but producing HTML) |
| htmx | 2.0.11 (vendored) | partial page updates without writing JavaScript | `src/main/resources/static/htmx.min.js` | none |
| Firebase JS (compat) | 13.4.0 (vendored) | Google sign-in popup in the browser | `static/firebase-*-compat.js`, `login.js` | Firebase Auth |
| ZXing core | 3.5.3 | draws the 2FA QR code as inline SVG | `MfaPages.kt` | none |
| TOTP (own code) | RFC 6238 | 6-digit second step | `Totp.kt` | Google Authenticator codes |
| Archivo font | - | brand font in the admin | `static/fonts/`, `third_party/fonts/` | the same font in `res/font` |

### 9.7 Database and local infrastructure (`infra/local/`)

| Piece | Version | What it does | Where |
|---|---|---|---|
| PostgreSQL 16 + pgvector | image `pgvector/pgvector:pg16` | the database; `vector` extension is for AI memory later | `infra/local/docker-compose.yml` |
| Extensions | - | `citext` (case-insensitive email), `pgcrypto`, `vector`, `pg_trgm` (fast "contains" search) | `V001`, `V006` |
| Firebase Auth emulator | built from `infra/local/firebase/Dockerfile` | fake Google sign-in on :9099 (UI :4000) | docker-compose |
| Mailpit | v1.33.1 | catches every email (:8025 inbox, :1025 SMTP) | docker-compose |
| Adminer | 6.3.0 | web SQL browser (:8081) | docker-compose |
| `infra/local/initdb/01-roles.sh` | - | creates the DB roles locally | initdb |
| `infra/local/.env` | copy of `.env.example` | local overrides (ports, passwords) | `infra/local/` |

### 9.8 Web (`web/`, `e2e/web`)

| Tool | Version | What it does | Where |
|---|---|---|---|
| Plain HTML/CSS/JS | - | landing, privacy, terms, support, delete-account | `web/*.html`, `web/assets/` |
| `tokens.css` | generated | colours and type from `tokens.json` | `web/assets/tokens.css` |
| http-server | ^14.1.1 | serves `web/` for tests | `e2e/web/playwright.config.ts` |
| Playwright | ^1.65.1 | browser tests (desktop + Pixel 7) | `e2e/web/tests/` |
| TypeScript | ^7.0.2 | test code | `e2e/web/tsconfig.json` |

### 9.9 Testing and quality

| Tool | Version | What it does | Where | Android equivalent |
|---|---|---|---|---|
| JUnit Jupiter | 6.1.3 | server and JVM tests | `server/**/src/test` | JUnit |
| Testcontainers | 2.0.5 | throw-away real Postgres in Docker for `*IT.kt` tests | `server/core/src/testFixtures/.../TestPostgres.kt` | in-memory Room DB |
| Ktor `testApplication` + client mock | 3.6.1 | HTTP tests without a network | `ApiTest.kt`, `ApiClientTest.kt` | MockWebServer |
| kotlinx-coroutines-test, Turbine | 1.11.0 / 1.2.1 | test coroutines and Flows | `shared/src/commonTest` | the same |
| MockK | 1.14.12 | mocks in Android tests | `androidApp/src/test` | MockK |
| Robolectric | 4.18 | Android + Compose UI tests on the JVM | `androidApp/src/test` | Robolectric |
| Compose UI test | BOM | `createComposeRule` | `androidApp/src/test` | the same |
| Swift Testing | Xcode | iOS tests | `iosApp/iosAppTests/` | JUnit |
| Maestro | 2.11.0 | YAML UI flows on a real emulator/simulator | `e2e/mobile/flows/` | Espresso (but black-box YAML) |
| Kover | 0.9.11 | line coverage, fails below 80% | root `build.gradle.kts` | JaCoCo |
| Spotless + ktlint (+ Compose rules) | 8.11.0 / 1.8.0 / 0.6.8 | Kotlin formatting | `./gradlew spotlessApply` | ktlint |
| detekt | 1.23.8 | static analysis | `config/detekt/` | detekt |

---

## 10. Commands, per task

Run from the repo root `yeahbuddy/` unless the line starts with `cd`. These names were checked: scripts exist in `scripts/`, and every Gradle task below was accepted by `./gradlew --dry-run`.

### 10.1 Start and stop the local stack
| Command | What it does | When |
|---|---|---|
| `./scripts/dev-up.sh` | Docker (Postgres, Firebase emulator, Mailpit, Adminer) + API :8080 + admin :8090; waits for `/readyz`; runs migrations | first thing, every session |
| `./scripts/dev-up.sh --stop` | stops the two servers it started | before Gradle rebuilds shared code (the API crashes underneath otherwise) |
| `docker compose -f infra/local/docker-compose.yml down` | stops Docker services | end of day |
| `docker compose -f infra/local/docker-compose.yml down -v && ./scripts/dev-up.sh` | wipes the LOCAL DB volume, starts fresh | local DB from an old setup, or you want a clean slate |
| `curl localhost:8080/readyz` / `curl localhost:8090/readyz` | `{"status":"ok","db":"up"}` | is it up? |
| `tail -f build/dev/server.log` / `build/dev/admin.log` | server logs | something fails |

### 10.2 Run the servers by hand
| Command | What it does | When |
|---|---|---|
| `./gradlew :server:api:run` | API on :8080 (runs migrations first) | debugging the API in your IDE (Docker must be up) |
| `./gradlew :server:admin:run` | admin panel on :8090 | admin work |
| `./gradlew :server:worker:run` | worker shell on :8091 | rarely |
| `./gradlew :server:api:jibDockerBuild -Pserver.gitSha=$(git rev-parse --short HEAD)` | builds the server container image | checking the image |

Admin sign-in locally: open http://localhost:8090, "Continue with Google" opens the **Auth emulator** popup (pick or create any account). The first admin is the email in `ADMIN_BOOTSTRAP_EMAIL` (default `admin@yeahbuddy.local`, set in `infra/local/.env.example`; logic in `Bootstrap.kt`). The 2FA QR appears on first sign-in.

### 10.3 Run the apps
| Command | What it does | When |
|---|---|---|
| `./scripts/run-android.sh` | boots `Pixel8_API34` if no device, builds + installs + opens the dev app | normal Android run |
| `./scripts/run-android.sh --no-launch` | install only | E2E |
| `./gradlew :androidApp:installDevDebug` | same install via Gradle (or press Run in Android Studio with the `devDebug` variant) | quick loop |
| `~/Library/Android/sdk/emulator/emulator -avd Pixel8_API34` | start the emulator by itself (the `emulator` on PATH is a broken shim) | emulator not running |
| `./scripts/run-ios.sh` | boots "iPhone 17 Pro", builds, installs, opens | normal iOS run |
| `cd iosApp && xcodegen generate && open iosApp.xcodeproj` | regenerate the Xcode project, open it | after editing `project.yml` or adding Swift files |
| `xcodebuild -project iosApp/iosApp.xcodeproj -scheme iosApp -destination 'generic/platform=iOS Simulator' -derivedDataPath iosApp/build.noindex CODE_SIGN_IDENTITY=- CODE_SIGNING_REQUIRED=NO build` | command-line iOS build | CI-like check |

### 10.4 Tests
| Command | What it does | When |
|---|---|---|
| `./gradlew :shared:jvmTest` | shared tests on the JVM (fast) | while iterating on shared code |
| `./gradlew :shared:allTests` | shared tests on JVM, iOS simulator and Android host | before finishing a shared change |
| `./gradlew :shared:iosSimulatorArm64Test` / `:shared:testAndroidHostTest` | one target only | narrowing a failure |
| `./gradlew :server:api:test :server:admin:test :server:worker:test` | server tests; `*IT` need Docker (skipped if it is off) | any server change |
| `./gradlew :androidApp:testDevDebugUnitTest` | Android Robolectric tests | any Android UI change |
| `./gradlew :androidApp:lintDevDebug` | Android lint | before a commit |
| `xcodebuild test -project iosApp/iosApp.xcodeproj -scheme iosApp -destination 'platform=iOS Simulator,name=iPhone 17 Pro' -derivedDataPath iosApp/build.noindex CODE_SIGN_IDENTITY=- CODE_SIGNING_REQUIRED=NO` | iOS Swift Testing | any Swift change |
| `./gradlew koverXmlReport koverVerify` | coverage report + minimum check | before merging |
| `./gradlew :tools:design-tokens:check` | token tests + generated files are fresh | after touching tokens |

### 10.5 Lint and format
| Command | What it does | When |
|---|---|---|
| `./scripts/lint.sh` | everything CI lints (`kotlin`, `swift` for one part) | before a commit |
| `./gradlew spotlessApply` | fixes Kotlin formatting | when lint says format |
| `swiftformat iosApp` | fixes Swift formatting | same |
| `./gradlew spotlessCheck detekt` | check only | CI-like |
| `./scripts/install-git-hooks.sh` | pre-commit hook that auto-formats staged files | once per clone |

### 10.6 End-to-end
| Command | What it does | When |
|---|---|---|
| `./scripts/e2e.sh` | runs only the suites your change touches (Android only, dark only by default) | before a PR |
| `./scripts/e2e.sh --all` / `--only ios,web` / `--both-phones --themes light,dark` | all suites / chosen suites / the big pre-launch run | milestone gates |
| `maestro --device <id> test e2e/mobile/flows/smoke_shell.yaml` | one Maestro flow on a running device with the dev app installed | writing or debugging a flow |
| `cd e2e/web && npm ci && npx playwright install chromium && npm test` | Playwright on the static site | after a `web/` change |
| `cd e2e/web && npx playwright test -c playwright.admin.config.ts` | Playwright on the admin panel (needs `dev-up.sh`; local only, runs serially) | after an admin change |
| `e2e/mobile/scripts/catalog-edit-refresh.sh [device-id]` | "admin edits, app refreshes" end to end | M03 check |
| `e2e/mobile/scripts/seed-test-program.sh` / `... reset` | git-ignored helper: publishes a test "Pull" program to the LOCAL DB / removes it | `workout_program_pr_resume.yaml` needs a program |

Results go to `e2e/artifacts/<timestamp>/` (git-ignored).

### 10.7 Database access
| Command | What it does | When |
|---|---|---|
| `docker compose -f infra/local/docker-compose.yml exec postgres psql -U app_owner yeahbuddy` | SQL prompt as the owner | look around |
| `select version, description, success from flyway_schema_history order by installed_rank;` | which migrations ran (Flyway's own table) | "is V008 applied?" |
| `select id, auth_provider, email, status from identity.users;` | accounts | after a sign-in |
| `select kind, granted, policy_version, created_at from identity.consents order by created_at;` | consent history | consent flow |
| `select version, published_at from catalog.catalog_versions order by version desc limit 5;` | catalog versions | after Publish (check the column names with `\d catalog.catalog_versions`) |
| http://localhost:8081 (Adminer) | browse tables in a browser | prefer a GUI |
| http://localhost:4000 | Firebase emulator UI: see/create/delete test users | sign-in debugging |

**Flyway:** there is no separate command. Migrations run automatically when the API or admin starts (`server/core/.../db/Database.kt`, as `app_owner`). To add one, create the next file, e.g. `server/migrations/src/main/resources/db/migration/V009__<what>.sql`, then restart. **Never edit a migration that already ran.**

### 10.8 Catalog import / export
Run through Gradle (relative paths mean the repo root); source data is in `infra/local/free-exercise-db`.
| Command | What it does | When |
|---|---|---|
| `./gradlew :tools:catalog-import:run --args="import --source infra/local/free-exercise-db"` | loads exercises and images (`--media-dir infra/local/media`, `--update` to re-import) as drafts | seeding a fresh DB |
| `./gradlew :tools:catalog-import:run --args="publish-initial"` | first Publish (local/dev only) | after import |
| `./gradlew :tools:catalog-import:run --args="export-snapshot"` | writes `shared/catalog/catalog-snapshot.json` for the apps | after the owner publishes a batch of programs (so new installs include them) |
| `./gradlew :tools:catalog-import:run --args="suggest-featured --source infra/local/free-exercise-db"` | proposes featured exercises | curating |

### 10.9 Design tokens
| Command | What it does | When |
|---|---|---|
| edit `docs/design/tokens.json` | the one source of colours, type, spacing | design change |
| `./gradlew :tools:design-tokens:generate` | rewrites Compose (`YbTokens.kt`), Swift (`Tokens.generated.swift`) and CSS (`web/assets/tokens.css`) | after editing tokens |
| `./gradlew :tools:design-tokens:check` | fails if a generated file is stale | CI and before commits |
| `cd e2e/web && node scripts/design-shot.mjs <screen-id> out.png` | screenshots a design frame (e.g. `s-today`) to compare with the app | design check |

### 10.10 Contract and release builds
| Command | What it does | When |
|---|---|---|
| `./gradlew :shared:openApiGenerate` | regenerate API models from `docs/6-openapi.yaml` (also runs before every compile) | contract change |
| `./gradlew :androidApp:assembleProdRelease` | Android release build | release check |
| `xcodebuild -project iosApp/iosApp.xcodeproj -scheme iosApp-Prod ... build` | iOS prod configuration build (schemes `iosApp-Staging`, `iosApp-Prod` come from `project.yml`) | release check |
| `./gradlew --dry-run <task>` | confirms a task name exists without running it (`./gradlew tasks` currently fails on a Compose Preview task, see `CLAUDE.md`) | unsure of a task name |

---
## 11. Tests (short)

| Where | Run | Catches |
|---|---|---|
| `shared/src/commonTest`, `jvmTest` | `./gradlew :shared:jvmTest` | rules, Stores, repositories, SQLDelight queries against in-memory SQLite |
| `server/*/src/test` (`*IT.kt` use Testcontainers = a real Postgres in Docker) | `./gradlew :server:api:test :server:admin:test` | routes, consent and lock rules, migrations, roles |
| `androidApp/src/test` (Robolectric) | `./gradlew :androidApp:testDevDebugUnitTest` | Compose screens and ViewModels on the JVM |
| `iosApp/iosAppTests` (Swift Testing) | `xcodebuild test ...` (see `CLAUDE.md`) | Swift models with fake sources |
| `e2e/mobile/flows/*.yaml` (Maestro), `e2e/web/tests` (Playwright) | `./scripts/e2e.sh` | a robot using the real apps and the admin panel |

For security code, a test is only trusted after you break the rule on purpose and watch it fail (a *mutation check*). CI (`.github/workflows/ci.yml`) runs the same checks. Commands are in section 10.4 to 10.6.

---

## 12. Where to start reading in Android Studio

Open these in order. Each is short, and each leads to the next.

1. `androidApp/src/main/kotlin/app/yeahbuddy/android/YeahBuddyApp.kt` - process start, Koin, the app-wide `ActiveWorkoutStore`.
2. `androidApp/src/main/kotlin/app/yeahbuddy/android/MainActivity.kt` - the only Activity; theme + `RootRoute()`.
3. `androidApp/src/main/kotlin/app/yeahbuddy/android/ui/root/RootRoute.kt` and `RootViewModel.kt` - `when (session)` picks the screen.
4. `shared/src/commonMain/kotlin/app/yeahbuddy/session/SessionStore.kt` - the heart: who is using the app. Read `getStarted`, `sync`, `signOut`.
5. `shared/src/commonMain/kotlin/app/yeahbuddy/di/SharedModule.kt` - the whole object graph in one file.
6. `shared/src/commonMain/kotlin/app/yeahbuddy/catalog/ExerciseListStore.kt` - a typical Store (state + intents).
7. `shared/src/commonMain/kotlin/app/yeahbuddy/catalog/CatalogRepository.kt` - SQLDelight + `ApiClient` behind one class; `apply()` transaction.
8. `shared/src/commonMain/kotlin/app/yeahbuddy/network/ApiClient.kt` - the Ktor client; see `call()`.
9. `shared/src/commonMain/kotlin/app/yeahbuddy/workout/WorkoutRepository.kt` - `write { }` + `outbox`, the offline pattern.
10. `server/api/src/main/kotlin/app/yeahbuddy/server/Application.kt` - the server's wiring (`configureApi`).
11. `server/modules/identity/src/main/kotlin/app/yeahbuddy/server/identity/IdentityRoutes.kt` -> `IdentityService.kt` -> `IdentityRepository.kt` - route, service, repository. Then `HealthAiConsent.kt`.
12. `server/migrations/src/main/resources/db/migration/V003__identity_accounts.sql` and `V008__onboarding_profile.sql` - the tables behind all of it.

For iOS, open `iosApp/iosApp/App/YeahBuddyApp.swift`, then `Root/RootModel.swift`, then `shared/src/iosMain/kotlin/app/yeahbuddy/di/IosKoin.kt`.

---

## 13. What's not built yet

| Milestone | Gap |
|---|---|
| **M06 Sync** | the outbox is never sent; the server has no workout tables; phone `workout_set` vs server `sets` naming and `workout.source = 'exercise'` need mapping |
| **M07 Today dashboard and history** | Today is a server-status card plus a "Start workout" button; no history screens |
| **M08 Subscriptions / paywall** | `MeResponse.access` is always `NONE`, no credits |
| **M09 to M11 AI** | AI gateway, Companion chat (tab is locked for guests), memory beyond onboarding injuries; `HealthAiConsent.isCurrent` is the gate they must call |
| **M12 to M18** | voice logging, gym photo, notifications, email, import/PDF reports, privacy tools (export, Delete account UI), analytics |
| **M19 Launch** | real Firebase/GCP projects, real App Check, Sign in with Apple/Google credentials for staging/prod, CDN for images, worker jobs |

Status board: `docs/status/README.md`. Handover notes: `docs/HANDOVER.md`.
