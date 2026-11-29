---
name: kmp-architecture
description: Structure yeahbuddy code across the Kotlin Multiplatform shared core, Android and iOS — what goes in shared vs platform, the layering (model → db/network → repository → rules → Store → ViewModel/@Observable → UI), the Store pattern (StateFlow<UiState> + intents), expect/actual vs interfaces + Koin, coroutine scopes, offline-first with an outbox, error handling, and SKIE flows in Swift. Use when creating a feature, screen, store, repository, rule, sync code or platform adapter, wiring Koin, deciding "shared or platform?", or scaffolding a new feature end to end.
---

# KMP architecture (yeahbuddy)

Everything that isn't pixels lives in `:shared`. Each platform writes its own UI and
thin adapters. Behaviour is identical on both apps because it is the same code.

Copy-paste scaffolds for a new feature: [templates.md](templates.md).

## Shared vs platform — decide fast

| Put it in **shared** (`commonMain`) | Put it in the **platform** app |
|---|---|
| Models, API DTOs (`@Serializable`) | Composables / SwiftUI views |
| SQLDelight schema + queries | Navigation, theming, animation |
| Ktor client, auth header, retries, SSE reader | Android `ViewModel`, iOS `@Observable` wrapper |
| Sync engine, outbox | Platform SDK *implementations* (auth, purchases, analytics, speech, notifications) |
| Business rules: progression, PR detection, calories, phrase parser | Permissions prompts, system intents, widgets |
| One Store per screen (state + intents) | String resources / localisation files |
| Interfaces for platform services (`platform/`) | Background schedulers (WorkManager / BGTaskScheduler) calling shared sync |

Rule of thumb: if a bug in it would make Android and iOS disagree, it belongs in shared.

## Package layout (one Gradle module, split by package)

```
shared/src/
  commonMain/kotlin/app/yeahbuddy/
    model/      domain models + API DTOs (kotlinx.serialization, kotlinx.datetime)
    db/         SQLDelight adapters/mappers   (schema: commonMain/sqldelight/app/yeahbuddy/db/*.sq)
    network/    ApiClient (Ktor), ApiError, auth/idempotency headers
    sync/       outbox, push/pull engine
    rules/      pure functions: ProgressionRule, PrDetector, Calories...
    <feature>/  one package per screen: today/, workout/, catalog/, companion/, billing/, profile/
                (holds the Store, its State, Intent/Event types, and that feature's repository)
    platform/   interfaces: AuthProvider, Purchases, Analytics, Speech, Notifier
    di/         Koin modules (SharedModule.kt, expect val platformModule)
  androidMain/  actual platformModule (OkHttp engine, AndroidSqliteDriver, adapters)
  iosMain/      actual platformModule (Darwin engine, NativeSqliteDriver), IosKoin.kt entry points
  jvmMain/      JVM actuals used by fast tests
  commonTest/   tests for everything above (run on JVM + iOS)
```

Follow the package the existing stores use (`app.yeahbuddy.today.TodayStore`). Split into
more Gradle modules only when build times hurt.

## Layering and one-way data flow

```
           ┌────────────── intents (onSetCompleted, onRefresh) ─────────────┐
           │                                                                ▼
UI (Compose / SwiftUI) ← ViewModel / @Observable ← Store (StateFlow<State>) → rules (pure)
                                                       │
                                                       ▼
                                                  Repository ── db (SQLDelight, source of truth)
                                                       │
                                                       └─ network (Ktor)  ← sync engine (outbox push / pull)
```

- **Data flows down as state, events flow up as intents.** UI never mutates state.
- Each layer depends only on the one below. Rules depend on nothing (pure Kotlin).
- Repositories hide *where* data comes from; Stores never call Ktor or SQLDelight directly.
- Platform wrappers hold zero logic: they adapt lifecycle and forward intents.

## The Store pattern

One Store per screen in shared code:

```kotlin
class WorkoutSessionStore(
    private val repo: WorkoutRepository,
    private val clock: Clock,
    private val scope: CoroutineScope,          // Android: viewModelScope; iOS: owned + close()
) {
    private val _state = MutableStateFlow(WorkoutSessionState())
    val state: StateFlow<WorkoutSessionState> = _state.asStateFlow()

    private val _events = Channel<WorkoutSessionEvent>(Channel.BUFFERED)
    val events: Flow<WorkoutSessionEvent> = _events.receiveAsFlow()   // one-shot: toasts, navigation

    fun onIntent(intent: WorkoutSessionIntent) { when (intent) { /* ... */ } }
    fun close() = scope.cancel()
}
```

- `State` is an immutable `data class` with defaults (or a `sealed interface` for
  truly exclusive states like Loading / Content / Error). Use `List`, not `MutableList`.
- **Intents** are a `sealed interface` (`onIntent(...)`) *or* plain named functions
  (`onSetCompleted(setId)`) — both are fine; be consistent within a feature. Named
  functions read nicer from Swift.
- **Events** (navigate, show snackbar, haptic) are one-shot: `Channel` + `receiveAsFlow()`.
  Never put "show toast once" flags in state.
- Update state only with `_state.update { it.copy(...) }` (atomic).
- Observe DB flows inside the Store with `scope.launch { repo.observeX().collect { ... } }`
  or `stateIn(scope, SharingStarted.WhileSubscribed(5_000), initial)`.

## Platform wrappers

**Android** — a `ViewModel` owns the Store and passes `viewModelScope`:

```kotlin
class WorkoutSessionViewModel(repo: WorkoutRepository, clock: Clock) : ViewModel() {
    private val store = WorkoutSessionStore(repo, clock, viewModelScope)
    val state = store.state
    val events = store.events
    fun onIntent(intent: WorkoutSessionIntent) = store.onIntent(intent)
}
```

