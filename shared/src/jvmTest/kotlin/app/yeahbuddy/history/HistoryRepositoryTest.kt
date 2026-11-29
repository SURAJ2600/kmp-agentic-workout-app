// HistoryRepository against a real in-memory SQLite DB (JVM): what counts (finished, non-deleted rows only), the
// catalog/program joins, live re-reads after a finish, a sync pull and a delete, and that the queries stay on indexes
// on ~3 years of history (EXPLAIN QUERY PLAN).
package app.yeahbuddy.history

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlCursor
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.db.SqlPreparedStatement
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import app.cash.turbine.test
import app.yeahbuddy.db.TrainingRows.set
import app.yeahbuddy.db.TrainingRows.workout
import app.yeahbuddy.db.TrainingRows.workoutExercise
import app.yeahbuddy.db.YeahBuddyDatabase
import app.yeahbuddy.model.sync.PullResult
import app.yeahbuddy.model.sync.WorkoutDto
import app.yeahbuddy.model.sync.WorkoutExerciseDto
import app.yeahbuddy.model.sync.WorkoutSetDto
import app.yeahbuddy.rules.SetKind
import app.yeahbuddy.sync.SyncLocalStore
import app.yeahbuddy.testing.WorkoutFixtures
import app.yeahbuddy.workout.WorkoutTestGraph
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

class HistoryRepositoryTest {

    private val driver =
        SqlCapture(JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { YeahBuddyDatabase.Schema.create(it) })
    private val g = WorkoutTestGraph(driver = driver)
    private val q = g.db.workoutQueries
    private val history = HistoryRepository(g.db, g.repo, Dispatchers.Unconfined)

    // ---- what counts ----

    @Test
    fun given_tombstonesAtEachLevel_andAnOpenWorkout_when_windowRead_then_onlyLiveCompletedSetsOfFinishedWorkouts() =
        runTest {
            q.upsertWorkout(workout("live", startedAt = 1_000))
            q.upsertWorkoutExercise(workoutExercise("live-e1", "live", position = 0))
            q.upsertSet(set("kept", "live-e1", position = 0))
            q.upsertSet(set("setTombstoned", "live-e1", position = 1, deleted = true))
            q.upsertSet(set("planned", "live-e1", position = 2, completedAt = null))
            q.upsertWorkoutExercise(workoutExercise("live-e2", "live", position = 1, deleted = true))
            q.upsertSet(set("underTombstonedExercise", "live-e2"))
            seedWorkout("workoutTombstoned", startedAt = 2_000, deleted = true)
            seedWorkout("open", startedAt = 3_000, endedAt = null)

            val window = history.observeWindow(0).first()

            assertEquals(listOf("live"), window.map { it.id })
            assertEquals(1, window.single().sets.size)
            assertEquals(listOf("live"), history.observeHistory(LIMIT).first().map { it.id })
            assertEquals(listOf(1_000L), history.observeStartTimes().first())
        }

    @Test
    fun given_finishedWorkoutWithNoCompletedSet_when_read_then_itStillCountsAsASession() = runTest {
        q.upsertWorkout(workout("empty", startedAt = 1_000))
        q.upsertWorkoutExercise(workoutExercise("empty-e", "empty"))
        q.upsertSet(set("planned", "empty-e", completedAt = null))

        val only = history.observeWindow(0).first().single()

        assertEquals("empty", only.id)
        assertTrue(only.sets.isEmpty())
    }

    @Test
    fun given_workoutsAroundTheWindowStart_when_windowRead_then_startedAtOrAfterItIncluded() = runTest {
        seedWorkout("before", startedAt = 999)
        seedWorkout("atStart", startedAt = 1_000)
        seedWorkout("after", startedAt = 5_000)

        assertEquals(listOf("atStart", "after"), history.observeWindow(1_000).first().map { it.id })
    }

    // ---- mapping ----

