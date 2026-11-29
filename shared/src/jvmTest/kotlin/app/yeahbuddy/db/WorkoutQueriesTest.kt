// Exercises the SQLDelight-generated workout queries against an in-memory SQLite DB (JVM only: fast, no device):
// the active workout, course order, history for progression/PRs, idempotent completion, outbox and session rows.
package app.yeahbuddy.db

import app.yeahbuddy.db.TrainingRows.logSession
import app.yeahbuddy.db.TrainingRows.set
import app.yeahbuddy.db.TrainingRows.workout
import app.yeahbuddy.db.TrainingRows.workoutExercise
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class WorkoutQueriesTest {

    private val db = YeahBuddyDatabase(freshDriver())
    private val q = db.workoutQueries

    // ---- active workout ----

    @Test
    fun given_finishedDeletedAndOpenWorkouts_when_activeQueried_then_theSessionsOpenOneReturned() {
        q.upsertWorkout(workout("done", startedAt = 1_000))
        q.upsertWorkout(workout("discarded", startedAt = 3_000, endedAt = null, deleted = true))
        q.upsertWorkout(workout("open", startedAt = 2_000, endedAt = null))
        db.trainingQueries.saveActiveSession("open", null, null, null, null)

        assertEquals("open", q.activeWorkout().executeAsOne().id)
    }

    @Test
    fun given_openWorkoutPulledFromAnotherDevice_when_activeQueried_then_none() {
        // Phone A is mid-workout; sync brings that open workout here without a session on this phone.
        q.upsertWorkout(workout("fromPhoneA", endedAt = null))

        assertNull(q.activeWorkout().executeAsOneOrNull())
    }

    @Test
    fun given_ownSessionAndAPulledOpenWorkout_when_activeQueried_then_theOwnOneReturned() {
        q.upsertWorkout(workout("mine", startedAt = 1_000, endedAt = null))
        q.upsertWorkout(workout("fromPhoneA", startedAt = 9_000, endedAt = null)) // newer, but not this phone's
        db.trainingQueries.saveActiveSession("mine", null, null, null, null)

        assertEquals("mine", q.activeWorkout().executeAsOne().id)
    }

    @Test
    fun given_sessionOfAWorkoutFinishedOrDeletedElsewhere_when_activeQueried_then_none() {
        q.upsertWorkout(workout("finished", endedAt = 5_000))
        q.upsertWorkout(workout("deleted", endedAt = null, deleted = true))
        val t = db.trainingQueries

        t.saveActiveSession("finished", null, null, null, null)
        assertNull(q.activeWorkout().executeAsOneOrNull())
        t.saveActiveSession("deleted", null, null, null, null)
        assertNull(q.activeWorkout().executeAsOneOrNull())
    }

    @Test
    fun given_openWorkout_when_finished_then_noActiveWorkout_andEndAndCaloriesSaved() {
        q.upsertWorkout(workout("w1", endedAt = null))
        db.trainingQueries.saveActiveSession("w1", null, null, null, null)

        q.finishWorkout(endedAt = 9_000, caloriesEst = 210, updatedAt = 9_000, id = "w1")

        assertNull(q.activeWorkout().executeAsOneOrNull())
        val row = q.workoutById("w1").executeAsOne()
        assertEquals(9_000L, row.ended_at)
        assertEquals(210L, row.calories_est)
    }

    // ---- course order ----

    @Test
    fun given_exercisesAndSetsInsertedOutOfOrder_when_setsQueried_then_courseOrder_andTombstonesHidden() {
        q.upsertWorkout(workout("w1", endedAt = null))
        q.upsertWorkoutExercise(workoutExercise("we2", "w1", "row", position = 1))
        q.upsertWorkoutExercise(workoutExercise("we1", "w1", "bench", position = 0))
        q.upsertWorkoutExercise(workoutExercise("weX", "w1", "curl", position = 2, deleted = true))
        q.upsertSet(set("b", "we2", position = 0))
        q.upsertSet(set("a2", "we1", position = 1))
        q.upsertSet(set("a1", "we1", position = 0))
        q.upsertSet(set("gone", "we1", position = 2, deleted = true))
        q.upsertSet(set("x", "weX", position = 0))

        assertEquals(listOf("we1", "we2"), q.exercisesOf("w1").executeAsList().map { it.id })
        assertEquals(listOf("a1", "a2", "b"), q.setsOf("w1").executeAsList().map { it.id })
    }

    // ---- completing ----

    @Test
    fun given_plannedSet_when_completedTwice_then_firstTimeKept() {
        q.upsertWorkoutExercise(workoutExercise("we1", "w1"))
        q.upsertSet(set("s1", "we1", completedAt = null))

        q.completeSet(completedAt = 5_000, updatedAt = 5_000, id = "s1")
        q.completeSet(completedAt = 6_000, updatedAt = 6_000, id = "s1")

        val row = q.setsOf("w1").executeAsOne()
        assertEquals(5_000L, row.completed_at)
        assertEquals(5_000L, row.updated_at)
    }

    @Test
    fun given_completedPrSet_when_uncompleted_then_plannedAgain_andPrFlagCleared() {
        q.upsertWorkoutExercise(workoutExercise("we1", "w1"))
        q.upsertSet(set("s1", "we1"))
        q.markPr(isPr = true, updatedAt = 1, id = "s1")

        q.uncompleteSet(updatedAt = 2, id = "s1")

        val row = q.setsOf("w1").executeAsOne()
        assertNull(row.completed_at)
        assertEquals(false, row.is_pr)
    }

    @Test
    fun given_mixOfDoneAndPlannedSets_when_plannedIdsQueried_then_onlyLivePlannedOnes() {
        q.upsertWorkoutExercise(workoutExercise("we1", "w1"))
        q.upsertSet(set("done", "we1", position = 0))
        q.upsertSet(set("planned", "we1", position = 1, completedAt = null))
        q.upsertSet(set("removed", "we1", position = 2, completedAt = null, deleted = true))

        assertEquals(listOf("planned"), q.plannedSetIdsOf("w1").executeAsList())
    }

    // ---- history (progression, "Last time", PR baseline) ----

    @Test
    fun given_manySessions_when_historyQueried_then_lastNFinishedOnly_newestFirst() {
        db.logSession("old", startedAt = 1_000, sets = listOf(50.0 to 12L))
        db.logSession("mid", startedAt = 2_000, sets = listOf(55.0 to 12L, 55.0 to 10L))
        db.logSession("new", startedAt = 3_000, sets = listOf(60.0 to 8L))
        db.logSession("open", startedAt = 4_000, sets = listOf(99.0 to 1L), endedAt = null)
        db.logSession("row", startedAt = 5_000, exerciseId = "row", sets = listOf(40.0 to 10L))

        val rows = q.historyOf(exerciseId = "bench", sessions = 2).executeAsList()

        assertEquals(listOf("new", "mid", "mid"), rows.map { it.workout_id })
        assertEquals(listOf(60.0, 55.0, 55.0), rows.map { it.weight_kg })
    }

    @Test
    fun given_clockWentBackwards_when_historyQueried_then_orderedByStartTimeNotInsertOrder() {
        db.logSession("later", startedAt = 10_000, sets = listOf(60.0 to 8L))
        db.logSession("earlier", startedAt = 5_000, sets = listOf(50.0 to 8L))

        val rows = q.historyOf(exerciseId = "bench", sessions = 1).executeAsList()

        assertEquals(listOf("later"), rows.map { it.workout_id })
    }

    @Test
    fun given_sessionWithOnlyPlannedOrDeletedSets_when_historyQueried_then_skipped() {
        db.logSession("real", startedAt = 1_000, sets = listOf(60.0 to 8L))
        q.upsertWorkout(workout("empty", startedAt = 2_000))
        q.upsertWorkoutExercise(workoutExercise("empty-e", "empty"))
        q.upsertSet(set("p", "empty-e", completedAt = null))
        q.upsertSet(set("d", "empty-e", deleted = true))
        q.upsertWorkout(workout("discarded", startedAt = 3_000, deleted = true))
        q.upsertWorkoutExercise(workoutExercise("discarded-e", "discarded"))
        q.upsertSet(set("ds", "discarded-e"))

        val rows = q.historyOf(exerciseId = "bench", sessions = 1).executeAsList()

        assertEquals(listOf("real"), rows.map { it.workout_id })
    }

    @Test
    fun given_sessions_when_bestSetQueried_then_heaviestWorkingSet_ignoringWarmupsAndOpenWorkouts() {
        db.logSession("a", startedAt = 1_000, sets = listOf(60.0 to 8L, 70.0 to 5L))
        db.logSession("b", startedAt = 2_000, sets = listOf(70.0 to 6L))
        db.logSession("open", startedAt = 3_000, sets = listOf(90.0 to 3L), endedAt = null)
        q.upsertSet(set("warm", "a-e", position = 9, reps = 5, weightKg = 100.0, kind = "warmup"))

        val best = q.bestSetOf("bench").executeAsOne()

        assertEquals(70.0, best.weight_kg)
        assertEquals(6L, best.reps)
    }

    // ---- training rows ----

    @Test
    fun given_outboxRows_when_readOldestFirst_then_createdOrder_thenChangeId() {
        val t = db.trainingQueries
        t.insertOutbox("c3", "workout_set", "s1", "upsert", 2)
        t.insertOutbox("c2", "workout", "w1", "upsert", 1)
        t.insertOutbox("c1", "workout", "w1", "delete", 2)

        assertEquals(listOf("c2", "c1", "c3"), t.outboxOldestFirst(limit = 10).executeAsList().map { it.change_id })

        t.deleteOutbox("c2")
        assertEquals(2L, t.countOutbox().executeAsOne())
    }

    @Test
    fun given_activeSessionSavedTwice_when_read_then_singleRowWithLatestRest() {
        val t = db.trainingQueries
        t.saveActiveSession("w1", "we1", null, null, null)

        t.saveActiveSession("w1", "we1", "s1", 1_000, 91_000)

        val row = t.activeSession().executeAsOne()
        assertEquals("s1", row.rest_set_id)
        assertEquals(91_000L, row.rest_ends_at)
        t.clearActiveSession()
        assertNull(t.activeSession().executeAsOneOrNull())
    }

    @Test
    fun given_savedSetting_when_savedAgainWithSameId_then_oneRowWithNewValues() {
        // Callers reuse the existing row's id: with a new id, INSERT OR REPLACE would silently drop the old row
        // (exercise_id is UNIQUE) and the server would never get a tombstone for it.
        val t = db.trainingQueries
        t.upsertSetting(User_exercise_setting("u1", "bench", 120, 6, 8, null, 0, 0, 0, false))

        t.upsertSetting(User_exercise_setting("u1", "bench", 60, 6, 8, null, 0, 1, 0, false))

        val row = t.settingOf("bench").executeAsOne()
        assertEquals("u1", row.id)
        assertEquals(60L, row.rest_seconds)
    }
}
