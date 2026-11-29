// Unit tests for the calorie estimate (kcal = MET × kg × hours).
package app.yeahbuddy.rules

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CaloriesTest {

    private val hour = 60 * 60 * 1000L

    private fun strength(sets: Int) = ExerciseEffort(met = null, category = "strength", completedSets = sets)

    @Test
    fun given_oneHourOfStrengthAt80kg_when_estimated_then_280kcal() {
        val result = Calories.estimate(listOf(strength(3)), startedAtMs = 0, endedAtMs = hour, bodyWeightKg = 80.0)

        assertEquals(CalorieEstimate(280, assumedBodyWeight = false), result) // 3.5 × 80 × 1
    }

    @Test
    fun given_noBodyWeight_when_estimated_then_70kgAssumed_andSaid() {
        val result = Calories.estimate(listOf(strength(3)), startedAtMs = 0, endedAtMs = hour, bodyWeightKg = null)

        assertEquals(CalorieEstimate(245, assumedBodyWeight = true), result) // 3.5 × 70 × 1
    }

    @Test
    fun given_nonPositiveBodyWeight_when_estimated_then_treatedAsUnknown() {
        assertEquals(true, Calories.estimate(listOf(strength(1)), 0, hour, bodyWeightKg = 0.0)?.assumedBodyWeight)
    }

    @Test
    fun given_mixedExercises_when_estimated_then_metWeightedBySets() {
        val exercises = listOf(strength(3), ExerciseEffort(met = null, category = "cardio", completedSets = 1))

        val result = Calories.estimate(exercises, startedAtMs = 0, endedAtMs = hour / 2, bodyWeightKg = 70.0)

        assertEquals(153, result?.kcal) // (3.5 × 3 + 7.0 × 1) / 4 = 4.375 × 70 × 0.5 = 153.1
    }

    @Test
    fun given_exerciseWithoutCompletedSets_when_estimated_then_leftOutOfTheAverage() {
        val exercises = listOf(strength(2), ExerciseEffort(met = null, category = "plyometrics", completedSets = 0))

        assertEquals(245, Calories.estimate(exercises, 0, hour, 70.0)?.kcal)
    }

    @Test
    fun given_noCompletedSets_when_estimated_then_null() {
        assertNull(Calories.estimate(listOf(strength(0)), 0, hour, 70.0))
        assertNull(Calories.estimate(emptyList(), 0, hour, 70.0))
    }

    @Test
    fun given_workoutLeftOpenFor5Hours_when_estimated_then_cappedAt3Hours() {
        assertEquals(735, Calories.estimate(listOf(strength(3)), 0, 5 * hour, 70.0)?.kcal) // 3.5 × 70 × 3
    }

    @Test
    fun given_clockWentBackwards_when_estimated_then_zero() {
        assertEquals(
            0,
            Calories.estimate(listOf(strength(3)), startedAtMs = hour, endedAtMs = 0, bodyWeightKg = 70.0)?.kcal,
        )
    }

    @Test
    fun given_metOrCategory_when_metChosen_then_exerciseMetFirst_thenCategory_thenDefault() {
        assertEquals(5.0, Calories.metOf(5.0, "strength"))
        assertEquals(6.0, Calories.metOf(null, "olympic weightlifting"))
        assertEquals(6.0, Calories.metOf(null, "powerlifting"))
        assertEquals(6.0, Calories.metOf(null, "strongman"))
        assertEquals(8.0, Calories.metOf(null, "plyometrics"))
        assertEquals(2.3, Calories.metOf(null, "stretching"))
        assertEquals(3.5, Calories.metOf(null, "something new"))
        assertEquals(7.0, Calories.metOf(0.0, "cardio")) // a 0 MET is missing data
    }
}
