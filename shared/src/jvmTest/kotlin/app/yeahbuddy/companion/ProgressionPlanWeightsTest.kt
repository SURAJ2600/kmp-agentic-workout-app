// The weight a plan card row shows comes from the phone's progression rule (M10 D12): the next target in the user's
// unit, nothing the first time, and nothing for a bodyweight exercise (its "0 kg" target is not a weight to lift).
package app.yeahbuddy.companion

import app.yeahbuddy.testing.WorkoutFixtures.exercise
import app.yeahbuddy.workout.WorkoutTestGraph
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ProgressionPlanWeightsTest {
    private val g = WorkoutTestGraph().apply {
        catalog(exercise("bench", "Bench press"), exercise("pushup", "Push-up", equipment = "body only"))
    }
    private val weights = ProgressionPlanWeights(g.repo, g.units)

    @Test
    fun given_aBenchSessionAt60_when_planned_then_theNextWeightWithItsUnit() = runTest {
        g.logSession("bench", 60.0 to 8)

        assertEquals("60 kg", weights.weightText("bench", 8..12))
    }

    @Test
    fun given_neverDone_when_planned_then_noWeight() = runTest {
        assertNull(weights.weightText("bench", 8..12))
    }

    @Test
    fun given_aBodyweightExercise_when_planned_then_noWeight_not0Kg() = runTest {
        g.logSession("pushup", null to 10)

        assertNull(weights.weightText("pushup", 8..12))
    }
}
