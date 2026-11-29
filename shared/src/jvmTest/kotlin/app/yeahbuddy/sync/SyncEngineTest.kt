// The sync engine end to end against a real in-memory SQLite database and a fake sync API (MockEngine): ownership,
// push (coalesced, parent-first, outbox entries dropped exactly), pull (pending rows skipped, page + cursor in one
// transaction, hasMore loop, re-key, tombstones, unknown values), full resync, error outcomes and single-flight runs.
package app.yeahbuddy.sync

import app.yeahbuddy.crash.CrashReporter
import app.yeahbuddy.db.Personal_record
import app.yeahbuddy.db.TrainingRows.set
import app.yeahbuddy.db.TrainingRows.workout
import app.yeahbuddy.db.TrainingRows.workoutExercise
import app.yeahbuddy.db.User_exercise_setting
import app.yeahbuddy.db.YeahBuddyDatabase
import app.yeahbuddy.db.freshDriver
import app.yeahbuddy.db.rows
import app.yeahbuddy.model.sync.PersonalRecordDto
import app.yeahbuddy.model.sync.PushResult
import app.yeahbuddy.model.sync.RejectedChange
import app.yeahbuddy.model.sync.SyncEntity
import app.yeahbuddy.model.sync.UserExerciseSettingDto
import app.yeahbuddy.model.sync.WorkoutDto
import app.yeahbuddy.model.sync.WorkoutExerciseDto
import app.yeahbuddy.model.sync.WorkoutSetDto
import app.yeahbuddy.sync.FakeSyncServer.Companion.page
import app.yeahbuddy.sync.FakeSyncServer.Reply
import app.yeahbuddy.testing.TestClock
import app.yeahbuddy.testing.awaitUntil
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

class SyncEngineTest {

    private val driver = freshDriver()
    private val db = YeahBuddyDatabase(driver)
    private val server = FakeSyncServer()
    private val clock = TestClock()
    private val recorded = mutableListOf<Throwable>()
    private val crash = object : CrashReporter {
        override fun start() = Unit

        override fun record(throwable: Throwable) {
            recorded += throwable
        }
    }

    /** Who Firebase says is signed in right now: the account whose token every request carries. */
    @Volatile private var currentUid: String? = UID
    private val engine = engine()
    private var outboxSeq = 0

    init {
        db.syncQueries.setOwner(UID)
    }

    private fun engine(batcher: OutboxBatcher = OutboxBatcher()) = SyncEngine(
        api = server.api(),
        local = SyncLocalStore(db, Dispatchers.Unconfined),
        clock = clock,
        crash = crash,
        currentUid = { currentUid },
        batcher = batcher,
    )

    private suspend fun sync(uid: String? = UID, isGuest: Boolean = false) = engine.sync(uid, isGuest)

    // ---- local data helpers ----

    /** An outbox entry for [rowId] in [table], newer than every earlier one; returns its change id. */
    private fun outbox(table: String, rowId: String): String {
        val id = "c%03d".format(++outboxSeq)
        db.trainingQueries.insertOutbox(id, table, rowId, "upsert", outboxSeq.toLong())
        return id
    }

    private fun localWorkout(id: String, title: String? = null, pending: Boolean = false) {
        db.workoutQueries.upsertWorkout(workout(id).copy(title = title))
        if (pending) outbox("workout", id)
    }

    /** A synced workout with one exercise and one set (no outbox entries). */
    private fun syncedTree(workoutId: String) {
        localWorkout(workoutId)
        db.workoutQueries.upsertWorkoutExercise(workoutExercise("$workoutId-e", workoutId))
        db.workoutQueries.upsertSet(set("$workoutId-s", "$workoutId-e"))
    }

    private fun outboxRows() = db.trainingQueries.outboxOldestFirst(Long.MAX_VALUE).executeAsList()

    private fun title(id: String) = db.workoutQueries.workoutById(id).executeAsOneOrNull()?.title

    private fun workoutIds() = driver.rows("SELECT id FROM workout ORDER BY id", 1)

    private fun state() = db.syncQueries.state().executeAsOne()

    // ---- ownership ----