    @Test
    fun given_catalogAndProgramRows_when_read_then_tagMusclesAndProgramSplitMapped_andMissingOnesGiveNulls() = runTest {
        g.catalog(WorkoutFixtures.exercise("row", primaryMuscles = listOf("lats", "biceps"), split = "pull"))
        g.program(WorkoutFixtures.program("prog", split = "legs"))
        q.upsertWorkout(
            workout("w", startedAt = 1_000).copy(program_id = "prog", title = "Back day", calories_est = 320),
        )
        q.upsertWorkoutExercise(workoutExercise("w-e1", "w", exerciseId = "row", position = 0))
        q.upsertSet(set("s1", "w-e1", kind = "warmup", weightKg = null, reps = 10))
        q.upsertWorkoutExercise(workoutExercise("w-e2", "w", exerciseId = "goneFromCatalog", position = 1))
        q.upsertSet(set("s2", "w-e2", weightKg = 40.0, reps = 8))
        q.upsertWorkout(workout("noProgram", startedAt = 9_000).copy(program_id = "notOnThisPhone"))

        val (w, noProgram) = history.observeWindow(0).first()

        assertEquals("Back day", w.title)
        assertEquals(320, w.caloriesEst)
        assertEquals(1_000L + HOUR_MS, w.endedAtMs)
        assertEquals("legs", w.programSplit)
        val (known, unknown) = w.sets
        assertEquals("row", known.exerciseId)
        assertEquals(SetKind.WARMUP, known.kind)
        assertNull(known.weightKg)
        assertEquals(10, known.reps)
        assertEquals("pull", known.pplTag)
        assertEquals(listOf("lats", "biceps"), known.primaryMuscles)
        assertNull(unknown.pplTag)
        assertEquals(emptyList(), unknown.primaryMuscles)
        assertEquals(40.0, unknown.weightKg)
        assertNull(noProgram.programSplit)
    }

    @Test
    fun given_manyWorkouts_when_historyPageRead_then_newestFirst_futureDatedOnTop_andLimitRespected() = runTest {
        seedWorkout("old", startedAt = 1_000)
        seedWorkout("mid", startedAt = 2_000)
        seedWorkout("new", startedAt = 3_000)
        seedWorkout("future", startedAt = 9_000_000_000_000) // a phone clock set years ahead

        assertEquals(listOf("future", "new", "mid"), history.observeHistory(3).first().map { it.id })
        assertEquals(3, history.observeHistory(3).first()[1].sets.size) // the sets of each workout come along
        assertEquals(listOf(1_000L, 2_000L, 3_000L, 9_000_000_000_000L), history.observeStartTimes().first())
    }

    // ---- live ----