**iOS** — an `@Observable @MainActor` class owns the Store, mirrors `state` into a
Swift property using SKIE's `AsyncSequence`, and calls `close()` on deinit/disappear.
See the `swiftui-ui` skill.

## expect/actual vs interface + Koin

| Use | When | Example |
|---|---|---|
| `expect`/`actual` | Small, stateless platform primitives with no SDK dependency | `expect val platformModule: Module`, `expect fun randomUuid(): String` |
| `interface` in `platform/` + Koin binding per app | Anything backed by a platform SDK, anything you'll fake in tests | `AuthProvider` (Firebase Auth), `Purchases` (RevenueCat), `Analytics`, `Notifier` |

Prefer interfaces: they are testable with fakes in `commonTest` and keep SDKs out of
shared code. Swift implements a Kotlin interface directly (`class IosNotifier: Notifier`)
and registers it at startup.

Koin wiring (see `di/SharedModule.kt`):

- `single { }` for ApiClient, database, repositories, sync engine.
- `factory { }` for Stores — every screen gets a fresh one.
- Android: `viewModel { WorkoutSessionViewModel(get(), get()) }` in the app's module.
- iOS: expose plain functions on `IosDependencies` (Swift can't call reified `get()`).

## Coroutines

- Stores receive a `CoroutineScope`; never use `GlobalScope`, never create scopes
  ad hoc inside functions.
- `Dispatchers.Main` is the default for Stores (state updates). SQLDelight's
  `asFlow().mapToList(ioDispatcher)` and Ktor already move work off main.
- Inject an `ioDispatcher: CoroutineDispatcher` where blocking work happens, so tests
  can pass a `StandardTestDispatcher`. `Dispatchers.IO` exists on Native since
  coroutines 1.7 but must still be injected for testability.
- App-wide work (sync engine) runs in an app-scoped `CoroutineScope(SupervisorJob() + Dispatchers.Default)`
  provided by Koin, not in a screen's scope.
- **Always rethrow `CancellationException`** when catching broadly.
- Inject `kotlinx.datetime.Clock` instead of calling `Clock.System.now()` — rules and
  stores need deterministic time in tests.

## Offline-first

- The phone's SQLDelight DB is the **source of truth** for the user's data. UI reads
  DB flows; it never waits on the network to show something the user logged.
- IDs are **UUIDv7 generated on the phone**; rows carry `updatedAt`, `serverVersion`,
  and a `deleted` tombstone flag (never hard-delete synced rows).
- **Outbox:** every local write inserts the row *and* an outbox entry in the **same
  `transaction { }`**. The sync engine pushes outbox batches (`POST /v1/sync/push`,
  ≤ 500 changes, each with its change id so retries apply once) and pulls with
  `GET /v1/sync/pull?since=<cursor>`. Last write wins per row.
- Retried writes send an `Idempotency-Key` (UUID).
- Sync triggers: app open, a few seconds after a change when online, workout finish,
  background schedulers. Stores don't call sync directly — they call a repository,
  which writes locally and nudges the engine.

## Error handling

The API always returns:

```json
{ "error": { "code": "credits_exhausted", "message": "Daily credits used", "requestId": "b7f3c1e2a9", "details": {} } }
```

- `network/` maps failures to one sealed type; **branch on `code`, never on `message`**:

```kotlin
sealed interface ApiResult<out T> {
    data class Ok<T>(val value: T) : ApiResult<T>
    data class Failure(val error: AppError) : ApiResult<Nothing>
}
sealed interface AppError {
    data class Api(val code: String, val message: String, val requestId: String?, val httpStatus: Int) : AppError
    data object Offline : AppError
    data class Unexpected(val cause: Throwable) : AppError
}
```

- Repositories return `ApiResult` (or throw only for programmer errors). Stores turn
  `AppError` into UI state (`error = ErrorUi.CreditsExhausted(resetsAt)`) — never raw
  exception messages.
- Log failures with context (feature, ids, `requestId`) through the shared logger /
  crash reporter, never `println`. Never swallow an exception silently.
- Default parameter values live at one layer only (the Store or repository API the UI
  calls); lower layers take the parameter as required.

## SKIE in Swift (what the iOS side sees)

- `StateFlow<T>` / `Flow<T>` → Swift `AsyncSequence`: `for await s in store.state { ... }`.
- `sealed interface` → exhaustive Swift enum via `onEnum(of: state.server)`.
- `suspend fun` → `async throws` function (cancellation propagates both ways).
- Default arguments are not available in Swift by default — give Swift-facing
  functions explicit overloads or no defaults.
- Keep Swift-facing APIs simple: no generics-heavy signatures, no `Flow<Result<...>>`;
  expose concrete state types.

Kotlin 2.4's Swift export can also export Flows, but it is still alpha and SKIE
doesn't support it — stay on SKIE + Objective-C export until that changes.

## New feature checklist

1. Model(s) in `model/` and SQLDelight tables/queries in `*.sq`.
2. Pure rules in `rules/`, with unit tests written alongside.
3. Repository (DB-first, outbox on writes) + tests with an in-memory driver.
4. Store (`State`, intents, events) + Turbine tests.
5. Koin: repository `single`, Store `factory`, iOS accessor in `IosDependencies`.
6. Android: ViewModel + Route/Screen (see `compose-ui`).
7. iOS: `@Observable` model + View (see `swiftui-ui`).
8. Server endpoint + contract test if new API (`server/api`, Flyway migration).
9. Tick the item in `docs/status/Mxx-*.md`.

Templates for steps 3–7: [templates.md](templates.md).