    @Test
    fun given_dataOwnedByAnotherAccount_when_synced_then_notAllowed_andNothingSent() = runTest {
        localWorkout("w1", pending = true)

        currentUid = "uid-b" // Firebase is on B too
        val outcome = sync(uid = "uid-b")

        assertEquals(SyncOutcome.NotAllowed, outcome)
        assertEquals(emptyList(), server.requests.toList())
        assertEquals(1, outboxRows().size)
    }

    @Test
    fun given_unownedLocalData_when_aRealAccountSyncs_then_notAllowed_andNothingSent() = runTest {
        driver.execute(null, "UPDATE sync_state SET owner_uid = NULL", 0)
        localWorkout("w1", pending = true)

        currentUid = "uid-b" // Firebase is on B too
        assertEquals(SyncOutcome.NotAllowed, sync(uid = "uid-b"))
        assertEquals(emptyList(), server.requests.toList())
    }

    @Test
    fun given_legacyM05Data_when_theFirstAccountSyncs_then_adoptedAndPushed() = runTest {
        driver.execute(null, "UPDATE sync_state SET owner_uid = NULL, legacy_unowned = 1", 0)
        localWorkout("w1", pending = true)

        currentUid = "uid-b" // Firebase is on B too
        val outcome = sync(uid = "uid-b")

        assertEquals(SyncOutcome.Success(pushed = 1, pulled = 0), outcome)
        assertEquals("uid-b", state().owner_uid)
        assertEquals(false, state().legacy_unowned)
        assertEquals(listOf("push", "pull 0"), server.requests.toList())
    }

    // ---- the account signed in right now (an account switch is under way) ----

    @Test
    fun given_firebaseAlreadyOnAnotherAccount_when_theOwnersSyncRuns_then_notAllowed_andNothingSent() = runTest {
        localWorkout("w1", pending = true)
        currentUid = "uid-b" // signed in as B; the session hasn't caught up yet

        val outcome = sync(uid = UID, isGuest = true)

        assertEquals(SyncOutcome.NotAllowed, outcome)
        assertEquals(emptyList(), server.requests.toList())
        assertEquals(1, outboxRows().size)
    }

    @Test
    fun given_legacyM05Data_and_firebaseOnAnotherAccount_when_synced_then_notAdopted() = runTest {
        driver.execute(null, "UPDATE sync_state SET owner_uid = NULL, legacy_unowned = 1", 0)
        localWorkout("w1", pending = true)
        currentUid = "uid-c"

        assertEquals(SyncOutcome.NotAllowed, sync(uid = "uid-b"))
        assertEquals(null, state().owner_uid)
        assertEquals(true, state().legacy_unowned)
        assertEquals(emptyList(), server.requests.toList())
    }

    @Test
    fun given_theAccountSwitchesBetweenPushBatches_when_syncing_then_theRunStops_andTheRestStaysQueued() = runTest {
        localWorkout("w1", pending = true)
        localWorkout("w2", pending = true)
        server.onPush = { currentUid = "uid-b" }

        val outcome = engine(OutboxBatcher(maxChanges = 1)).sync(UID, false)

        assertEquals(SyncOutcome.NotAllowed, outcome)
        assertEquals(listOf("push"), server.requests.toList())
        assertEquals(1, outboxRows().size)
    }

    @Test
    fun given_theAccountSwitchesDuringThePush_when_syncing_then_nothingIsPulled() = runTest {
        localWorkout("w1", pending = true)
        server.onPush = { currentUid = "uid-b" }

        assertEquals(SyncOutcome.NotAllowed, sync())
        assertEquals(listOf("push"), server.requests.toList())
    }

    @Test
    fun given_theAccountSwitchesDuringAPullPage_when_syncing_then_thePageIsNotApplied_andNoMoreArePulled() = runTest {
        server.pulls += Reply.Page(page(cursor = 10, hasMore = true, workouts = listOf(workoutDto("w1", sv = 10))))
        server.pulls += Reply.Page(page(cursor = 20, workouts = listOf(workoutDto("w2", sv = 20))))
        server.onPull = { currentUid = "uid-b" }

        assertEquals(SyncOutcome.NotAllowed, sync())
        assertEquals(listOf("pull 0"), server.requests.toList())
        assertEquals(emptyList(), workoutIds())
        assertEquals(0L, state().cursor)
    }

    // ---- push ----

