---
name: unit-testing
description: Write and run yeahbuddy tests — kotlin.test in commonTest, fakes over mocks in shared code (MockK only in JVM/Android tests), Turbine for StateFlow/Flow, runTest + test dispatchers, SQLDelight in-memory driver tests, Ktor MockEngine for the API client, Ktor testApplication + Testcontainers Postgres for the server, Swift Testing/XCTest for iOS glue, given_when_then naming, what to cover (rules, stores, repositories, sync, billing) and Kover coverage. Use when writing tests, adding coverage, testing a rule/store/repository/sync/endpoint/migration, fixing a failing test, or asked "is this tested?".
---

> **Approach (the owner, 2026-11-18):** no TDD. Write tests together with the code, not first. Cover the logic (rules, Stores, repositories, routes); verify behaviour end-to-end with change-scoped UI E2E. Do a **mutation check** (break the rule once, confirm a test fails) only for security/money-critical code: auth & tokens, permissions/DB grants, App Check, rate limits, idempotency, credits, billing.

# Unit testing (yeahbuddy)

Most logic lives in `:shared`, so most tests live in `shared/src/commonTest` and run on
**JVM and iOS**. Test behaviour, not implementation.

Worked examples (store, repository, sync, API client, server route, DB test): [examples.md](examples.md).

## Where tests go

| Code under test | Test source set | Framework |
|---|---|---|
| `shared/commonMain` rules, stores, repositories, sync, network | `shared/src/commonTest/kotlin/app/yeahbuddy/<same package>/` | kotlin.test, Turbine, kotlinx-coroutines-test, Ktor MockEngine |
| SQLDelight queries that need a real driver | `shared/src/jvmTest/...` (JDBC in-memory driver) — or commonTest with a per-platform `expect fun testDriver()` | kotlin.test |
| Android ViewModel / composables | `androidApp/src/test/...` (host) or `androidTest` (device) | JUnit + MockK allowed, Compose UI test |
| `server/api` routes, services | `server/api/src/test/kotlin/app/yeahbuddy/server/...` | kotlin.test/JUnit 5, Ktor `testApplication`, MockK |
| Server DB, migrations, SQL under concurrency | same, `*IT.kt` | Testcontainers Postgres |
| iOS glue (`@Observable` models) | `iosApp/iosAppTests` | Swift Testing / XCTest |
| End-to-end user flows | Maestro flows (see personal `mobile-e2e` skill) | Maestro |

- Test file = `<ClassName>Test.kt`, **same package** as the class.
- Shared fakes and fixtures go in `commonTest/.../testing/` (e.g. `FakeWorkoutRepository`,
  `Fixtures.exercise(...)`). Extend them; don't write private factories per test.

## Naming: `given_when_then`

```kotlin
@Test
fun given_threeMissedSessions_when_nextSuggested_then_deloadsTenPercent() { ... }
```

- Use underscores, not backtick names with spaces — they aren't portable across all KMP targets.
- One behaviour per test. Body in three blocks: **given** (arrange), **when** (act),
  **then** (assert) — blank lines between.

## Fakes over mocks

In `commonTest`, **MockK is not available** (JVM only). Write small fakes:

```kotlin
class FakeWorkoutRepository : WorkoutRepository {
    val sets = MutableStateFlow<List<WorkoutSet>>(emptyList())
    var failNextSave: Throwable? = null
    val saved = mutableListOf<WorkoutSet>()

    override fun observeSets(workoutId: String): Flow<List<WorkoutSet>> = sets.map { it.filter { s -> s.workoutId == workoutId } }
    override suspend fun saveSet(set: WorkoutSet) {
        failNextSave?.let { failNextSave = null; throw it }
        saved += set
        sets.update { it + set }
    }
}
```

Fakes are faster, reusable, and test real behaviour. Use MockK only in JVM/Android/server
tests for collaborators that are hard to fake (third-party SDK clients) — and verify
outcomes rather than call counts where possible.

Also fake **time** and **ids**: inject `Clock` (`FixedClock(Instant.parse(...))`) and an
id generator, never call `Clock.System.now()` or random UUIDs inside logic.

## Coroutines

```kotlin
@Test
fun given_validSet_when_completed_then_stateMarksItDone() = runTest {
    val repo = FakeWorkoutRepository()
    val store = WorkoutSessionStore(repo, FixedClock(NOW), scope = backgroundScope)

    store.onSetCompleted("s1")
    advanceUntilIdle()

    assertTrue(store.state.value.sets.single { it.id == "s1" }.completed)
}
```

- Always `runTest`. Pass `backgroundScope` (or `TestScope`) as the Store's scope so it is
  cancelled when the test ends.
