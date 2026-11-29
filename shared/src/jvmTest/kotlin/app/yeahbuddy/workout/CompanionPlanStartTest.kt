// M10: starting the coach's plan card on the phone (D1): the planner keeps the card's order, sets, reps and rest,
// skips exercises this phone doesn't have, and the store reports every outcome to the chat's listener.
package app.yeahbuddy.workout

import app.yeahbuddy.testing.TestClock
import app.yeahbuddy.testing.WorkoutFixtures.exercise
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class CompanionPlanStartTest {

    private val plan = CompanionPlan(
        cardId = "card-1",
        title = "Push day",
        exercises = listOf(
            CompanionPlanExercise("bench", "Bench press", sets = 4, repMin = 6, repMax = 8, restSeconds = 120),
            CompanionPlanExercise("ghost", "Ghost press", sets = 3, repMin = 8, repMax = 12, restSeconds = 90),
            CompanionPlanExercise("hidden", "Hidden fly", sets = 3, repMin = 8, repMax = 12, restSeconds = 90),
            CompanionPlanExercise("row", "Barbell row", sets = 2, repMin = 10, repMax = 12, restSeconds = null),
        ),
    )

    private fun heard(result: CompanionStartResult): Pair<String, CompanionStartResult> = "card-1" to result

    private fun TestScope.graph() = WorkoutTestGraph(clock = TestClock(scheduler = testScheduler)).apply {
        catalog(
            exercise("bench", "Bench press"),
            exercise("row", "Barbell row", split = "pull"),
            exercise("hidden", "Hidden fly", hidden = true),
        )
    }

    private class Observed(
        val store: ActiveWorkoutStore,
        val events: MutableList<ActiveWorkoutEvent>,
        val heard: MutableList<Pair<String, CompanionStartResult>>,
    )

    private fun TestScope.observe(g: WorkoutTestGraph): Observed {
        val heard = mutableListOf<Pair<String, CompanionStartResult>>()
        val store = g.store(backgroundScope) { cardId, result -> heard += cardId to result }
        val events = mutableListOf<ActiveWorkoutEvent>()
        backgroundScope.launch { store.events.collect { events += it } }
        runCurrent()
        return Observed(store, events, heard)
    }

    @Test
    fun given_aPlanCard_when_started_then_theCardsExercisesOpenInOrder_withItsSetsRepsAndRest() = runTest {
        val g = graph()

        val started = assertIs<StartResult.Started>(
            g.repo.start(WorkoutSource.COMPANION, title = plan.title, companionPlan = plan),
        )

        assertEquals(2, started.unavailableExercises) // "ghost" isn't on the phone, "hidden" is hidden
        val workout = g.workout(started.workoutId)
        assertEquals(listOf("companion", "Push day", null), listOf(workout.source, workout.title, workout.program_id))
        val rows = g.db.workoutQueries.exercisesOf(started.workoutId).executeAsList()
        assertEquals(listOf("bench", "row"), rows.map { it.exercise_id })
        assertEquals(listOf(6L to 8L, 10L to 12L), rows.map { it.rep_min to it.rep_max })
        assertEquals(120L, rows.first().rest_seconds)
        val setsPerExercise = g.sets(started.workoutId).groupingBy { it.workout_exercise_id }.eachCount()
        assertEquals(listOf(4, 2), rows.map { setsPerExercise[it.id] })
    }

    @Test
    fun given_noneOfTheCardsExercisesIsHere_when_started_then_notFound_andNothingIsWritten() = runTest {
        val g = graph()
        val missing = plan.copy(exercises = plan.exercises.filter { it.exerciseId in setOf("ghost", "hidden") })

        val result = g.repo.start(WorkoutSource.COMPANION, companionPlan = missing)

        assertEquals(StartResult.NotFound, result)
        assertEquals(0, g.count("workout"))
    }

    @Test
    fun given_noOpenWorkout_when_thePlanIsStarted_then_theSessionOpens_andTheListenerHearsTheWorkout() = runTest {
        val g = graph()
        val o = observe(g)

        o.store.startCompanionPlan(plan)
        runCurrent()

        val opened = assertIs<ActiveWorkoutEvent.Opened>(o.events.single())
        assertEquals(2, opened.unavailableExercises)
        assertEquals(listOf(heard(CompanionStartResult.Started(opened.workoutId))), o.heard)
    }

    @Test
    fun given_anOpenWorkout_when_thePlanIsStarted_then_askFirst_andDiscardAndStartNewStartsThePlan() = runTest {
        val g = graph()
        val o = observe(g)
        val first = g.startWith("row")

        o.store.startCompanionPlan(plan)
        runCurrent()
        assertEquals(ActiveWorkoutEvent.AlreadyActive(first), o.events.last())
        assertEquals(heard(CompanionStartResult.AlreadyActive), o.heard.last())

        o.store.onDiscardAndStartNew()
        runCurrent()

        val opened = assertIs<ActiveWorkoutEvent.Opened>(o.events.last())
        assertTrue(g.workout(first).deleted)
        assertEquals("companion", g.workout(opened.workoutId).source)
        assertEquals(heard(CompanionStartResult.Started(opened.workoutId)), o.heard.last())
    }

    @Test
    fun given_aDoubleTap_when_thePlanIsStartedTwice_then_oneWorkoutOpens_andNoDiscardIsOffered() = runTest {
        val g = graph()
        val o = observe(g)

        o.store.startCompanionPlan(plan)
        o.store.startCompanionPlan(plan)
        runCurrent()

        assertEquals(1, g.count("workout"))
        assertTrue(o.events.all { it is ActiveWorkoutEvent.Opened })
        val id = (o.events.first() as ActiveWorkoutEvent.Opened).workoutId
        assertEquals(List(2) { heard(CompanionStartResult.Started(id)) }, o.heard)
    }

    @Test
    fun given_noneOfTheExercisesIsHere_when_thePlanIsStarted_then_onlyTheListenerHearsNotFound() = runTest {
        val g = graph()
        val o = observe(g)

        o.store.startCompanionPlan(plan.copy(exercises = plan.exercises.filter { it.exerciseId == "ghost" }))
        runCurrent()

        assertTrue(o.events.isEmpty()) // the chat says "These exercises aren't on this phone yet…" itself
        assertEquals(listOf(heard(CompanionStartResult.NotFound)), o.heard)
    }
}