    @Test
    fun given_childrenLoggedFirst_when_pushed_then_parentFirst_andAppliedSkippedRejectedAllDropped() = runTest {
        db.workoutQueries.upsertSet(set("s1", "e1"))
        val setChange = outbox("workout_set", "s1")
        db.workoutQueries.upsertWorkoutExercise(workoutExercise("e1", "w1"))
        val exerciseChange = outbox("workout_exercise", "e1")
        localWorkout("w1", pending = true)
        server.answer = {
            PushResult(
                applied = listOf(it.changes[0].changeId),
                skipped = listOf(exerciseChange),
                rejected = listOf(RejectedChange(setChange, "not_found")),
            )
        }

        val outcome = sync()

        assertEquals(SyncOutcome.Success(pushed = 3, pulled = 0), outcome)
        val push = server.pushes.single()
        assertEquals(
            listOf(SyncEntity.WORKOUT, SyncEntity.WORKOUT_EXERCISE, SyncEntity.SET),
            push.changes.map {
                it.entity
            },
        )
        assertEquals(emptyList(), outboxRows())
        assertEquals(listOf("push", "pull 0"), server.requests.toList()) // push before pull
    }

    @Test
    fun given_manyEditsToOneRow_when_pushed_then_oneChange_withTheNewestIdAndCurrentData() = runTest {
        localWorkout("w1", title = "first", pending = true)
        outbox("workout", "w1")
        db.workoutQueries.upsertWorkout(workout("w1").copy(title = "Pull day"))
        val newest = outbox("workout", "w1")

        sync()

        val change = server.pushes.single().changes.single()
        assertEquals(newest, change.changeId)
        assertEquals("Pull day", change.record["title"]?.jsonPrimitive?.content)
        assertEquals(emptyList(), outboxRows())
    }

    @Test
    fun given_anEditDuringThePush_when_answered_then_theNewEntrySurvivesForTheNextRun() = runTest {
        localWorkout("w1", title = "a", pending = true)
        var edit: String? = null
        server.onPush = {
            db.workoutQueries.upsertWorkout(workout("w1").copy(title = "b"))
            edit = outbox("workout", "w1")
        }

        sync()

        assertEquals(listOf(edit), outboxRows().map { it.change_id })
    }

    @Test
    fun given_aChangeMissingFromTheAnswer_when_pushed_then_itsEntriesKept() = runTest {
        localWorkout("w1", pending = true)
        localWorkout("w2", pending = true)
        server.answer =
            { PushResult(applied = listOf(it.changes[0].changeId), skipped = listOf(), rejected = listOf()) }

        val outcome = sync()

        assertEquals(SyncOutcome.Success(pushed = 1, pulled = 0), outcome)
        assertEquals(listOf("w2"), outboxRows().map { it.row_id })
    }

    @Test
    fun given_413_when_pushing_then_batchHalvedUntilAccepted() = runTest {
        (1..4).forEach { localWorkout("w$it", pending = true) }
        server.pushReply = { if (it.changes.size > 2) Reply.Status(HttpStatusCode.PayloadTooLarge) else null }

        val outcome = sync()

        assertEquals(SyncOutcome.Success(pushed = 4, pulled = 0), outcome)
        assertEquals(listOf(4, 2, 2), server.pushes.map { it.changes.size })
        assertEquals(
            listOf("w1", "w2", "w3", "w4"),
            server.pushes.drop(1).flatMap { p ->
                p.changes.map { it.record["id"]!!.jsonPrimitive.content }
            },
        )
        assertEquals(emptyList(), outboxRows())
    }

    @Test
    fun given_413_forOneChange_when_pushing_then_failed_andOutboxKept() = runTest {
        localWorkout("w1", pending = true)
        server.pushReply = { Reply.Status(HttpStatusCode.PayloadTooLarge) }

        val outcome = sync()

        assertEquals(SyncOutcome.Failed(30.seconds), outcome)
        assertEquals(1, outboxRows().size)
        assertEquals(listOf("push"), server.requests.toList())
    }

    // ---- pull ----

