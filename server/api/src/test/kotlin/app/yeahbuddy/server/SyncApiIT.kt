// POST /v1/sync/push and GET /v1/sync/pull end to end inside the server: real HTTP routing (testApplication) -> auth
// (fake ID-token verifier) -> SyncService -> real Postgres (Testcontainers, migrated by the real SQL, queried as
// app_api like production: a missing grant, e.g. on the version sequence, fails here). Two users per test, A and B,
// for the IDOR and read-isolation cases (docs/plans/M06-sync.md §9). Fresh uids per test, so test order doesn't
// matter; the one test that changes the global purge watermark puts it back.
package app.yeahbuddy.server

import app.yeahbuddy.model.sync.PersonalRecordDto
import app.yeahbuddy.model.sync.PullResult
import app.yeahbuddy.model.sync.PushRequest
import app.yeahbuddy.model.sync.PushResult
import app.yeahbuddy.model.sync.RejectedChange
import app.yeahbuddy.model.sync.SyncChange
import app.yeahbuddy.model.sync.SyncEntity
import app.yeahbuddy.model.sync.SyncRecord
import app.yeahbuddy.model.sync.UserExerciseSettingDto
import app.yeahbuddy.model.sync.WorkoutDto
import app.yeahbuddy.model.sync.WorkoutExerciseDto
import app.yeahbuddy.model.sync.WorkoutSetDto
import app.yeahbuddy.server.core.AppConfig
import app.yeahbuddy.server.core.auth.ApiAuth
import app.yeahbuddy.server.core.auth.AppCheckMode
import app.yeahbuddy.server.core.auth.FakeIdTokenVerifier
import app.yeahbuddy.server.core.auth.VerifiedUser
import app.yeahbuddy.server.core.db.Database
import app.yeahbuddy.server.core.db.TestPostgres
import app.yeahbuddy.server.core.db.TestPostgres.api
import app.yeahbuddy.server.core.db.TestPostgres.connectAs
import app.yeahbuddy.server.core.db.TestPostgres.owner
import app.yeahbuddy.server.core.db.TestPostgres.queryInt
import app.yeahbuddy.server.core.db.TestPostgres.run
import app.yeahbuddy.server.training.SyncRepository
import app.yeahbuddy.server.training.SyncService
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.config.MapApplicationConfig
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

@Testcontainers(disabledWithoutDocker = true)
class SyncApiIT {

    companion object {
        @Container
        @JvmStatic
        val postgres: PostgreSQLContainer = TestPostgres.container()

        private lateinit var db: Database

        @BeforeAll
        @JvmStatic
        fun connect() {
            db = Database.connect(app = postgres.api(), migrate = postgres.owner()) // queries run as app_api
            // Use up version 1, so `since = 1` reads every row (tombstones included) in any test order.
            postgres.connectAs(postgres.username, postgres.password) {
                it.run("SELECT nextval('sync.server_version_seq')")
            }
        }

        @AfterAll
        @JvmStatic
        fun close() = db.close()
    }

    private val strict = Json // like the apps: an unknown or missing field fails decoding

    private val run = UUID.randomUUID().toString().take(8)
    private val a = VerifiedUser("sync-a-$run", "password", "a-$run@example.test", emailVerified = true)
    private val b = VerifiedUser("sync-b-$run", "password", "b-$run@example.test", emailVerified = true)
    private val verifier = FakeIdTokenVerifier(
        mapOf("a" to a, "b" to b, "nobody" to VerifiedUser("sync-none-$run", "anonymous", null, false)),
    )

    /** Runs after each table a pull reads; the snapshot test commits a write there. */
    private var onTableRead: (SyncEntity) -> Unit = {}
    private val service = SyncService(SyncRepository(db.exposed) { onTableRead(it) })

    private val exercise1 = catalogExercise("Barbell Bench Press - Medium Grip")
    private val exercise2 = catalogExercise("Barbell Row")

    init {
        owner("INSERT INTO identity.users (id) VALUES ('${a.uid}'), ('${b.uid}')")
    }

