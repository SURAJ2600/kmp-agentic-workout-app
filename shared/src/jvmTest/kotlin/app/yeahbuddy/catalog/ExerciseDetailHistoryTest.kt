// The exercise detail's M05 parts: the user's own "Last time … · Best …" and "Add to workout".
package app.yeahbuddy.catalog

import app.yeahbuddy.crash.NoopCrashReporter
import app.yeahbuddy.network.ApiClient
import app.yeahbuddy.testing.WorkoutFixtures.exercise
import app.yeahbuddy.workout.ActiveWorkoutEvent
import app.yeahbuddy.workout.ExerciseHistory
import app.yeahbuddy.workout.WorkoutTestGraph
import io.ktor.client.engine.mock.MockEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

class ExerciseDetailHistoryTest {

    private val g = WorkoutTestGraph().apply { catalog(exercise("bench", "Bench press")) }
    private val catalog = CatalogRepository(
        db = g.db,
        api = ApiClient(engine = MockEngine { error("no network in this test") }, baseUrl = { "http://test/" }),
        snapshot = { null },
        access = { false },
        media = MediaUrlResolver { "http://test/" },
        crash = NoopCrashReporter,
        io = Dispatchers.Unconfined,
    )

    @Test
    fun given_neverLogged_when_shown_then_noHistory() = runTest {
        val store = ExerciseDetailStore(catalog, backgroundScope, g.repo, g.store(backgroundScope))

        store.show("bench")
        runCurrent()

        assertEquals(ExerciseHistory(null, null), assertIs<ExerciseDetailState.Content>(store.state.value).history)
    }

    @Test
    fun given_twoSessions_when_shown_then_lastTimeIsTheNewest_andBestTheHeaviestEver() = runTest {
        g.logSession("bench", 80.0 to 6)
        g.logSession("bench", 77.5 to 8, 77.5 to 8, 77.5 to 7)
        val store = ExerciseDetailStore(catalog, backgroundScope, g.repo, g.store(backgroundScope))

        store.show("bench")
        runCurrent()

        val history = assertIs<ExerciseDetailState.Content>(store.state.value).history
        assertEquals(ExerciseHistory(lastTime = "77.5 kg × 8, 8, 7", best = "80 kg × 6"), history)
    }

    @Test
    fun given_benchOnlyLoggedWithNoWeight_when_shown_then_noBest() = runTest {
        g.logSession("bench", null to 10, null to 12)

        assertNull(historyOf("bench").best) // not "× 12": an empty weight on a weighted exercise is unknown, not 0 kg
    }

    @Test
    fun given_benchWithNoWeightAndWithAWeight_when_shown_then_bestIsTheWeightedSet() = runTest {
        g.logSession("bench", null to 12)
        g.logSession("bench", 60.0 to 8)

        assertEquals("60 kg × 8", historyOf("bench").best)
    }

    @Test
    fun given_aBodyweightExerciseWithNoStoredWeight_when_shown_then_bestStillShows() = runTest {
        g.catalog(exercise("pushup", "Push-up", equipment = "body only"))
        g.logSession("pushup", null to 10)
        g.driver.execute(null, "UPDATE workout_set SET weight_kg = NULL", 0) // e.g. a row synced without a weight

        assertEquals("× 10", historyOf("pushup").best)
    }

    private suspend fun TestScope.historyOf(exerciseId: String): ExerciseHistory {
        val store = ExerciseDetailStore(catalog, backgroundScope, g.repo, g.store(backgroundScope))
        store.show(exerciseId)
        runCurrent()
        return assertIs<ExerciseDetailState.Content>(store.state.value).history
    }

    @Test
    fun given_noWorkoutOpen_when_addToWorkout_then_oneStartsWithThisExercise() = runTest {
        val active = g.store(backgroundScope)
        val events = mutableListOf<ActiveWorkoutEvent>()
        backgroundScope.launch { active.events.collect { events += it } }
        val store = ExerciseDetailStore(catalog, backgroundScope, g.repo, active)
        store.show("bench")
        runCurrent()

        store.onAddToWorkout()
        runCurrent()

        val opened = assertIs<ActiveWorkoutEvent.Opened>(events.single())
        assertEquals(
            listOf("bench"),
            g.db.workoutQueries.exercisesOf(opened.workoutId).executeAsList().map { it.exercise_id },
        )
    }
}
