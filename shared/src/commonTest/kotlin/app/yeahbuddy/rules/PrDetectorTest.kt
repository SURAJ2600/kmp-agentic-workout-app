// Unit tests for PrDetector (personal records) and Volume. commonTest: they run on JVM and on the iOS simulator.
package app.yeahbuddy.rules

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PrDetectorTest {

    private fun set(weightKg: Double, reps: Int, kind: SetKind = SetKind.WORKING, completed: Boolean = true) =
        LoggedSet(weightKg = weightKg, reps = reps, kind = kind, completed = completed)

    private fun timed(seconds: Int) = LoggedSet(durationSeconds = seconds)

    private fun kinds(set: LoggedSet, baseline: List<LoggedSet>) = PrDetector.detect(set, baseline).map { it.kind }

    // ---- e1RM (Epley) ----

    @Test
    fun given_oneRep_when_e1rm_then_theWeightItself() {
        assertEquals(100.0, PrDetector.e1rm(100.0, 1))
    }

    @Test
    fun given_twelveReps_when_e1rm_then_epley() {
        assertEquals(140.0, PrDetector.e1rm(100.0, 12)!!, 1e-9) // 100 × (1 + 12/30)
    }

    @Test
    fun given_thirteenOrZeroReps_when_e1rm_then_none() {
        assertNull(PrDetector.e1rm(100.0, 13))
        assertNull(PrDetector.e1rm(100.0, 0))
    }

    // ---- detect ----

    @Test
    fun given_firstSessionOnExercise_when_detected_then_noPr() {
        assertEquals(emptyList(), kinds(set(100.0, 5), baseline = emptyList()))
    }

    @Test
    fun given_heavierSet_when_detected_then_maxWeightFirst_thenE1rm() {
        val hits = PrDetector.detect(set(62.5, 8), listOf(set(60.0, 8)))

        assertEquals(listOf(PrKind.MAX_WEIGHT, PrKind.E1RM), hits.map { it.kind })
        assertEquals(62.5, hits[0].value)
        assertEquals(79.17, hits[1].value) // 62.5 × (1 + 8/30) = 79.1666…
    }

    @Test
    fun given_equalWeightAndReps_when_detected_then_noPr() {
        assertEquals(emptyList(), kinds(set(60.0, 8), listOf(set(60.0, 8))))
    }

    @Test
    fun given_moreRepsAtSameWeight_when_detected_then_e1rmAndRepsPr() {
        val hits = PrDetector.detect(set(60.0, 9), listOf(set(60.0, 8), set(50.0, 12)))

        assertEquals(listOf(PrKind.E1RM, PrKind.MAX_REPS_AT_WEIGHT), hits.map { it.kind })
        assertEquals(9.0, hits[1].value)
    }

    @Test
    fun given_moreRepsAboveTwelveAtSameWeight_when_detected_then_repsPrOnly() {
        assertEquals(listOf(PrKind.MAX_REPS_AT_WEIGHT), kinds(set(40.0, 15), listOf(set(40.0, 14), set(60.0, 8))))
    }

    @Test
    fun given_weightNeverDoneBefore_when_moreRepsButLowerE1rm_then_noPr() {
        assertEquals(emptyList(), kinds(set(50.0, 10), listOf(set(60.0, 8))))
    }

    @Test
    fun given_heavierSetAboveTwelveReps_when_detected_then_maxWeightButNoE1rm() {
        assertEquals(listOf(PrKind.MAX_WEIGHT), kinds(set(65.0, 13), listOf(set(60.0, 8))))
    }

    @Test
    fun given_e1rmOnlyFloatNoiseHigher_when_detected_then_noPr() {
        // 75 × (1 + 2/30) = 80.0 vs 80 × 1 = 80.0: same estimate, not a record.
        assertEquals(emptyList(), kinds(set(75.0, 2), listOf(set(80.0, 1), set(75.0, 2))))
    }

    @Test
    fun given_warmupSet_when_detected_then_neverAPr() {
        assertEquals(emptyList(), kinds(set(200.0, 5, SetKind.WARMUP), listOf(set(60.0, 8))))
    }

    @Test
    fun given_baselineOfOnlyWarmupsAndPlannedSets_when_detected_then_treatedAsFirstTime() {
        val baseline = listOf(set(40.0, 10, SetKind.WARMUP), set(80.0, 8, completed = false))

        assertEquals(emptyList(), kinds(set(60.0, 8), baseline))
    }

    @Test
    fun given_bodyweightSets_when_moreReps_then_repsPrOnly() {
        assertEquals(listOf(PrKind.MAX_REPS_AT_WEIGHT), kinds(set(0.0, 12), listOf(set(0.0, 10))))
    }

    @Test
    fun given_zeroRepSet_when_detected_then_noWeightPr() {
        assertEquals(emptyList(), kinds(set(100.0, 0), listOf(set(60.0, 8))))
    }

    @Test
    fun given_longerHold_when_detected_then_durationPr_butFirstOrEqualHoldIsNot() {
        assertEquals(listOf(PrKind.MAX_DURATION), kinds(timed(75), listOf(timed(60))))
        assertEquals(emptyList(), kinds(timed(60), listOf(timed(60))))
        assertEquals(emptyList(), kinds(timed(90), emptyList()))
    }

    // ---- volume ----

    @Test
    fun given_mixedSets_when_volumeSummed_then_onlyCompletedNonWarmups() {
        val sets = listOf(
            set(60.0, 12),
            set(60.0, 12),
            set(60.0, 12),
            set(40.0, 10, SetKind.WARMUP),
            set(60.0, 12, completed = false),
        )

        assertEquals(2160.0, Volume.totalKg(sets))
    }

    @Test
    fun given_unknownDbKind_when_mapped_then_working() {
        assertEquals(SetKind.WARMUP, SetKind.fromDb("warmup"))
        assertEquals(SetKind.WORKING, SetKind.fromDb("superset"))
    }
}
