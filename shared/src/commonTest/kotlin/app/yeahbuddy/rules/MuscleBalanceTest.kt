// Unit tests for the muscle balance (decision D3): the 17 catalog muscles → 8 groups → 4 Today rows,
// unknown → Other, one count per group per set, warm-ups left out, the 0 / 1–3 / 4–6 / 7–9 / 10+ shade buckets
// and the window.
package app.yeahbuddy.rules

import app.yeahbuddy.testing.StatsFixtures.BERLIN
import app.yeahbuddy.testing.StatsFixtures.at
import app.yeahbuddy.testing.StatsFixtures.set
import app.yeahbuddy.testing.StatsFixtures.workout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class MuscleBalanceTest {

    // Every primary (and secondary) muscle name in shared/catalog/catalog-snapshot.json, checked 2026-11-25.
    private val catalogMuscles = listOf(
        "abdominals", "abductors", "adductors", "biceps", "calves", "chest", "forearms", "glutes", "hamstrings", "lats",
        "lower back", "middle back", "neck", "quadriceps", "shoulders", "traps", "triceps",
    )

    @Test
    fun given_all17CatalogMuscles_when_mapped_then_eachLandsInItsPlannedGroup() {
        val expected = mapOf(
            "chest" to MuscleGroup.CHEST,
            "shoulders" to MuscleGroup.SHOULDERS_TRICEPS,
            "triceps" to MuscleGroup.SHOULDERS_TRICEPS,
            "lats" to MuscleGroup.BACK_BICEPS,
            "middle back" to MuscleGroup.BACK_BICEPS,
            "traps" to MuscleGroup.BACK_BICEPS,
            "biceps" to MuscleGroup.BACK_BICEPS,
            "forearms" to MuscleGroup.BACK_BICEPS,
            "neck" to MuscleGroup.BACK_BICEPS,
            "lower back" to MuscleGroup.LOWER_BACK,
            "abdominals" to MuscleGroup.ABS,
            "quadriceps" to MuscleGroup.QUADS,
            "adductors" to MuscleGroup.QUADS,
            "glutes" to MuscleGroup.GLUTES_HAMSTRINGS,
            "hamstrings" to MuscleGroup.GLUTES_HAMSTRINGS,
            "abductors" to MuscleGroup.GLUTES_HAMSTRINGS,
            "calves" to MuscleGroup.CALVES,
        )

        assertEquals(catalogMuscles.sorted(), expected.keys.sorted())
        assertEquals(expected, catalogMuscles.associateWith(MuscleGroup::of))
    }

    @Test
    fun given_groups_when_rowsRead_then_matchTheTodayCard() {
        val rows = MuscleGroup.entries.associateWith { it.row }

        assertEquals(
            mapOf(
                MuscleGroup.CHEST to BalanceRow.PUSH,
                MuscleGroup.SHOULDERS_TRICEPS to BalanceRow.PUSH,
                MuscleGroup.BACK_BICEPS to BalanceRow.PULL,
                MuscleGroup.LOWER_BACK to BalanceRow.CORE,
                MuscleGroup.ABS to BalanceRow.CORE,
                MuscleGroup.QUADS to BalanceRow.LEGS,
                MuscleGroup.GLUTES_HAMSTRINGS to BalanceRow.LEGS,
                MuscleGroup.CALVES to BalanceRow.LEGS,
                MuscleGroup.OTHER to null,
            ),
            rows,
        )
    }

    @Test
    fun given_unknownOrOddlyWrittenMuscle_when_mapped_then_otherOrNormalised() {
        assertEquals(MuscleGroup.OTHER, MuscleGroup.of("obliques"))
        assertEquals(MuscleGroup.OTHER, MuscleGroup.of(""))
        assertEquals(MuscleGroup.BACK_BICEPS, MuscleGroup.of(" Middle Back "))
    }

    @Test
    fun given_setHittingTwoMusclesOfOneGroup_when_counted_then_onceForThatGroup() {
        val row = set(primaryMuscles = listOf("lats", "middle back", "biceps"))

        val balance = MuscleBalance.of(listOf(row))

        assertEquals(1, balance.setsByGroup[MuscleGroup.BACK_BICEPS])
        assertEquals(1, balance.setsByRow[BalanceRow.PULL])
    }

    @Test
    fun given_setHittingTwoGroupsOfOneRow_when_counted_then_oncePerGroup_andOnceForTheRow() {
        val closeGripBench = set(primaryMuscles = listOf("chest", "triceps"))

        val balance = MuscleBalance.of(listOf(closeGripBench, closeGripBench))

        assertEquals(2, balance.setsByGroup[MuscleGroup.CHEST])
        assertEquals(2, balance.setsByGroup[MuscleGroup.SHOULDERS_TRICEPS])
        assertEquals(2, balance.setsByRow[BalanceRow.PUSH])
    }

    @Test
    fun given_unknownOrMissingMuscles_when_counted_then_other_andNoRow() {
        val sets = listOf(set(primaryMuscles = listOf("obliques")), set(primaryMuscles = emptyList()))

        val balance = MuscleBalance.of(sets)

        assertEquals(2, balance.setsByGroup[MuscleGroup.OTHER])
        assertEquals(BalanceRow.entries.associateWith { 0 }, balance.setsByRow)
    }

    @Test
    fun given_warmUpsAndOtherKinds_when_counted_then_onlyWarmUpsLeftOut() {
        val sets = listOf(
            set(kind = SetKind.WARMUP),
            set(kind = SetKind.WORKING),
            set(kind = SetKind.DROP),
            set(kind = SetKind.FAILURE),
            set(weightKg = null, reps = null, durationSec = 30), // bodyweight / time-based still a set
        )

        assertEquals(4, MuscleBalance.of(sets).setsByGroup[MuscleGroup.CHEST])
    }

    @Test
    fun given_noSets_when_counted_then_everyGroupZero() {
        val balance = MuscleBalance.of(emptyList())

        assertEquals(MuscleGroup.entries.associateWith { 0 }, balance.setsByGroup)
        assertEquals(Shade.NONE, balance.shade(MuscleGroup.CHEST))
    }

    @Test
    fun given_setCounts_when_shaded_then_bucketsAre0_1to3_4to6_7to9_10plus() {
        val shades = listOf(0, 1, 3, 4, 6, 7, 9, 10, 25, -1).associateWith(Shade::of)

        assertEquals(
            mapOf(
                0 to Shade.NONE,
                1 to Shade.LIGHT,
                3 to Shade.LIGHT,
                4 to Shade.MEDIUM,
                6 to Shade.MEDIUM,
                7 to Shade.STRONG,
                9 to Shade.STRONG,
                10 to Shade.MAX,
                25 to Shade.MAX,
                -1 to Shade.NONE,
            ),
            shades,
        )
    }

    @Test
    fun given_shades_when_levelRead_then_zeroToFourLightToDark() {
        assertEquals(listOf(0, 1, 2, 3, 4), Shade.entries.map { it.level })
    }

    @Test
    fun given_shadeLevels_when_shareRead_then_designColorMix_clamped() {
        assertEquals(listOf(0.0, 0.30, 0.55, 0.80, 1.0), (0..4).map(Shade::share))
        assertEquals(0.0, Shade.share(-1)) // plain surfaceRaised
        assertEquals(1.0, Shade.share(9))
    }

    @Test
    fun given_balanceRows_when_splitRead_then_theirSplitIds() {
        assertEquals(listOf("push", "pull", "core", "legs"), BalanceRow.entries.map { it.split })
    }

    @Test
    fun given_fourSetsOfQuads_when_shaded_then_medium() {
        val balance = MuscleBalance.of(List(4) { set(primaryMuscles = listOf("quadriceps")) })

        assertEquals(Shade.MEDIUM, balance.shade(MuscleGroup.QUADS))
        assertEquals(Shade.NONE, balance.shade(MuscleGroup.CALVES))
    }

    @Test
    fun given_workoutsAcrossAMonth_when_7or30Days_then_onlyTheWindowCounts() {
        val now = at(BERLIN, 2026, 11, 25)
        val workouts = listOf(
            workout(at(BERLIN, 2026, 11, 24), sets = listOf(set(primaryMuscles = listOf("chest")))),
            workout(at(BERLIN, 2026, 11, 5), sets = listOf(set(primaryMuscles = listOf("chest")))),
            workout(at(BERLIN, 2026, 10, 1), sets = listOf(set(primaryMuscles = listOf("chest")))), // > 30 days
            workout(at(BERLIN, 2026, 11, 26), sets = listOf(set(primaryMuscles = listOf("chest")))), // future
        )

        assertEquals(1, MuscleBalance.of(workouts, now, BERLIN, days = 7).setsByGroup[MuscleGroup.CHEST])
        assertEquals(2, MuscleBalance.of(workouts, now, BERLIN, days = 30).setsByGroup[MuscleGroup.CHEST])
    }

    @Test
    fun given_otherGroup_when_rowRead_then_null() {
        assertNull(MuscleGroup.OTHER.row)
    }
}