    private fun api(block: suspend ApplicationTestBuilder.() -> Unit) = testApplication {
        environment { config = MapApplicationConfig() }
        application {
            configureApi(
                AppConfig("1.0.0", "1.0.0", AppConfig.Links("https://t.invalid", "https://p.invalid", "mailto:s@x")),
                isDbUp = { true },
                auth = ApiAuth(verifier, AppCheckMode.OFF, { false }, requestsPerMinute = 1_000),
                sync = lazyOf(service),
            )
        }
        block()
    }

    // ---- Rows and SQL as the owner (setup only; the API itself runs as app_api) ----

    private fun <T> ownerConnection(block: (java.sql.Connection) -> T): T =
        postgres.connectAs(postgres.username, postgres.password, block)

    private fun owner(sql: String) = ownerConnection { it.run(sql) }

    private fun ownerInt(sql: String) = ownerConnection { it.queryInt(sql) }

    private fun catalogExercise(name: String): String {
        val id = UUID.randomUUID().toString()
        owner(
            "INSERT INTO catalog.exercises (id, slug, name, body_part, equipment, level, category, primary_muscles, " +
                "instructions) VALUES ('$id', 'ex-$id', '$name', 'chest', 'barbell', 'beginner', 'strength', " +
                "'{chest}', '[\"Press.\"]')",
        )
        return id
    }

    private fun setStatus(uid: String, status: String) =
        owner("UPDATE identity.users SET status = '$status' WHERE id = '$uid'")

    // ---- Records ----

    private val t0 = Instant.parse("2026-11-24T10:00:00Z")
    private fun id() = UUID.randomUUID().toString()

    private fun workout(
        id: String = id(),
        title: String? = "Push",
        deleted: Boolean = false,
        programId: String? = null,
    ) = WorkoutDto(id, t0, t0, "exercise", programId, title, "felt strong", 212, t0, deleted)

    private fun exercise(
        workoutId: String,
        id: String = id(),
        exerciseId: String = exercise1,
        deleted: Boolean = false,
    ) = WorkoutExerciseDto(id, workoutId, exerciseId, 0, null, t0, deleted)

    private fun set(workoutExerciseId: String, id: String = id()) =
        WorkoutSetDto(id, workoutExerciseId, 0, "working", 12, 60.0, null, null, t0, false, t0, deleted = false)

    private fun record(setId: String?, id: String = id()) =
        PersonalRecordDto(id, exercise1, "e1rm", 84.0, setId, t0, t0, deleted = false)

    private fun setting(exerciseId: String = exercise1, id: String = id(), rest: Int? = 90, deleted: Boolean = false) =
        UserExerciseSettingDto(id, exerciseId, rest, null, null, null, t0, deleted)

    private fun changes(vararg records: SyncRecord) = records.map { SyncChange.of(id(), it) }

    // ---- HTTP ----

    private fun HttpRequestBuilder.auth(token: String) = header(HttpHeaders.Authorization, "Bearer $token")

    private suspend fun ApplicationTestBuilder.pushRaw(token: String, body: String): HttpResponse =
        client.post("/v1/sync/push") {
            auth(token)
            contentType(ContentType.Application.Json)
            setBody(body)
        }

    private suspend fun ApplicationTestBuilder.pushResponse(token: String, changes: List<SyncChange>) =
        pushRaw(token, Json.encodeToString(PushRequest.serializer(), PushRequest(changes)))

    private suspend fun ApplicationTestBuilder.push(token: String, changes: List<SyncChange>): PushResult {
        val response = pushResponse(token, changes)
        assertEquals(HttpStatusCode.OK, response.status, response.bodyAsText())
        return strict.decodeFromString(PushResult.serializer(), response.bodyAsText())
    }

    private suspend fun ApplicationTestBuilder.pushAll(token: String, vararg records: SyncRecord): List<SyncChange> {
        val sent = changes(*records)
        val result = push(token, sent)
        assertEquals(sent.map { it.changeId }, result.applied, result.toString())
        return sent
    }

