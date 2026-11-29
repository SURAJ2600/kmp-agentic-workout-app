// Unit tests for ProgressionRule. They live in commonTest, so they run on JVM AND on the iOS simulator.
package app.yeahbuddy.rules

import app.yeahbuddy.rules.NextTarget.Reason
import app.yeahbuddy.units.WeightFormat
import app.yeahbuddy.units.WeightUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class ProgressionRuleTest {

    @Test
    fun allSetsAtTopOfRange_upperBody_adds2_5kg() {
        val result = ProgressionRule.next(60.0, listOf(8, 8, 8), 6..8, BodyRegion.UPPER)
        assertEquals(Suggestion.Increase(62.5), result)
    }

    @Test
    fun allSetsAtTopOfRange_lowerBody_adds5kg() {
        val result = ProgressionRule.next(100.0, listOf(5, 6, 5), 3..5, BodyRegion.LOWER)
        assertEquals(Suggestion.Increase(105.0), result)
    }

    @Test
    fun oneSetShort_repeatsSameWeight_andCountsTheMiss() {
        val result = ProgressionRule.next(60.0, listOf(8, 8, 7), 6..8, BodyRegion.UPPER)
        assertEquals(Suggestion.Repeat(60.0, misses = 1), result)
    }

    @Test
    fun secondMiss_stillRepeats() {
        val result = ProgressionRule.next(60.0, listOf(6, 6, 6), 6..8, BodyRegion.UPPER, previousMisses = 1)
        assertEquals(Suggestion.Repeat(60.0, misses = 2), result)
    }

    @Test
    fun thirdMissInARow_deloads10Percent_roundedDownToPlates() {
        // 70 * 0.9 = 63.0 -> rounded down to a 2.5 kg step = 62.5
        val result = ProgressionRule.next(70.0, listOf(8, 7, 6), 6..8, BodyRegion.UPPER, previousMisses = 2)
        assertEquals(Suggestion.Deload(62.5), result)
    }

    @Test
    fun noSets_isRejected() {
        assertFailsWith<IllegalArgumentException> {
            ProgressionRule.next(60.0, emptyList(), 6..8, BodyRegion.UPPER)
        }
    }

    // ---- suggest(): the next target from the recent history (newest session first) ----

    private fun session(vararg sets: Pair<Double, Int>) = sets.map { (w, r) -> LoggedSet(weightKg = w, reps = r) }

    private fun suggest(
        vararg history: List<LoggedSet>,
        range: IntRange = 8..12,
        region: BodyRegion = BodyRegion.UPPER,
        unit: WeightUnit = WeightUnit.KG,
        userIncrementKg: Double? = null,
    ) = ProgressionRule.suggest(history.toList(), range, region, unit, userIncrementKg)

    @Test
    fun given_noHistory_when_suggested_then_noWeight_andBottomOfRange() {
        assertEquals(NextTarget(null, 8, Reason.FIRST_TIME), suggest())
    }

    @Test
    fun given_everySetAtTopOfRange_when_suggested_then_upperAdds2_5_atBottomOfRange() {
        val result = suggest(session(60.0 to 12, 60.0 to 12, 60.0 to 12))

        assertEquals(NextTarget(62.5, 8, Reason.INCREASE), result)
    }

    @Test
    fun given_lowerBodyHit_when_suggested_then_adds5() {
        val result = suggest(session(100.0 to 12, 100.0 to 12), region = BodyRegion.LOWER)

        assertEquals(NextTarget(105.0, 8, Reason.INCREASE), result)
    }

    @Test
    fun given_rampedSets_when_topSetsHit_then_lighterSetsIgnored_andIncrease() {
        val result = suggest(session(50.0 to 12, 55.0 to 10, 60.0 to 12, 60.0 to 12))

        assertEquals(NextTarget(62.5, 8, Reason.INCREASE), result)
    }

    @Test
    fun given_oneTopSetShort_when_suggested_then_sameWeight_atTopOfRange() {
        val result = suggest(session(60.0 to 12, 60.0 to 11))

        assertEquals(NextTarget(60.0, 12, Reason.REPEAT), result)
    }

    @Test
    fun given_heavyWarmupAndPlannedSet_when_suggested_then_bothIgnored() {
        val sets = session(60.0 to 12, 60.0 to 12) +
            LoggedSet(weightKg = 100.0, reps = 3, kind = SetKind.WARMUP) +
            LoggedSet(weightKg = 60.0, reps = 0, completed = false)

        assertEquals(NextTarget(62.5, 8, Reason.INCREASE), suggest(sets))
    }

    @Test
    fun given_sessionWithOnlyWarmups_when_suggested_then_skipped() {
        val warmupsOnly = listOf(LoggedSet(weightKg = 40.0, reps = 10, kind = SetKind.WARMUP))

        assertEquals(NextTarget(null, 8, Reason.FIRST_TIME), suggest(warmupsOnly))
        assertEquals(NextTarget(62.5, 8, Reason.INCREASE), suggest(warmupsOnly, session(60.0 to 12)))
    }

    @Test
    fun given_thirdMissInARowAtSameWeight_when_suggested_then_deload10Percent_roundedDown_atTopOfRange() {
        // 70 × 0.9 = 63 → rounded down to a 2.5 kg step = 62.5
        val miss = session(70.0 to 10)

        assertEquals(NextTarget(70.0, 12, Reason.REPEAT), suggest(miss, miss))
        assertEquals(NextTarget(62.5, 12, Reason.DELOAD), suggest(miss, miss, miss))
    }

    @Test
    fun given_missesAtDifferentWeights_when_suggested_then_onlyMissesAtCurrentWeightCount() {
        val result = suggest(session(70.0 to 10), session(70.0 to 9), session(67.5 to 10))

        assertEquals(NextTarget(70.0, 12, Reason.REPEAT), result)
    }

    @Test
    fun given_missesBrokenByAHit_when_suggested_then_streakRestarts() {
        val result = suggest(session(70.0 to 10), session(70.0 to 9), session(70.0 to 12), session(70.0 to 8))

        assertEquals(Reason.REPEAT, result.reason)
    }

    @Test
    fun given_deloadOfTheLightestStep_when_suggested_then_neverBelowOneStep() {
        val miss = session(2.5 to 5)

        assertEquals(NextTarget(2.5, 12, Reason.DELOAD), suggest(miss, miss, miss))
    }

    @Test
    fun given_poundsUser_when_hit_then_plus5lb_storedAsKg_andShownAsRoundPounds() {
        val stored140lb = WeightUnit.LB.toKg(140.0) // 63.50 kg

        val result = suggest(session(stored140lb to 12), unit = WeightUnit.LB)

        assertEquals(63.5, stored140lb)
        assertEquals(NextTarget(65.77, 8, Reason.INCREASE), result)
        assertEquals("145", WeightFormat.number(result.weightKg!!, WeightUnit.LB))
    }

    @Test
    fun given_poundsUser_when_thirdMiss_then_deloadRoundsDownTo5lb() {
        val miss = session(WeightUnit.LB.toKg(140.0) to 10) // 140 × 0.9 = 126 → 125 lb

        val result = suggest(miss, miss, miss, unit = WeightUnit.LB)

        assertEquals("125", WeightFormat.number(result.weightKg!!, WeightUnit.LB))
        assertEquals(Reason.DELOAD, result.reason)
    }

    @Test
    fun given_poundsUserLowerBody_when_hit_then_plus10lb() {
        val result = suggest(session(WeightUnit.LB.toKg(200.0) to 12), region = BodyRegion.LOWER, unit = WeightUnit.LB)

        assertEquals("210", WeightFormat.number(result.weightKg!!, WeightUnit.LB))
    }

    @Test
    fun given_userIncrement_when_hit_then_usedInsteadOfDefault() {
        assertEquals(61.25, suggest(session(60.0 to 12), userIncrementKg = 1.25).weightKg)
        assertEquals(62.5, suggest(session(60.0 to 12), userIncrementKg = 0.0).weightKg) // nonsense → default
    }

    @Test
    fun given_bodyweightSets_when_suggested_then_zeroKg_andOneMoreThanBestReps() {
        val result = suggest(session(0.0 to 12, 0.0 to 10))

        assertEquals(NextTarget(0.0, 13, Reason.BODYWEIGHT), result)
    }

    @Test
    fun given_bodyweightAtMaxReps_when_suggested_then_repsCapped() {
        assertEquals(1000, suggest(session(0.0 to 1000)).reps)
    }

    @Test
    fun given_userAndProgramRanges_when_rangeChosen_then_userWins_thenProgram_thenDefault() {
        assertEquals(6..8, ProgressionRule.repRange(user = 6..8, programItem = 10..15))
        assertEquals(10..15, ProgressionRule.repRange(user = null, programItem = 10..15))
        assertEquals(8..12, ProgressionRule.repRange(user = null, programItem = null))
        assertEquals(10..15, ProgressionRule.repRange(user = IntRange(9, 3), programItem = 10..15)) // empty: ignored
        assertEquals(8..12, ProgressionRule.repRange(user = 0..5, programItem = null)) // 0 reps: ignored
    }

    @Test
    fun given_bodyPartOrPrimaryMuscles_when_regionChosen_then_legsAreLower() {
        assertEquals(BodyRegion.LOWER, ProgressionRule.region("legs", listOf("adductors")))
        assertEquals(BodyRegion.LOWER, ProgressionRule.region("full_body", listOf("quadriceps", "shoulders")))
        assertEquals(BodyRegion.LOWER, ProgressionRule.region("back", listOf("hamstrings")))
        assertEquals(BodyRegion.UPPER, ProgressionRule.region("chest", listOf("chest", "triceps")))
    }

    @Test
    fun given_unitAndRegion_when_incrementChosen_then_defaultSteps() {
        assertEquals(2.5, ProgressionRule.increment(BodyRegion.UPPER, WeightUnit.KG))
        assertEquals(5.0, ProgressionRule.increment(BodyRegion.LOWER, WeightUnit.KG))
        assertEquals(5.0, ProgressionRule.increment(BodyRegion.UPPER, WeightUnit.LB))
        assertEquals(10.0, ProgressionRule.increment(BodyRegion.LOWER, WeightUnit.LB))
        assertEquals(5.0, ProgressionRule.increment(BodyRegion.UPPER, WeightUnit.LB, userIncrementKg = 2.27))
    }
}