    @Test
    fun given_pulledRows_when_applied_then_everyTableWritten_cursorSaved_andRequestCarriesSinceAndLimit() = runTest {
        server.pulls += Reply.Page(
            page(
                cursor = 50,
                workouts = listOf(workoutDto("w1", "Pull", sv = 41)),
                exercises = listOf(exerciseDto("e1", "w1", name = "Barbell Bench Press - Medium Grip", sv = 42)),
                sets = listOf(setDto("s1", "e1", weightKg = 62.5, sv = 43)),
                records = listOf(PersonalRecordDto("r1", "bench", "e1rm", 84.0, "s1", T, T, false, 44)),
                settings = listOf(UserExerciseSettingDto("u1", "bench", 120, null, null, 2.5, T, false, 45)),
            ),
        )

        val outcome = sync()

        assertEquals(SyncOutcome.Success(pushed = 0, pulled = 5), outcome)
        assertEquals(listOf(SyncEngine.PULL_LIMIT), server.pullLimits.toList())
        assertEquals("Pull", title("w1"))
        val exercise = db.workoutQueries.exercisesOf("w1").executeAsOne()
        assertEquals("Barbell Bench Press - Medium Grip", exercise.exercise_name) // catalog on this phone is empty
        assertEquals(listOf("s1|62.5|43"), driver.rows("SELECT id, weight_kg, server_version FROM workout_set", 3))
        assertEquals(84.0, db.trainingQueries.recordsOf("bench").executeAsOne().value_)
        assertEquals(120L, db.trainingQueries.settingOf("bench").executeAsOne().rest_seconds)
        assertEquals(50L, state().cursor)
        assertEquals(clock.nowMs(), state().last_success_at)
    }

    @Test
    fun given_localExerciseWithAPlan_when_pulled_then_serverFieldsUpdated_andPhoneOnlyColumnsKept() = runTest {
        db.workoutQueries.upsertWorkoutExercise(
            workoutExercise("e1", "w1", name = "Old").copy(rep_min = 8, rep_max = 12, rest_seconds = 90),
        )
        server.pulls +=
            Reply.Page(page(cursor = 9, exercises = listOf(exerciseDto("e1", "w1", name = "Bench", sv = 9))))

        sync()

        val row = db.syncQueries.workoutExerciseById("e1").executeAsOne()
        assertEquals("Bench", row.exercise_name)
        assertEquals(9L, row.server_version)
        assertEquals(listOf(8L, 12L, 90L), listOf(row.rep_min, row.rep_max, row.rest_seconds))
    }

    @Test
    fun given_aRowEditedDuringThePush_when_theServerCopyIsPulled_then_theLocalEditWins() = runTest {
        localWorkout("w1", title = "Mine", pending = true)
        server.onPush = {
            db.workoutQueries.upsertWorkout(workout("w1").copy(title = "Mine, edited"))
            outbox("workout", "w1")
        }
        server.pulls += Reply.Page(
            page(
                cursor = 10,
                workouts = listOf(workoutDto("w1", "Theirs", sv = 9), workoutDto("w2", "Other", sv = 10)),
            ),
        )

        val outcome = sync()

        assertEquals("Mine, edited", title("w1"))
        assertEquals(0L, db.workoutQueries.workoutById("w1").executeAsOne().server_version)
        assertEquals("Other", title("w2"))
        assertEquals(SyncOutcome.Success(pushed = 1, pulled = 1), outcome)
        assertEquals(listOf("w1"), outboxRows().map { it.row_id })
        assertEquals(10L, state().cursor)
    }

    @Test
    fun given_hasMore_when_pulling_then_pagesFollowedWithEachCursor_untilTheLast() = runTest {
        server.pulls += Reply.Page(page(cursor = 10, hasMore = true, workouts = listOf(workoutDto("w1", sv = 10))))
        server.pulls += Reply.Page(page(cursor = 20, hasMore = true, workouts = listOf(workoutDto("w2", sv = 20))))
        server.pulls += Reply.Page(page(cursor = 25, workouts = listOf(workoutDto("w3", sv = 25))))

        val outcome = sync()

        assertEquals(SyncOutcome.Success(pushed = 0, pulled = 3), outcome)
        assertEquals(listOf("pull 0", "pull 10", "pull 20"), server.requests.toList())
        assertEquals(25L, state().cursor)
        assertEquals(listOf("w1", "w2", "w3"), workoutIds())
    }

