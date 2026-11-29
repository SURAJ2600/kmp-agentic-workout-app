// M07 D4 over a real SQLite DB: deleting a finished workout tombstones it with everything in it (a delete outbox row
// each, one transaction), drops its records and replays the later workouts' PRs as if it had never happened.
package app.yeahbuddy.workout

import app.yeahbuddy.testing.WorkoutFixtures.HOUR_MS
import app.yeahbuddy.testing.WorkoutFixtures.MINUTE_MS
import app.yeahbuddy.testing.WorkoutFixtures.exercise
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class WorkoutRepositoryDeleteTest {

    private val g = WorkoutTestGraph().apply { catalog(exercise("bench", "Bench press"), exercise("row", "Row")) }

    private suspend fun session(vararg sets: Pair<Double?, Int>) = g.logSession("bench", *sets)

    private fun records(exerciseId: String = "bench") = g.db.trainingQueries.recordsOf(exerciseId).executeAsList()

    /** One finished workout with a bench set and a row set at these weights (8 reps each); returns its id. */
    private suspend fun benchAndRow(benchKg: Double, rowKg: Double): String {
        g.repo.addExercise("bench")
        g.repo.addExercise("row")
        val id = g.repo.activeSnapshot()!!.workout.id
        val weights = mapOf("bench" to benchKg, "row" to rowKg)
        g.db.workoutQueries.exercisesOf(id).executeAsList().forEach { we ->
            val set = g.sets(id).first { it.workout_exercise_id == we.id }
            g.repo.updateSet(set.id, weightKg = weights.getValue(we.exercise_id), reps = 8)
            g.clock.advance(MINUTE_MS)
            g.repo.completeSet(set.id)
        }
        assertIs<FinishResult.Finished>(g.repo.finish())
        g.clock.advance(24 * HOUR_MS)
        return id
    }

    /** The completed set of [exerciseId] in workout [workoutId]. */
    private fun doneSet(workoutId: String, exerciseId: String) = g.db.workoutQueries.exercisesOf(workoutId)
        .executeAsList().single { it.exercise_id == exerciseId }
        .let { we -> g.sets(workoutId).single { it.workout_exercise_id == we.id && it.completed_at != null } }

    @Test
    fun given_aFinishedWorkout_when_deleted_then_itItsExercisesAndSetsAreTombstoned_withADeleteOutboxRowEach() =
        runTest {
            val id = session(60.0 to 8, 60.0 to 8)
            val weIds = g.db.workoutQueries.exercisesOf(id).executeAsList().map { it.id }
            val setIds = g.sets(id).map { it.id }
            val outboxBefore = g.outbox().size
            val tombstonedSets = g.count("workout_set", "deleted = 1") // the planned set finish dropped

            assertTrue(g.repo.deleteWorkout(id))

            assertTrue(g.workout(id).deleted)
            assertEquals(weIds.size.toLong(), g.count("workout_exercise", "deleted = 1"))
            assertEquals(tombstonedSets + setIds.size, g.count("workout_set", "deleted = 1"))
            assertEquals(
                (
                    setIds.map {
                        "workout_set" to it
                    } + weIds.map { "workout_exercise" to it } + ("workout" to id)
                    ).toSet(),
                g.outbox().drop(outboxBefore).filter { it.op == "delete" }.map { it.table_name to it.row_id }.toSet(),
            )
            assertEquals(1 + weIds.size + setIds.size, g.outbox().size - outboxBefore)
            assertEquals(listOf(false), g.syncRequests.drop(1)) // finish asked at once; a delete waits for more
        }

    @Test
    fun given_aDeletedWorkout_when_readBack_then_historyBestAndTheNextSuggestionIgnoreIt() = runTest {
        session(60.0 to 12)
        val heavy = session(80.0 to 12)

        g.repo.deleteWorkout(heavy)

        assertEquals(listOf(60.0), g.db.workoutQueries.historyOf("bench", 100).executeAsList().map { it.weight_kg })
        assertEquals(60.0, g.db.workoutQueries.bestSetOf("bench").executeAsOne().weight_kg)
        val next = g.startWith("bench")
        assertTrue(g.sets(next).all { it.weight_kg == 62.5 }, "${g.sets(next)}")
    }

    @Test
    fun given_theLatestPrWorkout_when_deleted_then_itsRecordsAreTombstoned_withADeleteOutboxRowEach() = runTest {
        session(60.0 to 8)
        val pr = session(65.0 to 8)
        val recordIds = records().map { it.id }
        assertEquals(2, recordIds.size)

        g.repo.deleteWorkout(pr)

        assertEquals(emptyList(), records())
        assertEquals(2L, g.count("personal_record", "deleted = 1"))
        assertTrue(
            recordIds.all { id ->
                g.outbox().any {
                    it.table_name == "personal_record" && it.row_id == id &&
                        it.op == "delete"
                }
            },
        )
    }

    @Test
    fun given_aPrWorkoutThatALaterSetDidntBeat_when_deleted_then_theLaterSetBecomesThePr() = runTest {
        session(60.0 to 8)
        val pr = session(65.0 to 8)
        val later = session(62.5 to 8)
        val laterSet = g.sets(later).single()
        assertFalse(laterSet.is_pr)

        g.repo.deleteWorkout(pr)

        assertTrue(g.sets(later).single().is_pr)
        assertEquals(
            setOf("max_weight" to laterSet.id, "e1rm" to laterSet.id),
            records().map { it.kind to it.set_id }.toSet(),
        )
        assertEquals(62.5, records().single { it.kind == "max_weight" }.value_)
        assertTrue(g.outbox().any { it.table_name == "workout_set" && it.row_id == laterSet.id && it.op == "upsert" })
    }

    @Test
    fun given_aPrWorkoutOfTwoExercises_when_deleted_then_bothExercisesLaterSetsBecomeThePrs_withOutboxRows() = runTest {
        benchAndRow(60.0, 50.0)
        val pr = benchAndRow(65.0, 55.0) // a PR in both exercises
        val later = benchAndRow(62.5, 52.5) // beats the first workout in both, not the deleted one
        val laterSets = listOf("bench", "row").associateWith { doneSet(later, it) }
        assertTrue(laterSets.values.none { it.is_pr })
        val outboxBefore = g.outbox().size

        g.repo.deleteWorkout(pr)

        val added = g.outbox().drop(outboxBefore)
        laterSets.forEach { (exerciseId, set) ->
            assertTrue(g.sets(later).single { it.id == set.id }.is_pr, exerciseId)
            val replayed = records(exerciseId)
            assertEquals(setOf("max_weight" to set.id, "e1rm" to set.id), replayed.map { it.kind to it.set_id }.toSet())
            assertEquals(set.weight_kg, replayed.single { it.kind == "max_weight" }.value_)
            val setUpserted = added.any { it.table_name == "workout_set" && it.row_id == set.id && it.op == "upsert" }
            assertTrue(setUpserted, exerciseId)
            assertTrue(
                replayed.all { r -> added.any { it.table_name == "personal_record" && it.row_id == r.id } },
                exerciseId,
            )
        }
    }

    @Test
    fun given_theFirstWorkout_when_deleted_then_theNextOneIsTheBaselineNow_andARecordItStillEarnsIsKept() = runTest {
        val first = session(60.0 to 8)
        val second = session(65.0 to 8) // a PR over the first
        val third = session(70.0 to 8) // a PR over the second
        val thirdRecords = records().filter { it.set_id == g.sets(third).single().id }

        g.repo.deleteWorkout(first)

        assertFalse(g.sets(second).single().is_pr) // nothing before it now: a first session is never a PR
        assertTrue(g.sets(third).single().is_pr)
        assertEquals(thirdRecords, records()) // unchanged: same rows, same ids, no outbox churn
    }

    @Test
    fun given_anEarlierWorkout_when_aLaterOneIsDeleted_then_itsRecordsAndFlagsStay() = runTest {
        session(60.0 to 8)
        val pr = session(65.0 to 8)
        val before = records()
        val later = session(60.0 to 8)

        g.repo.deleteWorkout(later)

        assertEquals(before, records())
        assertTrue(g.sets(pr).single().is_pr)
    }

    @Test
    fun given_theOpenWorkout_when_deleted_then_refused_andNothingChanges() = runTest {
        val open = g.startWith("bench")
        val outboxBefore = g.outbox().size

        assertFalse(g.repo.deleteWorkout(open))

        assertFalse(g.workout(open).deleted)
        assertEquals(outboxBefore, g.outbox().size)
        assertEquals(open, g.repo.activeSnapshot()?.workout?.id)
    }

    @Test
    fun given_aDeletedOrUnknownWorkout_when_deletedAgain_then_falseAndNothingWritten() = runTest {
        val id = session(60.0 to 8)
        g.repo.deleteWorkout(id)
        val outboxBefore = g.outbox().size

        assertFalse(g.repo.deleteWorkout(id))
        assertFalse(g.repo.deleteWorkout("nope"))

        assertEquals(outboxBefore, g.outbox().size)
    }

    @Test
    fun given_anOpenWorkoutWhileAnotherIsDeleted_when_done_then_itStaysOpen() = runTest {
        val id = session(60.0 to 8)
        val open = g.startWith("row")

        g.repo.deleteWorkout(id)

        assertEquals(open, g.repo.activeSnapshot()?.workout?.id)
    }

    @Test
    fun given_theOutboxWriteFails_when_deleting_then_nothingIsTombstoned() = runTest {
        val id = session(60.0 to 8)
        g.ids.repeatNext = g.outbox().first().change_id // the first outbox insert hits a duplicate primary key

        assertFails { g.repo.deleteWorkout(id) }

        assertFalse(g.workout(id).deleted)
        assertEquals(0L, g.count("workout_set", "deleted = 1 AND completed_at IS NOT NULL"))
    }
}
