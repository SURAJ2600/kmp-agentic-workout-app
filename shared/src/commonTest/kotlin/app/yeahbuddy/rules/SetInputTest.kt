// Unit tests for SetInput: the bounds (same as the server's CHECKs), stepping in the user's unit, and parsing.
package app.yeahbuddy.rules

import app.yeahbuddy.units.WeightUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SetInputTest {

    @Test
    fun given_repsOutOfRange_when_clamped_then_0To1000() {
        assertEquals(0, SetInput.reps(-3))
        assertEquals(1000, SetInput.reps(1001))
        assertEquals(8, SetInput.reps(8))
    }

    @Test
    fun given_weightOutOfRange_when_clamped_then_0To9999_99_andTwoDecimals() {
        assertEquals(0.0, SetInput.weightKg(-2.5))
        assertEquals(9999.99, SetInput.weightKg(12_000.0))
        assertEquals(61.24, SetInput.weightKg(61.2449))
        assertEquals(0.0, SetInput.weightKg(Double.NaN))
    }

    @Test
    fun given_durationOutOfRange_when_clamped_then_0To24Hours() {
        assertEquals(0, SetInput.durationSeconds(-1))
        assertEquals(86_400, SetInput.durationSeconds(100_000))
        assertEquals(45, SetInput.durationSeconds(45))
    }

    @Test
    fun given_kgUser_when_weightStepped_then_moves2_5_andNeverBelowZero() {
        assertEquals(80.0, SetInput.stepWeight(77.5, WeightUnit.KG, steps = 1))
        assertEquals(75.0, SetInput.stepWeight(77.5, WeightUnit.KG, steps = -1))
        assertEquals(0.0, SetInput.stepWeight(1.0, WeightUnit.KG, steps = -1))
    }

    @Test
    fun given_lbUser_when_weightStepped_then_moves5lb_fromTheShownValue() {
        val stored140lb = WeightUnit.LB.toKg(140.0)

        val up = SetInput.stepWeight(stored140lb, WeightUnit.LB, steps = 1)

        assertEquals(145.0, WeightUnit.LB.fromKg(up))
        assertEquals(65.77, up)
    }

    @Test
    fun given_repsAndDuration_when_stepped_then_clamped() {
        assertEquals(9, SetInput.stepReps(8, 1))
        assertEquals(0, SetInput.stepReps(0, -1))
        assertEquals(75, SetInput.stepDuration(60, 1))
        assertEquals(0, SetInput.stepDuration(10, -1))
    }

    @Test
    fun given_typedWeight_when_parsed_then_storedKg_orNullForGarbage() {
        assertEquals(62.5, SetInput.parseWeight(" 62,5 ", WeightUnit.KG))
        assertEquals(63.5, SetInput.parseWeight("140", WeightUnit.LB))
        assertEquals(9999.99, SetInput.parseWeight("1e9", WeightUnit.KG))
        assertNull(SetInput.parseWeight("abc", WeightUnit.KG))
        assertNull(SetInput.parseWeight("Infinity", WeightUnit.KG))
        assertNull(SetInput.parseWeight("NaN", WeightUnit.KG))
    }

    @Test
    fun given_typedReps_when_parsed_then_clamped_orNullForGarbage() {
        assertEquals(12, SetInput.parseReps("12"))
        assertEquals(1000, SetInput.parseReps("5000"))
        assertNull(SetInput.parseReps("8.5"))
        assertNull(SetInput.parseReps(""))
    }

    @Test
    fun given_categoryAndForce_when_checked_then_cardioAndHoldsAreTimeBased() {
        assertTrue(SetInput.isTimeBased("cardio", "push"))
        assertTrue(SetInput.isTimeBased("strength", "static"))
        assertFalse(SetInput.isTimeBased("strength", "pull"))
        assertFalse(SetInput.isTimeBased("stretching", null))
    }
}