- Inject dispatchers: pass `StandardTestDispatcher(testScheduler)` where code takes an
  `ioDispatcher`. Code that uses `Dispatchers.Main` needs
  `Dispatchers.setMain(StandardTestDispatcher())` in `@BeforeTest` and `resetMain()` in `@AfterTest`.
- Virtual time: `advanceTimeBy(90.seconds)` for rest timers and debounced sync — never `delay` for real.

## Turbine for flows

```kotlin
store.state.test {
    assertEquals(true, awaitItem().isLoading)          // initial
    repo.sets.value = listOf(set("s1"))
    assertEquals(listOf("s1"), awaitItem().sets.map { it.id })
    cancelAndIgnoreRemainingEvents()
}
store.events.test {
    store.onFinishClicked()
    assertIs<WorkoutSessionEvent.Finished>(awaitItem())
}
```

- `StateFlow` conflates: if two updates happen before collection you see only the last.
  Use `expectMostRecentItem()` when you only care about the end state.
- Every `test { }` block must end with no unconsumed events (or `cancelAndIgnoreRemainingEvents()`).

## SQLDelight

- Use the in-memory driver: `JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)` +
  `YeahBuddyDatabase.Schema.create(driver)` (JVM). For commonTest, an `expect fun
  createTestDriver(): SqlDriver` with JVM/native actuals (`inMemoryDriver(Schema)` on native).
- Test real queries: inserts, the outbox row written in the **same transaction**,
  tombstones hidden from lists, ordering, `since=` cursors.
- One fresh database per test — no shared state.

## Ktor client (MockEngine)

- Build `ApiClient(engine = MockEngine { request -> respond(...) }, baseUrl = "https://test")`.
- Assert the request (path, method, `Authorization`, `Idempotency-Key`, body) **and**
  the mapping of the response.
- Cover the error shape `{"error":{"code","message","requestId"}}` for 400/401/402/404/409/429/5xx
  and the offline case (engine throws `IOException`) → `AppError.Offline`.

## Server

- Routes: `testApplication { application { module(testConfig) }; client.post("/v1/...") }`.
  Assert status, body against the shared `model` DTOs, and error `code`.
- Ownership: another user's resource returns **404**, never 403.
- Idempotency: same `Idempotency-Key` twice → one write, same response.
- Database/migration tests: Testcontainers Postgres (`postgres:16` / pgvector image),
  run Flyway migrations, then exercise repositories. Docker must be running.
- Reuse one container per test class (`@Container` companion / singleton) — startup is the slow part.

## What to cover (priority order)

1. **Rules** (`rules/`) — every branch: progression (increase / repeat / deload, rounding to
   plates, upper vs lower body), PR detection, calories, phrase parser. Pure, so cheap: aim ~100%.
2. **Stores** — initial state, each intent, error → error state, events emitted once,
   cancellation on close.
3. **Repositories** — DB-first reads, write + outbox atomicity, mapping.
4. **Sync** — push batches ≤ 500, retry after failure applies once, pull applies tombstones,
   last-write-wins, cursor advances only on success.
5. **Billing / credits (server)** — access resolution, credit math, every webhook scenario
   (trial→convert, cancel, grace, expire, refund, duplicate and out-of-order events).
6. **API client** — headers, error mapping, offline.
7. Platform glue — thin; a couple of tests for state mapping and navigation events.

Always include edge cases: empty lists, zero/negative/huge numbers, time-zone and
midnight boundaries (kotlinx.datetime), duplicate ids, offline, 4xx/5xx.

## Assertion bar

- Assert something a user or caller would notice (state value, returned result, row in DB,
  request sent). A test that only checks "no crash" doesn't count.
- Expectations come from the **intended behaviour** (design docs, milestone "Done when"),
  not from reading the implementation. If current output disagrees with the docs, report it.
- Prove a new test can fail: break the code briefly (flip a `>`), see red, restore.

## Running

Use the commands in the project `CLAUDE.md` → "Commands". Typical tasks:

```bash
./gradlew :shared:jvmTest --tests "app.yeahbuddy.rules.*"   # fast loop
./gradlew :shared:allTests                                 # JVM + iOS simulator
./gradlew :server:api:test
./gradlew koverHtmlReport koverVerify                      # coverage (when Kover is set up)
```

## Coverage (Kover)

- Target: **≥ 80% line coverage for `:shared` non-UI code and `server/api`**, near 100% for `rules/`.
- Kover measures JVM tests only — `jvmTest` + `commonTest`-on-JVM count; iOS runs don't add coverage.
- Exclude generated code (SQLDelight `*Queries`, `*Database*Impl`, serializers `*$$serializer`)
  and DI modules; don't exclude stores, rules or repositories.
- Measure once per batch of tests, not per file. Don't chase coverage on trivial DTOs.
- If a file is missing from the report, suspect the Kover filters before assuming it's untested.
