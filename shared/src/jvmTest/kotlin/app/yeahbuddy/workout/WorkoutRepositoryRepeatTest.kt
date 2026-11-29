// M07 over a real SQLite DB: "Repeat" copies a finished workout's exercises and set counts (weights come from the
// progression rule, D6), and the Today card's Start picks a program, else a repeat, else an empty "<Split> day" (D5).
package app.yeahbuddy.workout

import app.yeahbuddy.db.User_exercise_setting
import app.yeahbuddy.testing.WorkoutFixtures.HOUR_MS
import app.yeahbuddy.testing.WorkoutFixtures.MINUTE_MS
import app.yeahbuddy.testing.WorkoutFixtures.exercise
import app.yeahbuddy.testing.WorkoutFixtures.item
import app.yeahbuddy.testing.WorkoutFixtures.program
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WorkoutRepositoryRepeatTest {

    private val g = WorkoutTestGraph().apply {
        catalog(
            exercise("bench", "Bench press"),
            exercise("row", "Barbell row", bodyPart = "back", primaryMuscles = listOf("lats"), split = "pull"),
            exercise("squat", "Squat", bodyPart = "legs", primaryMuscles = listOf("quadriceps"), split = "legs"),
        )
    }

    /** A finished workout: each (exercise, sets done) in order, every set 60 kg × 12; then a day passes. */
    private suspend fun finished(vararg done: Pair<String, Int>, programId: String? = null): String {
        if (programId != null) assertIs<StartResult.Started>(g.repo.start(WorkoutSource.PROGRAM, programId))
        if (programId == null) done.forEach { (exerciseId, _) -> g.repo.addExercise(exerciseId) }
        val id = g.repo.activeSnapshot()!!.workout.id
        exercisesOf(id).zip(done).forEach { (row, entry) ->
            val planned = g.sets(id).count { it.workout_exercise_id == row.id }
            repeat(entry.second - planned) { g.repo.addSet(row.id) }
            g.sets(id).filter { it.workout_exercise_id == row.id }.take(entry.second).forEach { set ->
                g.repo.updateSet(set.id, weightKg = 60.0, reps = 12)
                g.clock.advance(MINUTE_MS)
                g.repo.completeSet(set.id)
            }
        }
        assertIs<FinishResult.Finished>(g.repo.finish())
        g.clock.advance(24 * HOUR_MS)
        return id
    }

    private fun setting(repMin: Long, repMax: Long, rest: Long) = User_exercise_setting(
        id = "setting",
        exercise_id = "bench",
        rest_seconds = rest,
        rep_min = repMin,
        rep_max = repMax,
        increment_kg = null,
        created_at = 0,
        updated_at = 0,
        server_version = 0,
        deleted = false,
    )

    private fun exercisesOf(workoutId: String) = g.db.workoutQueries.exercisesOf(workoutId).executeAsList()

    private fun setCounts(workoutId: String) = exercisesOf(workoutId).map { we ->
        we.exercise_id to g.sets(workoutId).count { it.workout_exercise_id == we.id }
    }

    private suspend fun repeat(fromWorkoutId: String) =
        g.repo.start(WorkoutSource.REPEAT, fromWorkoutId = fromWorkoutId)

    // ---- repeat ----

    @Test
    fun given_aFinishedProgramWorkout_when_repeated_then_itsExercisesSetCountsTitleProgramAndPlanAreCopied() = runTest {
        g.program(
            program("pull", name = "Pull day"),
            item("pull", 0, "row", sets = 4, repMin = 6, repMax = 8, rest = 120),
            item("pull", 1, "bench"),
        )
        val source = finished("row" to 2, "bench" to 3, programId = "pull")

        val started = assertIs<StartResult.Started>(repeat(source))

        val workout = g.workout(started.workoutId)
        assertEquals(listOf("repeat", "Pull day", "pull"), listOf(workout.source, workout.title, workout.program_id))
        assertEquals(listOf("row" to 2, "bench" to 3), setCounts(started.workoutId))
        assertEquals(0, started.unavailableExercises)
        val row = exercisesOf(started.workoutId).first()
        assertEquals(Triple(6L, 8L, 120L), Triple(row.rep_min, row.rep_max, row.rest_seconds))
    }

    @Test
    fun given_theSourcesProgramWasHiddenSince_when_repeated_then_theTitleStays_butTheProgramIdGoes() = runTest {
        g.program(program("pull", name = "Pull day"), item("pull", 0, "row"))
        val source = finished("row" to 3, programId = "pull")
        g.program(program("pull", name = "Pull day", hidden = true))

        val started = assertIs<StartResult.Started>(repeat(source))

        assertEquals("Pull day" to null, g.workout(started.workoutId).let { it.title to it.program_id })
    }

    @Test
    fun given_aPulledSourceWithNoLocalPlan_when_repeated_then_theUsersSettingApplies() = runTest {
        val source = finished("bench" to 3)
        val row = exercisesOf(source).single()
        g.db.workoutQueries.upsertWorkoutExercise(row.copy(rep_min = null, rep_max = null, rest_seconds = null))
        g.db.trainingQueries.upsertSetting(setting(repMin = 5, repMax = 7, rest = 45))

        val started = assertIs<StartResult.Started>(repeat(source))

        val copied = exercisesOf(started.workoutId).single()
        assertEquals(Triple(5L, 7L, 45L), Triple(copied.rep_min, copied.rep_max, copied.rest_seconds))
    }

    @Test
    fun given_aPulledSourceWithNoLocalPlanAndNoSetting_when_repeated_then_theDefaultsApply() = runTest {
        val source = finished("bench" to 3)
        val row = exercisesOf(source).single()
        g.db.workoutQueries.upsertWorkoutExercise(row.copy(rep_min = null, rep_max = null, rest_seconds = null))

        val started = assertIs<StartResult.Started>(repeat(source))

        val copied = exercisesOf(started.workoutId).single()
        assertEquals(Triple(8L, 12L, 90L), Triple(copied.rep_min, copied.rep_max, copied.rest_seconds))
    }

    @Test
    fun given_theSourcesOwnRest_when_theUserChangedTheSettingSince_then_theSourceRowWins() = runTest {
        val source = finished("bench" to 3, "row" to 3)
        val sourceRest = exercisesOf(source).first().rest_seconds
        g.db.trainingQueries.upsertSetting(setting(repMin = 5, repMax = 7, rest = 45))

        val started = assertIs<StartResult.Started>(repeat(source))

        val bench = exercisesOf(started.workoutId).first()
        assertEquals(Triple(8L, 12L, sourceRest), Triple(bench.rep_min, bench.rep_max, bench.rest_seconds))
    }

    @Test
    fun given_sixtyKgForTwelveOnThreeSets_when_repeated_then_theProgressionRuleSuggests62_5ForEight() = runTest {
        val source = finished("bench" to 3)

        val started = assertIs<StartResult.Started>(repeat(source))

        val sets = g.sets(started.workoutId)
        assertEquals(3, sets.size)
        assertTrue(sets.all { it.weight_kg == 62.5 && it.reps == 8L && it.completed_at == null }, "$sets")
    }

    @Test
    fun given_aHiddenExercise_when_repeated_then_itIsSkipped_andCounted() = runTest {
        val source = finished("bench" to 3, "row" to 2)
        g.catalog(exercise("row", "Barbell row", hidden = true))

        val started = assertIs<StartResult.Started>(repeat(source))

        assertEquals(1, started.unavailableExercises)
        assertEquals(listOf("bench" to 3), setCounts(started.workoutId))
    }

    @Test
    fun given_anExerciseMissingFromTheCatalog_when_repeated_then_itIsSkipped_andCounted() = runTest {
        g.catalog(exercise("curl", "Curl"))
        val source = finished("bench" to 3, "curl" to 2)
        g.driver.execute(null, "DELETE FROM catalog_exercise WHERE id = 'curl'", 0)

        val started = assertIs<StartResult.Started>(repeat(source))

        assertEquals(1, started.unavailableExercises)
        assertEquals(listOf("bench"), exercisesOf(started.workoutId).map { it.exercise_id })
    }

    @Test
    fun given_everyExerciseHidden_when_repeated_then_notFound_andNothingWritten() = runTest {
        val source = finished("row" to 2)
        g.catalog(exercise("row", "Barbell row", hidden = true))
        val outboxBefore = g.outbox().size

        assertEquals(StartResult.NotFound, repeat(source))

        assertEquals(1L, g.count("workout"))
        assertEquals(outboxBefore, g.outbox().size)
    }

    @Test
    fun given_aDeletedOrUnknownSource_when_repeated_then_notFound() = runTest {
        val source = finished("bench" to 3)
        g.repo.deleteWorkout(source)

        assertEquals(StartResult.NotFound, repeat(source))
        assertEquals(StartResult.NotFound, repeat("nope"))
        assertNull(g.repo.activeSnapshot())
    }

    @Test
    fun given_anUnfinishedSourceFromAnotherPhone_when_repeated_then_notFound() = runTest {
        val source = finished("bench" to 3)
        g.db.workoutQueries.upsertWorkout(g.workout(source).copy(ended_at = null)) // still open over there

        assertEquals(StartResult.NotFound, repeat(source))
    }

    @Test
    fun given_anOpenWorkout_when_repeated_then_alreadyActive_andNothingWritten() = runTest {
        val source = finished("bench" to 3)
        val open = g.startWith("row")
        val outboxBefore = g.outbox().size

        assertEquals(StartResult.AlreadyActive(open), repeat(source))

        assertEquals(2L, g.count("workout"))
        assertEquals(outboxBefore, g.outbox().size)
    }

    @Test
    fun given_anOpenWorkout_when_discardAndStartARepeat_then_theOldOneGoes_andTheRepeatKeepsItsSource() = runTest {
        val source = finished("bench" to 3, "row" to 1)
        val open = g.startWith("squat")

        val started = assertIs<StartResult.Started>(
            g.repo.discardAndStart(WorkoutSource.REPEAT, null, null, fromWorkoutId = source),
        )

        assertTrue(g.workout(open).deleted)
        assertEquals("repeat", g.workout(started.workoutId).source)
        assertEquals(listOf("bench" to 3, "row" to 1), setCounts(started.workoutId))
    }

    @Test
    fun given_aRepeat_when_started_then_eachNewRowHasAnUpsertOutboxRow() = runTest {
        val source = finished("bench" to 3, "row" to 2)
        val outboxBefore = g.outbox().size

        val started = assertIs<StartResult.Started>(repeat(source))

        val added = g.outbox().drop(outboxBefore)
        assertTrue(added.all { it.op == "upsert" })
        assertEquals(
            mapOf("workout" to 1, "workout_exercise" to 2, "workout_set" to 5),
            added.groupingBy { it.table_name }.eachCount(),
        )
        assertTrue(added.any { it.row_id == started.workoutId })
    }

    @Test
    fun given_theSameExerciseTwice_when_repeated_then_bothAreKept_inOrder() = runTest {
        val source = finished("bench" to 2, "row" to 1, "bench" to 1)

        val started = assertIs<StartResult.Started>(repeat(source))

        assertEquals(listOf("bench" to 2, "row" to 1, "bench" to 1), setCounts(started.workoutId))
    }

    // ---- the Today card's start ----

    @Test
    fun given_aTodayCardRepeatOfAnUntitledWorkout_when_started_then_sourceTodayCard_titledBySplit() = runTest {
        val source = finished("bench" to 3)

        val started = assertIs<StartResult.Started>(
            g.repo.start(WorkoutSource.TODAY_CARD, fromWorkoutId = source, title = "Push day"),
        )

        val workout = g.workout(started.workoutId)
        assertEquals("today_card" to "Push day", workout.source to workout.title)
        assertEquals(listOf("bench" to 3), setCounts(started.workoutId))
    }

    @Test
    fun given_nothingToCopy_when_theTodayCardStarts_then_anEmptyWorkoutTitledBySplit() = runTest {
        val started = assertIs<StartResult.Started>(g.repo.start(WorkoutSource.TODAY_CARD, title = "Leg day"))

        val workout = g.workout(started.workoutId)
        assertEquals("today_card" to "Leg day", workout.source to workout.title)
        assertEquals(0, exercisesOf(started.workoutId).size)
    }

    @Test
    fun given_aTodayCardProgramHiddenMeanwhile_when_started_then_anEmptyWorkoutTitledBySplit() = runTest {
        g.program(program("pull", hidden = true), item("pull", 0, "row"))

        val started = assertIs<StartResult.Started>(
            g.repo.start(WorkoutSource.TODAY_CARD, programId = "pull", title = "Pull day"),
        )

        val workout = g.workout(started.workoutId)
        assertEquals(Triple("today_card", "Pull day", null), Triple(workout.source, workout.title, workout.program_id))
        assertEquals(0, exercisesOf(started.workoutId).size)
    }

    @Test
    fun given_aTodayCardRepeatSourceDeletedMeanwhile_when_started_then_anEmptyWorkoutTitledBySplit() = runTest {
        val source = finished("bench" to 3)
        g.repo.deleteWorkout(source)

        val started = assertIs<StartResult.Started>(
            g.repo.start(WorkoutSource.TODAY_CARD, fromWorkoutId = source, title = "Push day"),
        )

        val workout = g.workout(started.workoutId)
        assertEquals("today_card" to "Push day", workout.source to workout.title)
        assertEquals(0, exercisesOf(started.workoutId).size)
    }

    @Test
    fun given_programsOfTheSplit_when_todayStart_then_theProfilesLocationWins_thenItsLevel() = runTest {
        g.program(program("a", name = "A", split = "push", location = "home_dumbbells"), item("a", 0, "bench"))
        g.program(program("b", name = "B", split = "push", level = "intermediate"), item("b", 0, "bench"))
        g.program(program("c", name = "C", split = "push"), item("c", 0, "bench"))
        g.program(program("d", name = "D", split = "pull"), item("d", 0, "row"))

        assertEquals("a", g.repo.todayStart("push", location = null, level = null).programId) // by name
        assertEquals("b", g.repo.todayStart("push", location = "full_gym", level = "intermediate").programId)
        assertEquals("c", g.repo.todayStart("push", location = "full_gym", level = "beginner").programId)
        assertEquals("a", g.repo.todayStart("push", location = "home_dumbbells", level = "intermediate").programId)
    }

    @Test
    fun given_onlyAProgramWithEveryExerciseHidden_when_todayStart_then_itIsPassedOver() = runTest {
        g.catalog(exercise("gone", hidden = true))
        g.program(program("a", split = "push"), item("a", 0, "gone"))

        val today = g.repo.todayStart("push", null, null)

        assertEquals(TodayStart(null, null, "Push day"), today)
    }

    @Test
    fun given_noProgram_when_todayStart_then_theNewestFinishedWorkoutOfTheSplitIsRepeated() = runTest {
        val olderPush = finished("bench" to 3)
        finished("row" to 3)
        val newerPush = finished("bench" to 2, "row" to 1) // 2 push sets beat 1 pull set
        g.startWith("bench") // the open workout never counts

        assertEquals(TodayStart(null, newerPush, "Push day"), g.repo.todayStart("push", null, null))
        g.repo.discard()
        g.repo.deleteWorkout(newerPush)
        assertEquals(olderPush, g.repo.todayStart("push", null, null).fromWorkoutId)
    }

    @Test
    fun given_aWorkoutOfAProgramOnThePhone_when_todayStart_then_theProgramsSplitDecides_notItsTags() = runTest {
        g.program(program("pull", split = "pull"), item("pull", 0, "bench")) // a bench in a "pull" program
        val programWorkout = finished("bench" to 3, programId = "pull")
        g.program(program("pull", split = "pull", hidden = true)) // hidden: no program to start, still on the phone

        assertEquals(programWorkout, g.repo.todayStart("pull", null, null).fromWorkoutId)
        assertNull(g.repo.todayStart("push", null, null).fromWorkoutId)
    }

    @Test
    fun given_aTieBetweenTags_when_todayStart_then_theWorkoutHasNoSplit() = runTest {
        finished("bench" to 2, "row" to 2)

        assertNull(g.repo.todayStart("push", null, null).fromWorkoutId)
        assertNull(g.repo.todayStart("pull", null, null).fromWorkoutId)
    }

    @Test
    fun given_nothingOfTheSplit_when_todayStart_then_anEmptyWorkoutTitledBySplit() = runTest {
        finished("bench" to 3)

        assertEquals(TodayStart(null, null, "Leg day"), g.repo.todayStart("legs", null, null))
    }
}