    private suspend fun ApplicationTestBuilder.pullResponse(token: String, query: String) =
        client.get("/v1/sync/pull?$query") { auth(token) }

    private suspend fun ApplicationTestBuilder.pull(token: String, since: Long = 0, limit: Int? = null): PullResult {
        val response = pullResponse(token, "since=$since" + (limit?.let { "&limit=$it" } ?: ""))
        assertEquals(HttpStatusCode.OK, response.status, response.bodyAsText())
        return strict.decodeFromString(PullResult.serializer(), response.bodyAsText())
    }

    private suspend fun HttpResponse.assertError(status: HttpStatusCode, code: String) {
        assertEquals(status, this.status, bodyAsText())
        val error = strict.parseToJsonElement(bodyAsText()).jsonObject["error"]!!.jsonObject
        assertEquals(code, error["code"]!!.jsonPrimitive.content)
    }

    private fun PullResult.ids() =
        workouts.map { it.id } + workoutExercises.map { it.id } + sets.map { it.id } + personalRecords.map { it.id } +
            userExerciseSettings.map { it.id }

    private fun rejected(changeId: String, code: String) = RejectedChange(changeId, code, null)

    private fun List<RejectedChange>.codes() = map { it.copy(message = null) }

    // ---- Push + pull round trip ----

    @Test
    fun given_fullWorkout_when_pushedAndPulled_then_everyRowComesBackVersioned_withExerciseName() = api {
        val w = workout(programId = id()) // a program the server doesn't know: kept as null, the workout is kept
        val e = exercise(w.id)
        val s = set(e.id)
        val pr = record(s.id)
        val u = setting()
        pushAll("a", w, e, s, pr, u)

        val page = pull("a")
        assertEquals(listOf(w.copy(programId = null)), page.workouts.map { it.copy(serverVersion = null) })
        assertEquals("Barbell Bench Press - Medium Grip", page.workoutExercises.single().exerciseName)
        assertEquals(e, page.workoutExercises.single().copy(serverVersion = null, exerciseName = null))
        assertEquals(listOf(s), page.sets.map { it.copy(serverVersion = null) })
        assertEquals(listOf(pr), page.personalRecords.map { it.copy(serverVersion = null) })
        assertEquals(listOf(u), page.userExerciseSettings.map { it.copy(serverVersion = null) })
        val versions = listOf(page.workouts, page.workoutExercises, page.sets, page.personalRecords)
            .map { rows -> rows.single().serverVersion!! } + page.userExerciseSettings.single().serverVersion!!
        assertEquals(versions.sorted(), versions, "the trigger stamps rising versions in push order")
        assertEquals(versions.max(), page.cursor)
        assertFalse(page.hasMore)
        assertFalse(page.fullResyncRequired)

        assertEquals(emptyList(), pull("a", since = page.cursor).ids(), "nothing new after the cursor")
        assertEquals(emptyList(), pull("b").ids(), "B never reads A's rows")
    }

    // ---- Push rules ----

    @Test
    fun given_samePushTwice_when_retried_then_skipped_andNothingRewritten() = api {
        val sent = pushAll("a", workout(), setting())
        val cursor = pull("a").cursor

        val retry = push("a", sent)
        assertEquals(
            PushResult(
                applied = emptyList(),
                skipped = sent.map {
                    it.changeId
                },
                rejected = emptyList(),
            ),
            retry,
        )
        assertEquals(emptyList(), pull("a", since = cursor).ids(), "a retry stamps no new versions")
    }

    @Test
    fun given_twoEditsOfOneRow_when_pushedInOrder_then_lastWriteWins() = api {
        val w = workout(title = "Phone A")
        pushAll("a", w)
        val first = pull("a").workouts.single()
        pushAll("a", w.copy(title = "Phone B"))

        val latest = pull("a", since = first.serverVersion!!).workouts.single()
        assertEquals("Phone B", latest.title)
        assertTrue(latest.serverVersion!! > first.serverVersion!!)
    }