    @Test
    fun given_aSavedCursor_when_synced_then_pullStartsThere() = runTest {
        db.syncQueries.saveCursor(cursor = 77, lastSuccessAt = 1)

        sync()

        assertEquals(listOf("pull 77"), server.requests.toList())
    }

    @Test
    fun given_aPulledRowTheDatabaseRefuses_when_applied_then_onlyItSkipped_theRestAndCursorSaved_andNoValueLogged() =
        runTest {
            db.workoutQueries.upsertSet(set("s1", "e1"))
            server.pulls += Reply.Page(
                page(
                    cursor = 30,
                    workouts = listOf(workoutDto("w9", sv = 28)),
                    sets = listOf(
                        setDto("s1", "e1", reps = 5_000, sv = 29), // the phone's CHECK refuses the UPDATE
                        setDto("s2", "e1", sv = 30),
                    ),
                ),
            )

            val outcome = sync()

            assertEquals(SyncOutcome.Success(pushed = 0, pulled = 2), outcome) // never stuck on that row
            assertEquals(listOf("w9"), workoutIds())
            assertEquals(listOf("s1|8", "s2|8"), driver.rows("SELECT id, reps FROM workout_set ORDER BY id", 2))
            assertEquals(30L, state().cursor)
            val error = assertIs<SkippedSyncRowException>(recorded.single())
            assertEquals("Pulled set skipped: SQLiteException", error.message)
        }

    @Test
    fun given_aNewPulledRowTheDatabaseRefuses_when_applied_then_reportedAsRefused_notCounted_andCursorSaved() =
        runTest {
            server.pulls += Reply.Page(
                page(
                    cursor = 30,
                    sets = listOf(
                        setDto("s1", "e1", reps = 5_000, sv = 29), // new on this phone: INSERT OR IGNORE drops it
                        setDto("s2", "e1", sv = 30),
                    ),
                ),
            )

            val outcome = sync()

            assertEquals(SyncOutcome.Success(pushed = 0, pulled = 1), outcome)
            assertEquals(listOf("s2"), driver.rows("SELECT id FROM workout_set ORDER BY id", 1))
            assertEquals(30L, state().cursor)
            val error = assertIs<SkippedSyncRowException>(recorded.single())
            assertEquals("Pulled set skipped: IgnoredByConstraint", error.message)
        }

    @Test
    fun given_rejectedChanges_when_pushed_then_oneReportPerEntityAndCode_withoutTheirData() = runTest {
        localWorkout("w1", title = "Leg day secret", pending = true)
        db.workoutQueries.upsertWorkoutExercise(workoutExercise("e1", "w1"))
        db.workoutQueries.upsertSet(set("s1", "e1"))
        db.workoutQueries.upsertSet(set("s2", "e1", position = 1))
        outbox("workout_exercise", "e1")
        outbox("workout_set", "s1")
        outbox("workout_set", "s2")
        server.answer = { push ->
            val byEntity = push.changes.groupBy { it.entity }
            PushResult(
                applied = byEntity.getValue(SyncEntity.WORKOUT_EXERCISE).map { it.changeId },
                skipped = listOf(),
                rejected = byEntity.getValue(SyncEntity.SET).map { RejectedChange(it.changeId, "not_found") } +
                    byEntity.getValue(SyncEntity.WORKOUT).map { RejectedChange(it.changeId, "validation_failed") },
            )
        }

        sync()

        assertEquals(
            listOf("Pushed set rejected: not_found", "Pushed workout rejected: validation_failed"),
            recorded.map { assertIs<RejectedSyncChangeException>(it).message }.sortedBy { it },
        )
        assertEquals(emptyList(), outboxRows())
    }

    @Test
    fun given_aLocalSettingUnderAnotherId_when_theServerSettingIsPulled_then_reKeyedToTheServerId() = runTest {
        db.trainingQueries.upsertSetting(User_exercise_setting("local", "bench", 60, null, null, null, 0, 0, 0, false))
        server.pulls += Reply.Page(
            page(cursor = 5, settings = listOf(UserExerciseSettingDto("srv", "bench", 150, 8, 12, null, T, false, 5))),
        )

        sync()

        assertEquals(
            listOf("srv|150|5"),
            driver.rows("SELECT id, rest_seconds, server_version FROM user_exercise_setting", 3),
        )
    }

