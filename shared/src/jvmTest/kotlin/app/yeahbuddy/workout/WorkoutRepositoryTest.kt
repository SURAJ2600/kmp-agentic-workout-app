// The workout log over a real SQLite DB: every write lands with its outbox row in one transaction (or not at all),
// one workout per phone, double taps change nothing, finish tidies up and saves PRs and calories, and the next
// session suggests the right weight (the milestone's "Done when").
package app.yeahbuddy.workout

import app.yeahbuddy.rules.NextTarget
import app.yeahbuddy.testing.TestClock
import app.yeahbuddy.testing.WorkoutFixtures.HOUR_MS
import app.yeahbuddy.testing.WorkoutFixtures.MINUTE_MS
import app.yeahbuddy.testing.WorkoutFixtures.exercise
import app.yeahbuddy.testing.WorkoutFixtures.item
import app.yeahbuddy.testing.WorkoutFixtures.program
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WorkoutRepositoryTest {

    private val g = WorkoutTestGraph().apply {
        catalog(
            exercise("bench", "Bench press"),
            exercise("squat", "Squat", bodyPart = "legs", primaryMuscles = listOf("quadriceps")),
            exercise("row", "Barbell row", bodyPart = "back", primaryMuscles = listOf("lats"), split = "pull"),
        )
    }
    private val now get() = g.clock.nowMs()

    private suspend fun startWith(exerciseId: String) = g.startWith(exerciseId)

    private suspend fun session(exerciseId: String, vararg sets: Pair<Double?, Int>) = g.logSession(exerciseId, *sets)

    @Test
    fun given_noWorkout_when_startedEmpty_then_workoutRowAndItsOutboxRow_andSessionOpen() = runTest {
        val id = assertIs<StartResult.Started>(g.repo.start(WorkoutSource.EMPTY)).workoutId

        val workout = g.workout(id)
        assertEquals("empty", workout.source)
        assertNull(workout.ended_at)
        assertEquals(now, workout.updated_at)
        assertEquals(
            listOf(Triple("workout", id, "upsert")),
            g.outbox().map {
                Triple(it.table_name, it.row_id, it.op)
            },
        )
        assertEquals(id, g.db.trainingQueries.activeSession().executeAsOne().workout_id)
    }

    @Test
    fun given_firstTimeOnExercise_when_started_then_threePlannedSetsAtTheBottomOfTheRange_eachWithAnOutboxRow() =
        runTest {
            val id = startWith("bench")

            val sets = g.sets(id)
            assertEquals(3, sets.size)
            assertTrue(sets.all { it.completed_at == null && it.weight_kg == null && it.reps == 8L })
            assertEquals(1 + 1 + 3, g.outbox().size) // workout + exercise + 3 sets
            assertEquals(setOf("workout", "workout_exercise", "workout_set"), g.outbox().map { it.table_name }.toSet())
        }

    @Test
    fun given_openWorkout_when_startedAgain_then_alreadyActiveWithTheSameId_andNothingWritten() = runTest {
        val id = startWith("bench")
        val outboxBefore = g.outbox().size

        val again = g.repo.start(WorkoutSource.PROGRAM, programId = "p")

        assertEquals(StartResult.AlreadyActive(id), again)
        assertEquals(1L, g.count("workout"))
        assertEquals(outboxBefore, g.outbox().size)
    }

    @Test
    fun given_plannedSet_when_completedTwice_then_theSecondChangesNothing() = runTest {
        val id = startWith("bench")
        val setId = g.sets(id).first().id
        val outboxBefore = g.outbox().size

        val first = g.repo.completeSet(setId)
        g.clock.advance(MINUTE_MS)
        val second = g.repo.completeSet(setId)

        assertNotNull(first)
        assertNull(second)
        assertEquals(outboxBefore + 1, g.outbox().size)
        assertEquals(TestClock.START_MS, g.sets(id).first().completed_at)
    }

    @Test
    fun given_outboxWriteFails_when_completingASet_then_theSetChangeIsRolledBackToo() = runTest {
        val id = startWith("bench")
        val setId = g.sets(id).first().id
        val outboxBefore = g.outbox()
        g.ids.repeatNext = outboxBefore.first().change_id // the outbox insert hits a duplicate primary key

        assertFails { g.repo.completeSet(setId) }

        assertNull(g.sets(id).first().completed_at)
        assertEquals(outboxBefore, g.outbox())
        assertNull(g.db.trainingQueries.activeSession().executeAsOne().rest_ends_at)
    }

    @Test
    fun given_sixtyKgForTwelveOnEverySet_when_nextWorkoutStarts_then_itSuggests62_5ForEight() = runTest {
        session("bench", 60.0 to 12, 60.0 to 12, 60.0 to 12)

        val next = startWith("bench")

        val sets = g.sets(next)
        assertEquals(3, sets.size) // as many as last time
        assertTrue(sets.all { it.weight_kg == 62.5 && it.reps == 8L }, "$sets")
        val current = ActiveWorkoutMapper.map(g.repo.activeSnapshot()!!, now, g.units.unit.value).current!!
        assertEquals("Last time 60 × 12 · try 62.5 × 8", current.hint)
        assertEquals(listOf("60 × 12", "60 × 12", "60 × 12"), current.sets.map { it.previous })
    }

    @Test
    fun given_aLegExercise_when_everySetHit_then_theNextStepIsFiveKg() = runTest {
        session("squat", 100.0 to 12, 100.0 to 12)

        val next = startWith("squat")

        assertTrue(g.sets(next).all { it.weight_kg == 105.0 })
    }

    @Test
    fun given_aNewerSessionThatStartedEarlier_when_suggesting_then_startTimeDecides_notWhenItWasSaved() = runTest {
        session("bench", 60.0 to 12, 60.0 to 12) // started at T, all hit → 62.5
        g.clock.advance(-3 * 24 * HOUR_MS) // the phone's clock went back: this one starts before T
        session("bench", 50.0 to 6, 50.0 to 6)
        g.clock.advance(5 * 24 * HOUR_MS)

        val next = startWith("bench")

        assertTrue(g.sets(next).all { it.weight_kg == 62.5 }, "${g.sets(next)}")
    }

    @Test
    fun given_plannedSetsLeft_when_finished_then_eachIsTombstonedWithItsOwnOutboxRow_andTheSessionCloses() = runTest {
        val id = startWith("bench")
        val (done, left1, left2) = g.sets(id)
        g.repo.updateSet(done.id, weightKg = 60.0)
        g.repo.completeSet(done.id)
        g.clock.advance(MINUTE_MS)

        assertIs<FinishResult.Finished>(g.repo.finish())

        assertEquals(listOf(done.id), g.sets(id).map { it.id })
        val deletes = g.outbox().filter { it.op == "delete" }.map { it.row_id }
        assertEquals(listOf(left1.id, left2.id), deletes)
        assertEquals(now, g.workout(id).ended_at)
        assertNull(g.db.trainingQueries.activeSession().executeAsOneOrNull())
        assertNull(g.db.workoutQueries.activeWorkout().executeAsOneOrNull())
        assertNull(g.repo.finish()) // a second tap finds nothing open
        assertEquals(listOf(true), g.syncRequests) // M06: backed up at once, only for the real finish
    }

    @Test
    fun given_nothingCompleted_when_finished_then_theWorkoutIsDiscarded() = runTest {
        val id = startWith("bench")

        assertEquals(FinishResult.Discarded, g.repo.finish())

        assertEquals(emptyList(), g.syncRequests) // a discard waits for the usual debounce
        assertTrue(g.workout(id).deleted)
        assertEquals(0L, g.count("workout_set", "deleted = 0"))
        assertNull(g.db.trainingQueries.activeSession().executeAsOneOrNull())
    }

    @Test
    fun given_lastSetHoursAgo_when_finished_then_itEndedAMinuteAfterThatSet() = runTest {
        val id = startWith("bench")
        val set = g.sets(id).first()
        g.repo.updateSet(set.id, weightKg = 60.0, reps = 10)
        g.clock.advance(10 * MINUTE_MS)
        g.repo.completeSet(set.id)
        val doneAt = now
        g.clock.advance(5 * HOUR_MS) // forgot to tap Finish

        g.repo.finish()

        assertEquals(doneAt + MINUTE_MS, g.workout(id).ended_at)
    }

    @Test
    fun given_noBodyWeight_when_anHourOfStrengthIsFinished_then_caloriesUse70Kg() = runTest {
        val id = startWith("bench")
        val set = g.sets(id).first()
        g.repo.updateSet(set.id, weightKg = 60.0, reps = 10)
        g.clock.advance(30 * MINUTE_MS)
        g.repo.completeSet(set.id)
        g.clock.advance(30 * MINUTE_MS)

        g.repo.finish()

        assertEquals(245L, g.workout(id).calories_est) // 3.5 MET × 70 kg × 1 h
    }

    @Test
    fun given_firstSession_when_finished_then_noRecords_butAHeavierSecondSessionSavesThem() = runTest {
        val first = session("bench", 60.0 to 8)
        assertEquals(0L, g.count("personal_record"))
        assertTrue(g.sets(first).none { it.is_pr })

        val second = session("bench", 60.0 to 8, 65.0 to 8)

        val (same, heavier) = g.sets(second)
        assertTrue(!same.is_pr && heavier.is_pr)
        val records = g.db.trainingQueries.recordsOf("bench").executeAsList()
        assertEquals(setOf("max_weight" to 65.0, "e1rm" to 82.33), records.map { it.kind to it.value_ }.toSet())
        assertTrue(records.all { it.set_id == heavier.id })
        assertEquals(2, g.outbox().count { it.table_name == "personal_record" })
    }

    @Test
    fun given_aPlannedSet_when_itsWeightChanges_then_laterPlannedSetsFollow_butDoneOnesDont() = runTest {
        val id = startWith("bench")
        val (s1, s2, s3) = g.sets(id)
        g.repo.updateSet(s1.id, weightKg = 60.0)
        g.repo.completeSet(s1.id)

        g.repo.updateSet(s2.id, weightKg = 62.5)

        assertEquals(listOf(60.0, 62.5, 62.5), g.sets(id).map { it.weight_kg })
        assertEquals(s3.id, g.sets(id).last().id)
    }

    @Test
    fun given_restChosenTwice_when_saved_then_oneSettingRowKeepsItsId_withAnOutboxRowEachTime() = runTest {
        val id = startWith("bench")
        val weId = g.sets(id).first().workout_exercise_id

        g.repo.setRest(weId, 120)
        val firstId = g.db.trainingQueries.settingOf("bench").executeAsOne().id
        g.repo.setRest(weId, 999)

        val setting = g.db.trainingQueries.settingOf("bench").executeAsOne()
        assertEquals(firstId, setting.id)
        assertEquals(300L, setting.rest_seconds) // capped at 5:00
        assertEquals(1L, g.count("user_exercise_setting"))
        assertEquals(2, g.outbox().count { it.table_name == "user_exercise_setting" && it.row_id == firstId })
    }

    @Test
    fun given_aLoggedSet_when_theExerciseIsSwapped_then_theLoggedSetStaysWithTheOldOne() = runTest {
        val id = startWith("bench")
        val (done, _, _) = g.sets(id)
        g.repo.completeSet(done.id)

        assertTrue(g.repo.swapExercise(done.workout_exercise_id, "row"))

        val exercises = g.db.workoutQueries.exercisesOf(id).executeAsList()
        assertEquals(listOf("bench", "row"), exercises.map { it.exercise_id })
        assertEquals(
            listOf(done.id),
            g.sets(id).filter {
                it.workout_exercise_id == done.workout_exercise_id
            }.map { it.id },
        )
        assertEquals(exercises[1].id, g.db.trainingQueries.activeSession().executeAsOne().current_workout_exercise_id)
    }

    @Test
    fun given_nothingLogged_when_swapped_then_theOldExerciseIsReplacedInPlace() = runTest {
        val id = startWith("bench")
        val weId = g.sets(id).first().workout_exercise_id

        g.repo.swapExercise(weId, "row")

        assertEquals(
            listOf("row" to 0L),
            g.db.workoutQueries.exercisesOf(id).executeAsList().map {
                it.exercise_id to
                    it.position
            },
        )
    }

    @Test
    fun given_theCatalogHidesAnExercise_when_theWorkoutIsShown_then_itsStoredNameStays() = runTest {
        val id = startWith("bench")

        g.catalog(exercise("bench", "Renamed upstream", hidden = true))

        val snap = g.repo.activeSnapshot()!!
        assertEquals(id, snap.workout.id)
        assertEquals("Bench press", ActiveWorkoutMapper.map(snap, now, g.units.unit.value).current?.name)
    }

    @Test
    fun given_aProgramWithAHiddenExercise_when_started_then_itIsSkipped_andCounted() = runTest {
        g.catalog(exercise("gone", "Gone", hidden = true))
        g.program(
            program("pull", name = "Pull day"),
            item("pull", 0, "row", sets = 4, repMin = 6, repMax = 8, rest = 120),
            item("pull", 1, "gone"),
        )

        val started = assertIs<StartResult.Started>(g.repo.start(WorkoutSource.PROGRAM, programId = "pull"))

        assertEquals(1, started.unavailableExercises)
        val workout = g.workout(started.workoutId)
        assertEquals("Pull day" to "pull", workout.title to workout.program_id)
        val exercises = g.db.workoutQueries.exercisesOf(started.workoutId).executeAsList()
        assertEquals(
            listOf(Triple("row", 6L to 8L, 120L)),
            exercises.map {
                Triple(
                    it.exercise_id,
                    it.rep_min to it.rep_max,
                    it.rest_seconds,
                )
            },
        )
        assertEquals(4, g.sets(started.workoutId).size)
    }

    @Test
    fun given_anUnknownProgram_when_started_then_notFound_andNothingWritten() = runTest {
        assertEquals(StartResult.NotFound, g.repo.start(WorkoutSource.PROGRAM, programId = "nope"))

        assertEquals(0L, g.count("workout"))
        assertEquals(0, g.outbox().size)
    }

    @Test
    fun given_anIsolationExercise_when_aSetIsDone_then_restIsSixtySeconds() = runTest {
        g.catalog(exercise("curl", "Curl", mechanic = "isolation"))
        val id = startWith("curl")

        val result = g.repo.completeSet(g.sets(id).first().id)!!

        assertEquals(now + 60_000, result.restEndsAtMs)
    }

    @Test
    fun given_aRestOverride_when_aSetIsDone_then_itBeatsTheProgramAndTheUsersChoice() = runTest {
        var override: Int? = 5
        val g = WorkoutTestGraph(restOverride = RestOverride { override }).apply {
            catalog(exercise("row", "Barbell row"), exercise("bench", "Bench press"))
            program(program("pull", name = "Pull day"), item("pull", 0, "row", rest = 120))
        }
        val programWorkout = assertIs<StartResult.Started>(g.repo.start(WorkoutSource.PROGRAM, programId = "pull"))

        val result = g.repo.completeSet(g.sets(programWorkout.workoutId).first().id)!!

        assertEquals(g.clock.nowMs() + 5_000, result.restEndsAtMs)
        override = null // the flow didn't ask: the normal rules again, for exercises added from now on
        g.repo.addExercise("bench")
        val bench = g.db.workoutQueries.exercisesOf(programWorkout.workoutId).executeAsList().last()
        assertEquals("bench" to 90L, bench.exercise_id to bench.rest_seconds)
    }

    @Test
    fun given_aRestOverrideAboveTheMaximum_when_anExerciseIsAdded_then_itIsCappedAtFiveMinutes() = runTest {
        val g = WorkoutTestGraph(restOverride = RestOverride { 999 }).apply { catalog(exercise("bench", "Bench")) }

        val id = g.startWith("bench")

        assertEquals(300L, g.db.workoutQueries.exercisesOf(id).executeAsOne().rest_seconds)
    }

    // ---- review fixes ----

    @Test
    fun given_aProgramHiddenWhileAsking_when_discardAndStart_then_notFound_andTheOpenWorkoutStays() = runTest {
        g.program(program("pull", name = "Pull day"), item("pull", 0, "row"))
        val open = startWith("bench")
        g.program(program("pull", name = "Pull day", hidden = true)) // a catalog sync hid it while the dialog was up
        val outboxBefore = g.outbox().size

        val result = g.repo.discardAndStart(WorkoutSource.PROGRAM, "pull", null)

        assertEquals(StartResult.NotFound, result)
        assertEquals(open, g.db.workoutQueries.activeWorkout().executeAsOne().id)
        assertEquals(0L, g.count("workout_set", "deleted = 1"))
        assertEquals(outboxBefore, g.outbox().size)
        assertEquals(open, g.db.trainingQueries.activeSession().executeAsOne().workout_id)
    }

    @Test
    fun given_anOpenWorkout_when_discardAndStartAnExercise_then_theOldOneIsTombstoned_andTheNewOneIsOpen() = runTest {
        val open = startWith("bench")

        val started = assertIs<StartResult.Started>(g.repo.discardAndStart(WorkoutSource.EXERCISE, null, "row"))

        assertTrue(g.workout(open).deleted)
        assertEquals(started.workoutId, g.db.workoutQueries.activeWorkout().executeAsOne().id)
    }

    @Test
    fun given_aBenchSetDoneWithNoWeight_when_theNextSessionIsPlanned_then_itIsFirstTime_notZeroKg() = runTest {
        session("bench", null to 10)

        val target = g.repo.nextTarget("bench", null)

        assertEquals(NextTarget(null, 8, NextTarget.Reason.FIRST_TIME), target)
        val next = startWith("bench")
        assertTrue(g.sets(next).all { it.weight_kg == null })
    }

    @Test
    fun given_aBenchSetDoneWithNoWeight_when_60KgIsDoneLater_then_noPr() = runTest {
        session("bench", null to 10)
        val id = startWith("bench")
        val set = g.sets(id).first()
        g.repo.updateSet(set.id, weightKg = 60.0, reps = 10)

        val done = g.repo.completeSet(set.id)!!
        g.repo.finish()

        assertNull(done.pr)
        assertTrue(g.sets(id).none { it.is_pr })
        assertEquals(0L, g.count("personal_record"))
    }

    @Test
    fun given_twoBenchSetsWithNoWeightInOneWorkout_when_finished_then_theSecondIsNoRepsPr_inTheLogOrTheSummary() =
        runTest {
            val id = session("bench", null to 10, null to 12)

            assertTrue(g.sets(id).all { it.weight_kg == null })

            assertTrue(g.sets(id).none { it.is_pr })
            assertEquals(0L, g.count("personal_record"))
            val summary = SummaryMapper.map(g.repo.summary(id)!!, g.units.unit.value, SummaryMapper.WEIGHT_TIP)
            assertEquals(emptyList(), summary.prs)
        }

    @Test
    fun given_aBodyweightExercise_when_aSetIsDoneWithNoWeight_then_itIsStoredAs0Kg_andRepsProgress() = runTest {
        g.catalog(exercise("pushup", "Push-up", equipment = "body only"))
        val first = session("pushup", null to 10)

        assertEquals(0.0, g.sets(first).single().weight_kg)
        assertEquals(NextTarget(0.0, 11, NextTarget.Reason.BODYWEIGHT), g.repo.nextTarget("pushup", null))
    }

    @Test
    fun given_anOpenWorkout_when_discarded_then_everyRowIsTombstoned_withADeleteOutboxRowEach() = runTest {
        val id = startWith("bench")
        val setIds = g.sets(id).map { it.id }
        val weId = g.db.workoutQueries.exercisesOf(id).executeAsOne().id

        assertTrue(g.repo.discard())

        assertEquals(1L, g.count("workout", "deleted = 1 AND id = '$id'"))
        assertEquals(1L, g.count("workout_exercise", "deleted = 1 AND id = '$weId'"))
        assertEquals(3L, g.count("workout_set", "deleted = 1"))
        val deletes = g.outbox().filter { it.op == "delete" }.map { it.table_name to it.row_id }.toSet()
        assertEquals(
            setIds.map { "workout_set" to it }.toSet() + ("workout_exercise" to weId) + ("workout" to id),
            deletes,
        )
        assertNull(g.db.trainingQueries.activeSession().executeAsOneOrNull())
        assertEquals(false, g.repo.discard())
    }

    @Test
    fun given_anOpenWorkout_when_anExerciseIsAdded_then_itJoinsTheSameWorkout_asTheCurrentOne() = runTest {
        val id = startWith("bench")
        val outboxBefore = g.outbox().size

        val added = g.repo.addExercise("row")

        assertEquals(StartResult.Started(id), added)
        assertEquals(1L, g.count("workout"))
        val exercises = g.db.workoutQueries.exercisesOf(id).executeAsList()
        assertEquals(listOf("bench" to 0L, "row" to 1L), exercises.map { it.exercise_id to it.position })
        assertEquals(exercises[1].id, g.db.trainingQueries.activeSession().executeAsOne().current_workout_exercise_id)
        assertEquals(3, g.sets(id).count { it.workout_exercise_id == exercises[1].id })
        assertEquals(outboxBefore + 1 + 3, g.outbox().size) // the exercise + its 3 planned sets
    }

    @Test
    fun given_aPrSetEditedLighterAfterItWasDone_when_finished_then_isPrIsRecomputed_andNoRecordSaved() = runTest {
        session("bench", 60.0 to 8)
        val id = startWith("bench")
        val set = g.sets(id).first()
        g.repo.updateSet(set.id, weightKg = 65.0, reps = 8)
        assertNotNull(g.repo.completeSet(set.id)!!.pr)
        assertTrue(g.sets(id).first().is_pr)

        g.repo.updateSet(set.id, weightKg = 55.0)
        g.repo.finish()

        assertEquals(false, g.sets(id).first().is_pr)
        assertEquals(0L, g.count("personal_record"))
    }

    @Test
    fun given_aFinishedWorkout_when_finishIsCalledAgain_then_nullAndNothingChanges() = runTest {
        val id = startWith("bench")
        g.repo.completeSet(g.sets(id).first().id)
        assertIs<FinishResult.Finished>(g.repo.finish())
        val outboxBefore = g.outbox().size
        val workoutBefore = g.workout(id)

        assertNull(g.repo.finish())

        assertEquals(outboxBefore, g.outbox().size)
        assertEquals(workoutBefore, g.workout(id))
    }
}