    @Test
    fun given_tombstone_when_laterEditArrives_then_deleteWins_butCountsAsApplied() = api {
        val w = workout(title = "Original")
        pushAll("a", w)
        pushAll("a", w.copy(deleted = true))
        val tombstone = pull("a", since = 1).workouts.single()

        pushAll("a", w.copy(title = "Edited on the offline phone", deleted = false)) // applied, but changes nothing
        assertEquals(emptyList(), pull("a", since = tombstone.serverVersion!!).ids(), "the tombstone isn't rewritten")
        val row = pull("a", since = 1).workouts.single()
        assertTrue(row.deleted)
        assertEquals("Original", row.title)
    }

    @Test
    fun given_anotherUsersRowId_when_pushed_then_rejectedNotFound_andRowUntouched() = api {
        val w = workout(title = "A's workout")
        pushAll("a", w)

        val attack = changes(w.copy(title = "overwritten by B"), w.copy(deleted = true))
        val result = push("b", attack)
        assertEquals(emptyList(), result.applied)
        assertEquals(attack.map { rejected(it.changeId, "not_found") }, result.rejected.codes())

        val row = pull("a").workouts.single()
        assertEquals("A's workout", row.title)
        assertFalse(row.deleted)
        assertEquals(emptyList(), pull("b").ids())
    }

    @Test
    fun given_anotherUsersParent_when_childPushed_then_rejectedNotFound() = api {
        val w = workout()
        val e = exercise(w.id)
        val s = set(e.id)
        pushAll("a", w, e, s)

        val attack = changes(
            exercise(w.id), // B's exercise row under A's workout
            set(e.id), // B's set under A's exercise
            record(s.id), // B's PR pointing at A's set
            exercise(id()), // a parent that doesn't exist at all
        )
        val result = push("b", attack)
        assertEquals(attack.map { rejected(it.changeId, "not_found") }, result.rejected.codes())
        assertEquals(emptyList(), pull("b").ids())
        assertEquals(listOf(w.id, e.id, s.id), pull("a").ids(), "A's tree is unchanged")
    }

    @Test
    fun given_ownParentsAndNoSetId_when_pushed_then_applied() = api {
        val w = workout()
        pushAll("a", w, exercise(w.id), record(setId = null))
    }

    @Test
    fun given_oneChangeFailsInSql_when_pushed_then_onlyThatChangeIsRejected_viaItsSavepoint() = api {
        val clash = setting(exercise2)
        pushAll("a", setting(exercise1), clash)

        // Moving the second setting onto exercise1 breaks UNIQUE (user_id, exercise_id) inside Postgres. Without a
        // savepoint per change, Postgres would abort the whole transaction and the good changes around it too.
        val before = workout()
        val after = workout()
        val batch = changes(before, clash.copy(exerciseId = exercise1), after)
        val result = push("a", batch)
        assertEquals(listOf(batch[0].changeId, batch[2].changeId), result.applied)
        assertEquals(listOf(rejected(batch[1].changeId, "validation_failed")), result.rejected.codes())
        assertEquals(setOf(before.id, after.id), pull("a").workouts.map { it.id }.toSet())

        // Its applied_changes row was rolled back with it: a retry is evaluated again, not "skipped".
        assertEquals(
            listOf(rejected(batch[1].changeId, "validation_failed")),
            push("a", listOf(batch[1])).rejected.codes(),
        )
    }

    @Test
    fun given_invalidRecords_when_pushed_then_eachRejectedValidationFailed_othersApplied() = api {
        val w = workout()
        val batch = changes(
            w,
            exercise(w.id, exerciseId = id()), // not in the catalog
            workout(title = "x".repeat(81)),
            setting(exerciseId = id()),
            record(null).copy(exerciseId = id()),
        )
        val result = push("a", batch)
        assertEquals(listOf(batch[0].changeId), result.applied)
        assertEquals(batch.drop(1).map { rejected(it.changeId, "validation_failed") }, result.rejected.codes())
    }