    @Test
    fun given_aPendingLocalSettingUnderAnotherId_when_pulled_then_reKeyed_andTheLocalEditStillWins() = runTest {
        db.trainingQueries.upsertSetting(User_exercise_setting("local", "bench", 60, null, null, null, 0, 0, 0, false))
        outbox("user_exercise_setting", "local")
        server.answer = { PushResult(listOf(), listOf(), listOf()) } // never answered: still pending at the pull
        server.pulls += Reply.Page(
            page(cursor = 5, settings = listOf(UserExerciseSettingDto("srv", "bench", 150, 8, 12, null, T, false, 5))),
        )

        sync()

        assertEquals(listOf("srv|60"), driver.rows("SELECT id, rest_seconds FROM user_exercise_setting", 2))
        assertEquals(listOf("srv"), outboxRows().map { it.row_id })
    }

    @Test
    fun given_aPulledWorkoutTombstone_when_applied_then_itsExercisesAndSetsAreTombstonedToo() = runTest {
        syncedTree("w1")
        syncedTree("w2")
        server.pulls += Reply.Page(page(cursor = 8, workouts = listOf(workoutDto("w1", sv = 8, deleted = true))))

        sync()

        assertEquals(
            listOf("w1-e|1", "w2-e|0"),
            driver.rows("SELECT id, deleted FROM workout_exercise ORDER BY id", 2),
        )
        assertEquals(listOf("w1-s|1", "w2-s|0"), driver.rows("SELECT id, deleted FROM workout_set ORDER BY id", 2))
    }

    @Test
    fun given_aPulledRowWithAnUnknownValue_when_applied_then_onlyThatRowSkipped_andTheValueNeverLogged() = runTest {
        server.pulls += Reply.Page(
            page(
                cursor = 3,
                workouts = listOf(workoutDto("w1", sv = 2, source = "smartwatch"), workoutDto("w2", sv = 3)),
            ),
        )

        val outcome = sync()

        assertEquals(SyncOutcome.Success(pushed = 0, pulled = 1), outcome)
        assertEquals(listOf("w2"), workoutIds())
        assertEquals(3L, state().cursor)
        val error = assertIs<UnknownSyncValueException>(recorded.single())
        assertTrue("workout.source" in error.message.orEmpty())
        assertTrue("smartwatch" !in error.message.orEmpty())
    }

    // ---- full resync ----

    @Test
    fun given_fullResyncRequired_when_synced_then_pushFirst_keepUnsentAndActive_dropTheRest_andPullFromZero() =
        runTest {
            db.syncQueries.saveCursor(cursor = 5, lastSuccessAt = 1)
            syncedTree("w-old")
            syncedTree("w-active")
            db.trainingQueries.saveActiveSession("w-active", null, null, null, null)
            localWorkout("w-edit", title = "synced")
            localWorkout("w-new", pending = true)
            db.trainingQueries.upsertRecord(Personal_record("r-old", "bench", "e1rm", 80.0, null, 0, 0, 0, 0, false))
            server.onPush = {
                // the user edits w-edit while the push is in flight: still unsent at the resync
                db.workoutQueries.upsertWorkout(workout("w-edit").copy(title = "edited"))
                outbox("workout", "w-edit")
            }
            server.pulls += Reply.Page(page(cursor = 0, fullResyncRequired = true))
            server.pulls +=
                Reply.Page(page(cursor = 30, workouts = listOf(workoutDto("w-new", "from server", sv = 30))))

            val outcome = sync()

            assertEquals(SyncOutcome.Success(pushed = 1, pulled = 1), outcome)
            assertEquals(listOf("push", "pull 5", "pull 0"), server.requests.toList())
            assertEquals(listOf("w-active", "w-edit", "w-new"), workoutIds())
            assertEquals("edited", title("w-edit"))
            assertEquals(listOf("w-active-e"), driver.rows("SELECT id FROM workout_exercise", 1))
            assertEquals(listOf("w-active-s"), driver.rows("SELECT id FROM workout_set", 1))
            assertEquals(emptyList(), driver.rows("SELECT id FROM personal_record", 1))
            assertEquals(30L, state().cursor)
        }