    @Test
    fun given_observingWindowAndStartTimes_when_aWorkoutIsLoggedAndFinished_then_bothReEmit() = runTest {
        g.catalog(WorkoutFixtures.exercise("bench"))
        history.observeWindow(0).test {
            assertEquals(emptyList(), awaitItem())
            val id = g.logSession("bench", 60.0 to 12, 60.0 to 10)

            val finished = awaitItem().single() // the open workout never showed up before the finish
            assertEquals(id, finished.id)
            assertEquals(listOf(12, 10), finished.sets.map { it.reps })
            assertEquals("push", finished.sets.first().pplTag)
            cancelAndIgnoreRemainingEvents()
        }
        history.observeStartTimes().test {
            assertEquals(1, awaitItem().size)
            g.logSession("bench", 62.5 to 12)
            assertEquals(2, awaitItem().size)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun given_observing_when_syncPullInsertsThenTombstonesRows_then_windowHistoryAndStartTimesFollow() = runTest {
        val local = SyncLocalStore(g.db, Dispatchers.Unconfined)
        val window = history.observeWindow(0)
        window.test {
            assertEquals(emptyList(), awaitItem())

            local.applyPage(
                page(1, listOf(workoutDto("pulled", sv = 1)), listOf(setDto("ps1", 8), setDto("ps2", 5))),
                0,
            )
            assertEquals(2, awaitItem().single().sets.size)

            local.applyPage(page(2, sets = listOf(setDto("ps2", 5, deleted = true))), 0) // a set deleted on phone B
            assertEquals(listOf(8), awaitItem().single().sets.map { it.reps })

            local.applyPage(page(3, listOf(workoutDto("pulled", sv = 3, deleted = true))), 0)
            assertEquals(emptyList(), awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
        assertEquals(emptyList(), history.observeHistory(LIMIT).first())
        assertEquals(emptyList(), history.observeStartTimes().first())
    }

    @Test
    fun given_detailOpen_when_theWorkoutIsDeleted_then_itEmitsNull_andUnknownOrOpenWorkoutsAreNull() = runTest {
        g.catalog(WorkoutFixtures.exercise("bench"))
        val id = g.logSession("bench", 60.0 to 12)

        history.detail(id).test {
            val snap = assertNotNull(awaitItem()).summary
            assertEquals(id, snap.workout.id)
            assertEquals(1, snap.exercises.single().sets.size)
            q.tombstoneWorkout(updatedAt = 1, id = id)
            assertNull(awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
        assertNull(history.detail("nope").first())
        seedWorkout("open", startedAt = 1_000, endedAt = null)
        assertNull(history.detail("open").first())
    }

    // ---- years of history ----

    @Test
    fun given_threeYearsOfHistory_when_windowAndHistoryPlanned_then_noTableScans() = runTest {
        seedYears()

        val plans = listOf(
            plan { history.observeWindow(SEED_START + 1_090 * DAY_MS).first() },
            plan { history.observeHistory(LIMIT).first() },
            plan { history.observeStartTimes().first() },
        )

        plans.forEach { lines ->
            println("EXPLAIN QUERY PLAN\n" + lines.joinToString("\n") { "  $it" })
            val scans = lines.filter { it.startsWith("SCAN") && "INDEX" !in it }
            assertTrue(scans.isEmpty(), "full table scan: $scans")
            assertTrue(lines.none { "workout_set" in it && it.startsWith("SCAN") }, "workout_set scanned: $lines")
        }
        assertEquals(LIMIT, history.observeHistory(LIMIT).first().size)
        assertEquals(SEED_WORKOUTS, history.observeStartTimes().first().size)
    }

    // ---- helpers ----

    /** A finished (unless [endedAt] = null) workout with one exercise and three completed 60 kg × 8 sets. */
    private fun seedWorkout(
        id: String,
        startedAt: Long,
        endedAt: Long? = startedAt + HOUR_MS,
        deleted: Boolean = false,
    ) {
        q.upsertWorkout(workout(id, startedAt = startedAt, endedAt = endedAt, deleted = deleted))
        q.upsertWorkoutExercise(workoutExercise("$id-e", id))
        repeat(3) { q.upsertSet(set("$id-s$it", "$id-e", position = it.toLong())) }
    }

    /** ~3 years, a workout every day: 1,000 workouts × 4 exercises × 6 sets = 24,000 sets. */
    private fun seedYears() = g.db.transaction {
        repeat(SEED_WORKOUTS) { w ->
            val id = "w$w"
            q.upsertWorkout(workout(id, startedAt = SEED_START + w * DAY_MS))
            repeat(EXERCISES) { e ->
                q.upsertWorkoutExercise(workoutExercise("$id-e$e", id, exerciseId = "x$e", position = e.toLong()))
                repeat(SETS) { s -> q.upsertSet(set("$id-e$e-s$s", "$id-e$e", position = s.toLong())) }
            }
        }
    }

    /** Runs [read] and returns SQLite's plan for the last SELECT it sent (the "detail" column, one line per step). */
    private suspend fun plan(read: suspend () -> Unit): List<String> {
        read()
        val (sql, binders) = assertNotNull(driver.last)
        return driver.executeQuery(null, "EXPLAIN QUERY PLAN $sql", { cursor ->
            QueryResult.Value(cursor.lines())
        }, 0, binders)
            .value
    }

    private fun SqlCursor.lines(): List<String> = buildList { while (next().value) add(getString(3).orEmpty()) }

    private fun page(cursor: Long, workouts: List<WorkoutDto> = emptyList(), sets: List<WorkoutSetDto> = emptyList()) =
        PullResult(
            cursor = cursor,
            hasMore = false,
            workouts = workouts,
            workoutExercises = if (workouts.any { !it.deleted }) listOf(exerciseDto()) else emptyList(),
            sets = sets,
            personalRecords = emptyList(),
            userExerciseSettings = emptyList(),
        )

    private fun workoutDto(id: String, sv: Long, deleted: Boolean = false) =
        WorkoutDto(id, T, T, "empty", null, null, null, null, T, deleted, sv)

    private fun exerciseDto() = WorkoutExerciseDto("pulled-e", "pulled", "bench", 0, null, T, false, 1, "Bench press")

    private fun setDto(id: String, reps: Int, deleted: Boolean = false) =
        WorkoutSetDto(id, "pulled-e", reps, "working", reps, 60.0, null, null, T, false, T, deleted, 2)

    /** Remembers the last SELECT (SQL + its parameter binder) so the test can ask SQLite how it plans it. */
    private class SqlCapture(private val delegate: SqlDriver) : SqlDriver by delegate {
        var last: Pair<String, (SqlPreparedStatement.() -> Unit)?>? = null

        override fun <R> executeQuery(
            identifier: Int?,
            sql: String,
            mapper: (SqlCursor) -> QueryResult<R>,
            parameters: Int,
            binders: (SqlPreparedStatement.() -> Unit)?,
        ): QueryResult<R> {
            if (!sql.startsWith("EXPLAIN")) last = sql to binders
            return delegate.executeQuery(identifier, sql, mapper, parameters, binders)
        }
    }

    private companion object {
        const val LIMIT = 30
        const val HOUR_MS = 3_600_000L
        const val DAY_MS = 24 * HOUR_MS
        const val SEED_WORKOUTS = 1_000
        const val EXERCISES = 4
        const val SETS = 6
        const val SEED_START = 1_700_000_000_000L
        val T: Instant = Instant.parse("2026-11-24T10:00:00Z")
    }
}