    @Test
    fun given_settingForAnExerciseThatHasOne_when_pushedWithNewId_then_firstIdKept() = api {
        val first = setting(exercise1, rest = 90)
        pushAll("a", first)
        pushAll("a", setting(exercise1, rest = 120)) // phone B made its own row for the same exercise

        val row = pull("a").userExerciseSettings.single()
        assertEquals(first.id, row.id)
        assertEquals(120, row.restSeconds)

        // A reset (tombstone) and a new setting later from another phone: the first row is used again.
        pushAll("a", first.copy(deleted = true))
        pushAll("a", setting(exercise1, rest = 60))
        val revived = pull("a").userExerciseSettings.single()
        assertEquals(first.id, revived.id)
        assertEquals(60, revived.restSeconds)
        assertFalse(revived.deleted)
    }

    @Test
    fun given_badBatches_when_pushed_then_wholeRequestErrors() = api {
        pushResponse("a", emptyList()).assertError(HttpStatusCode.BadRequest, "validation_failed")
        pushResponse("a", List(501) { SyncChange.of(id(), workout()) })
            .assertError(HttpStatusCode.PayloadTooLarge, "payload_too_large")
        val one = SyncChange.of(id(), workout())
        pushResponse("a", listOf(one, one)).assertError(HttpStatusCode.BadRequest, "validation_failed")
        val unknownEntity = """{"changes":[{"changeId":"${id()}","entity":"body_stat","record":{}}]}"""
        pushRaw("a", unknownEntity).assertError(HttpStatusCode.BadRequest, "validation_failed")
        pushRaw("a", "{not json").assertError(HttpStatusCode.BadRequest, "validation_failed")
        assertEquals(0, ownerInt("SELECT count(*) FROM sync.applied_changes WHERE user_id = '${a.uid}'"))
    }

    // ---- Account status ----

    @Test
    fun given_noAccountRow_when_syncing_then_404() = api {
        pushResponse("nobody", changes(workout())).assertError(HttpStatusCode.NotFound, "not_found")
        pullResponse("nobody", "since=0").assertError(HttpStatusCode.NotFound, "not_found")
    }

    @Test
    fun given_blockedOrDeletingAccount_when_syncing_then_403Or401() = api {
        setStatus(a.uid, "blocked")
        pushResponse("a", changes(workout())).assertError(HttpStatusCode.Forbidden, "forbidden")
        pullResponse("a", "since=0").assertError(HttpStatusCode.Forbidden, "forbidden")
        setStatus(a.uid, "deleting")
        pushResponse("a", changes(workout())).assertError(HttpStatusCode.Unauthorized, "unauthenticated")
        pullResponse("a", "since=0").assertError(HttpStatusCode.Unauthorized, "unauthenticated")
        assertEquals(0, ownerInt("SELECT count(*) FROM training.workouts WHERE user_id = '${a.uid}'"))
    }

    @Test
    fun given_noToken_when_syncing_then_401() = api {
        client.get("/v1/sync/pull?since=0").assertError(HttpStatusCode.Unauthorized, "unauthenticated")
    }

    // ---- Pull rules ----

    @Test
    fun given_oneTableFullerThanLimit_when_pulled_then_cursorStopsAtItsLimitThVersion_noRowSkipped() = api {
        // Versions: w1 < w2 < w3 < e1. Workouts is "full" at limit 2, so the page ends at w2's version; e1 (above it)
        // waits for the next page. A naive cursor (max version returned = e1) would skip w3 forever (C1).
        val w1 = workout()
        val w2 = workout()
        val w3 = workout()
        val e1 = exercise(w1.id)
        pushAll("a", w1, w2, w3, e1)

        val first = pull("a", limit = 2)
        assertEquals(listOf(w1.id, w2.id), first.workouts.map { it.id })
        assertEquals(emptyList(), first.workoutExercises)
        assertTrue(first.hasMore)
        assertEquals(first.workouts.last().serverVersion, first.cursor)

        val second = pull("a", since = first.cursor, limit = 2)
        assertEquals(listOf(w3.id), second.workouts.map { it.id })
        assertEquals(listOf(e1.id), second.workoutExercises.map { it.id })
        assertFalse(second.hasMore)
        assertEquals(second.workoutExercises.single().serverVersion, second.cursor)
    }