    @Test
    fun given_fullResyncAskedAgainAfterResetting_when_synced_then_failedInsteadOfLooping() = runTest {
        server.pulls += Reply.Page(page(cursor = 0, fullResyncRequired = true))
        server.pulls += Reply.Page(page(cursor = 0, fullResyncRequired = true))

        assertIs<SyncOutcome.Failed>(sync())
        assertEquals(listOf("pull 0", "pull 0"), server.requests.toList())
    }

    // ---- errors ----

    @Test
    fun given_401_403_or_404_when_pushing_then_needsSession_noPull_andOutboxKept() = runTest {
        listOf(401 to "unauthenticated", 403 to "account_blocked", 404 to "not_found").forEach { (status, code) ->
            server.requests.clear()
            if (outboxRows().isEmpty()) localWorkout("w$status", pending = true)
            server.pushReply = { Reply.Status(HttpStatusCode.fromValue(status), code) }

            val outcome = sync()

            assertEquals(SyncOutcome.NeedsSession(status, code), outcome)
            assertTrue(server.requests.none { it.startsWith("pull") }, "$status")
            assertEquals(1, outboxRows().size)
        }
    }

    @Test
    fun given_403_when_pulling_then_needsSession_andCursorKept() = runTest {
        server.pulls += Reply.Status(HttpStatusCode.Forbidden, "account_blocked")

        assertEquals(SyncOutcome.NeedsSession(403, "account_blocked"), sync())
        assertEquals(0L, state().cursor)
    }

    @Test
    fun given_429_when_synced_then_rateLimitedForRetryAfter_orAMinuteWithoutIt() = runTest {
        server.pulls += Reply.Status(HttpStatusCode.TooManyRequests, "rate_limited", retryAfter = "120")
        server.pulls += Reply.Status(HttpStatusCode.TooManyRequests, "rate_limited")

        assertEquals(SyncOutcome.RateLimited(120.seconds), sync())
        assertEquals(SyncOutcome.RateLimited(1.minutes), sync())
    }

    @Test
    fun given_failuresInARow_when_synced_then_backoffDoublesFrom30sUpTo15min_andResetsAfterASuccess() = runTest {
        repeat(7) { server.pulls += Reply.Offline }

        val backoffs = (1..7).map { assertIs<SyncOutcome.Failed>(sync()).backoff }
        sync() // a success
        server.pulls += Reply.Status(HttpStatusCode.InternalServerError)

        assertEquals(
            listOf(30.seconds, 60.seconds, 120.seconds, 240.seconds, 480.seconds, 15.minutes, 15.minutes),
            backoffs,
        )
        assertEquals(SyncOutcome.Failed(30.seconds), sync())
    }

    // ---- single flight ----

    @Test
    fun given_aRunInFlight_when_moreRequestsArrive_then_theyShareExactlyOneMoreRun() = runTest {
        val release = CompletableDeferred<Unit>()
        server.pulls += Reply.Hold(release)
        val first = async(Dispatchers.Default) { sync() }
        awaitUntil { server.requests.size == 1 }

        val more = (1..3).map { async(Dispatchers.Default) { sync() } }
        withContext(Dispatchers.Default) { delay(200) } // let the three queue behind the running one
        assertEquals(1, server.requests.size) // nothing overlaps the run in flight
        release.complete(Unit)
        val outcomes = (listOf(first) + more).awaitAll()

        assertEquals(listOf("pull 0", "pull 0"), server.requests.toList())
        outcomes.forEach { assertIs<SyncOutcome.Success>(it) }
    }

    private companion object {
        const val UID = "uid-a"
        val T: Instant = Instant.parse("2026-11-24T10:00:00Z")

        fun workoutDto(
            id: String,
            title: String? = null,
            sv: Long,
            deleted: Boolean = false,
            source: String = "empty",
        ) = WorkoutDto(id, T, T, source, null, title, null, null, T, deleted, sv)

        fun exerciseDto(id: String, workoutId: String, name: String, sv: Long) =
            WorkoutExerciseDto(id, workoutId, "bench", 0, null, T, false, sv, exerciseName = name)

        fun setDto(id: String, exerciseId: String, reps: Int = 8, weightKg: Double = 60.0, sv: Long) =
            WorkoutSetDto(id, exerciseId, 0, "working", reps, weightKg, null, null, T, false, T, false, sv)
    }
}
