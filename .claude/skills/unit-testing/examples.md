# Test examples (yeahbuddy)

Patterns to copy. Existing real tests to look at first:
`shared/src/commonTest/kotlin/app/yeahbuddy/rules/ProgressionRuleTest.kt`,
`shared/src/commonTest/kotlin/app/yeahbuddy/network/ApiClientTest.kt`,
`shared/src/jvmTest/kotlin/app/yeahbuddy/db/WorkoutQueriesTest.kt`,
`server/api/src/test/kotlin/app/yeahbuddy/server/ApiTest.kt`,
`server/core/src/test/kotlin/app/yeahbuddy/server/core/db/DatabaseIT.kt`.

## Rule test (pure, commonTest)

```kotlin
class PrDetectorTest {
    @Test
    fun given_heavierSetThanBest_when_detected_then_reportsWeightPr() {
        val best = PersonalBest(weightKg = 100.0, reps = 5)

        val result = PrDetector.check(weightKg = 102.5, reps = 5, previous = best)

        assertEquals(PrResult.WeightPr(old = 100.0, new = 102.5), result)
    }

    @Test
    fun given_noPreviousBest_when_detected_then_firstSetIsNotCelebrated() {
        assertEquals(PrResult.None, PrDetector.check(60.0, 8, previous = null))
    }
}
```

## Store test (fakes + Turbine + test scope)

```kotlin
class WorkoutSessionStoreTest {
    private val repo = FakeWorkoutRepository()
    private val clock = FixedClock(Instant.parse("2026-11-16T10:00:00Z"))

    private fun TestScope.store() = WorkoutSessionStore(repo, clock, scope = backgroundScope)

    @Test
    fun given_saveFails_when_setCompleted_then_errorShownAndSetNotDone() = runTest {
        repo.sets.value = listOf(Fixtures.set(id = "s1", completed = false))
        repo.failNextSave = IllegalStateException("disk full")
        val store = store()

        store.state.test {
            skipItems(1)                                   // initial
            awaitItem()                                    // sets loaded
            store.onSetCompleted("s1")
            val state = awaitItem()
            assertNotNull(state.error)
            assertFalse(state.sets.single().completed)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun given_restTimerStarted_when_90sPass_then_timerFinishedEventOnce() = runTest {
        val store = store()

        store.events.test {
            store.onRestStarted(seconds = 90)
            advanceTimeBy(90.seconds)
            runCurrent()
            assertEquals(WorkoutSessionEvent.RestFinished, awaitItem())
            expectNoEvents()
        }
    }
}
```

## Repository test (SQLDelight in-memory, jvmTest)

```kotlin
class SqlWorkoutRepositoryTest {
    private val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { YeahBuddyDatabase.Schema.create(it) }
    private val db = YeahBuddyDatabase(driver)
    private val repo = SqlWorkoutRepository(db, SqlOutbox(db), FixedClock(NOW), Dispatchers.Unconfined)

    @AfterTest fun tearDown() = driver.close()

    @Test
    fun given_newSet_when_saved_then_rowAndOutboxEntryWrittenTogether() = runTest {
        repo.saveSet(Fixtures.set(id = "s1"))

        assertEquals(1, db.workoutQueries.setById("s1").executeAsList().size)
        assertEquals(listOf("s1"), db.outboxQueries.pending(limit = 500).executeAsList().map { it.rowId })
    }

    @Test
    fun given_deletedSet_when_observed_then_tombstoneHidden() = runTest {
        repo.saveSet(Fixtures.set(id = "s1"))
        repo.deleteSet("s1")

        repo.observeSets("w1").test {
            assertTrue(awaitItem().isEmpty())
            cancelAndIgnoreRemainingEvents()
        }
    }
}
```

## API client test (MockEngine, commonTest)

```kotlin
class ApiClientErrorTest {
    private fun client(status: HttpStatusCode, body: String) = ApiClient(
        engine = MockEngine { respond(body, status, headersOf(HttpHeaders.ContentType, "application/json")) },
        baseUrl = "https://test",
    )

    @Test
    fun given_402CreditsExhausted_when_called_then_mapsCodeAndRequestId() = runTest {
        val api = client(
            HttpStatusCode.PaymentRequired,
            """{"error":{"code":"credits_exhausted","message":"Daily credits used","requestId":"b7f3"}}""",
        )

        val result = api.sendChat("hi")

        val error = assertIs<AppError.Api>((result as ApiResult.Failure).error)
        assertEquals("credits_exhausted", error.code)
        assertEquals("b7f3", error.requestId)
    }

    @Test
    fun given_retryableWrite_when_sent_then_hasIdempotencyKey() = runTest {
        var seen: HttpRequestData? = null
        val api = ApiClient(MockEngine { req -> seen = req; respond("{}", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json")) }, "https://test")

        api.pushChanges(listOf(Fixtures.change()))

        assertNotNull(seen?.headers?.get("Idempotency-Key"))
    }
}
```

## Sync engine test (fakes for API + outbox)

```kotlin
@Test
fun given_pushFailsThenSucceeds_when_retried_then_outboxDrainedOnceAndCursorUnchangedOnFailure() = runTest {
    val api = FakeSyncApi(failFirstPush = true)
    val outbox = FakeOutbox(pending = List(3) { Fixtures.change(id = "c$it") })
    val engine = SyncEngine(api, outbox, FakeCursorStore(), backgroundScope)

    engine.syncNow()                                   // fails
    assertEquals(3, outbox.pending.size)

    engine.syncNow()                                   // succeeds
    assertEquals(0, outbox.pending.size)
    assertEquals(listOf("c0", "c1", "c2"), api.appliedChangeIds)   // each change applied once
}
```

## Server route test (Ktor testApplication)

```kotlin
class WorkoutRoutesTest {
    @Test
    fun given_otherUsersWorkout_when_fetched_then_404NotFound() = testApplication {
        application { testModule(users = FakeUsers(), workouts = FakeWorkouts(ownerOf = mapOf("w1" to "alice"))) }

        val response = client.get("/v1/workouts/w1") { bearer("bob") }

        assertEquals(HttpStatusCode.NotFound, response.status)
        assertEquals("not_found", response.errorCode())
    }
}
```

## Server DB test (Testcontainers)

```kotlin
@Testcontainers(disabledWithoutDocker = true)          // same setup as DatabaseIT.kt
class CreditLedgerIT {
    companion object {
        @Container @JvmStatic
        val postgres = PostgreSQLContainer(
            DockerImageName.parse("pgvector/pgvector:pg16").asCompatibleSubstituteFor("postgres"),
        )
    }

    @Test
    fun given_twoConcurrentReservations_when_onlyOneCreditLeft_then_exactlyOneSucceeds() = runTest {
        Database.connect(DbConfig(postgres.jdbcUrl, postgres.username, postgres.password)).use { db ->
            val ledger = CreditLedger(db)
            ledger.grant(userId = "u1", credits = 1)

            val results = (1..2).map { async(Dispatchers.IO) { ledger.reserve("u1", 1) } }.awaitAll()

            assertEquals(1, results.count { it is Reservation.Ok })
        }
    }
}
```

## Android ViewModel test (JVM, MockK allowed)

Rarely needed — ViewModels only forward to the Store. Test the Store in commonTest instead.
Write a ViewModel test only if it adds Android-specific behaviour (SavedStateHandle, process death).

## Swift Testing (iOS glue)

See `swiftui-ui/reference.md` → "Swift-side tests".