    @Test
    fun given_pushCommitsDuringPull_when_pulled_then_allTablesComeFromOneSnapshot() = api {
        val w0 = workout()
        pushAll("a", w0)
        val lateWorkout = id()
        val lateExercise = id()
        var injected = false
        onTableRead = { entity ->
            if (entity == SyncEntity.WORKOUT && !injected) {
                injected = true
                owner(
                    "INSERT INTO training.workouts (id, user_id, started_at, source) " +
                        "VALUES ('$lateWorkout', '${a.uid}', now(), 'empty')",
                )
                owner(
                    "INSERT INTO training.workout_exercises (id, workout_id, user_id, exercise_id, position) " +
                        "VALUES ('$lateExercise', '$lateWorkout', '${a.uid}', '$exercise1', 0)",
                )
            }
        }

        val first = pull("a")
        assertTrue(injected)
        // Read committed would return the late exercise without its workout and move the cursor past both (C2).
        assertEquals(listOf(w0.id), first.ids())
        onTableRead = {}
        assertEquals(listOf(lateWorkout, lateExercise), pull("a", since = first.cursor).ids())
    }

    @Test
    fun given_tombstones_when_pulledFromZero_then_leftOut_butSentToCursorAboveZero() = api {
        val kept = workout()
        val gone = workout()
        pushAll("a", kept, gone)
        pushAll("a", gone.copy(deleted = true))

        assertEquals(listOf(kept.id), pull("a").ids(), "a fresh phone has nothing to delete")
        val fromStart = pull("a", since = 1)
        assertEquals(listOf(kept.id, gone.id), fromStart.ids())
        assertTrue(fromStart.workouts.last().deleted)
    }

    @Test
    fun given_cursorFromAnotherDatabaseOrPurged_when_pulled_then_fullResyncRequired() = api {
        pushAll("a", workout())
        val last = pull("a").cursor

        assertResync(pull("a", since = last + 1_000_000), "a cursor beyond the sequence: reset or other database")

        owner("UPDATE sync.purge_state SET min_valid_version = $last WHERE id = 1")
        try {
            assertResync(pull("a", since = last - 1), "tombstones below the watermark were purged")
            assertFalse(pull("a", since = last).fullResyncRequired, "at the watermark nothing was missed")
            val fresh = pull("a")
            assertFalse(fresh.fullResyncRequired, "since = 0 downloads everything anyway")
            assertEquals(1, fresh.workouts.size)
        } finally {
            owner("UPDATE sync.purge_state SET min_valid_version = 0 WHERE id = 1")
        }
    }

    private fun assertResync(page: PullResult, why: String) {
        assertTrue(page.fullResyncRequired, why)
        assertEquals(0, page.cursor)
        assertFalse(page.hasMore)
        assertEquals(emptyList(), page.ids())
    }

    @Test
    fun given_badPullParams_when_pulled_then_400() = api {
        listOf("", "since=-1", "since=abc", "since=0&limit=0", "since=0&limit=1001", "since=0&limit=x").forEach {
            pullResponse("a", it).assertError(HttpStatusCode.BadRequest, "validation_failed")
        }
    }

    @Test
    fun given_pushedRecordCarriesServerFields_when_pulled_then_serverValuesWin() = api {
        val w = workout()
        val e = exercise(w.id)
        val sent = listOf(
            SyncChange.of(id(), w.copy(serverVersion = 1)),
            SyncChange.of(id(), e).let {
                it.copy(record = JsonObject(it.record + ("exerciseName" to Json.parseToJsonElement("\"Fake\""))))
            },
        )
        assertEquals(sent.map { it.changeId }, push("a", sent).applied)
        val page = pull("a")
        assertTrue(page.workouts.single().serverVersion!! > 1)
        assertEquals("Barbell Bench Press - Medium Grip", page.workoutExercises.single().exerciseName)
        assertNull(page.workouts.single().programId)
    }
}
