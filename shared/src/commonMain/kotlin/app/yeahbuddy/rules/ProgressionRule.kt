// Double progression: decides the weight for the next session of an exercise from the last one.
// Pure Kotlin (no I/O), so it runs identically on Android, iOS and the server, and is easy to unit test.
// `suggest` reads the whole recent history (M05); `next` is the single-session building block it grew from.
package app.yeahbuddy.rules

import app.yeahbuddy.units.WeightUnit
import kotlin.math.floor
import kotlin.math.max

enum class BodyRegion { UPPER, LOWER }

sealed interface Suggestion {
    val weightKg: Double

    /** Every set hit the top of the rep range: go heavier. */
    data class Increase(override val weightKg: Double) : Suggestion

    /** At least one set fell short: same weight again. [misses] counts consecutive misses so far. */
    data class Repeat(override val weightKg: Double, val misses: Int) : Suggestion

    /** Missed [ProgressionRule.MISSES_BEFORE_DELOAD] times in a row: drop 10% and build back up. */
    data class Deload(override val weightKg: Double) : Suggestion
}

/** What the next session of an exercise should aim for, per set. */
data class NextTarget(
    /** Stored kg (2 decimals); null = first time on this exercise, the user picks. */
    val weightKg: Double?,
    val reps: Int,
    val reason: Reason,
) {
    enum class Reason { FIRST_TIME, INCREASE, REPEAT, DELOAD, BODYWEIGHT }
}

object ProgressionRule {
    const val UPPER_INCREMENT_KG = 2.5
    const val LOWER_INCREMENT_KG = 5.0
    const val MISSES_BEFORE_DELOAD = 3
    private const val PLATE_STEP_KG = 2.5
    private const val DELOAD_FACTOR = 0.9 // a deload takes 10% off
    private const val FLOOR_TOLERANCE = 1e-9 // 45.0 / 2.5 may come out as 17.999…: still 18 steps

    /** Used when neither the user nor the program sets a rep range. */
    val DEFAULT_REP_RANGE = 8..12
    private val LOWER_BODY_MUSCLES = setOf("quadriceps", "hamstrings", "glutes", "calves")

    /** The rep range to aim for: the user's own > the program item's > 8–12. Empty or < 1 ranges are ignored. */
    fun repRange(user: IntRange?, programItem: IntRange?): IntRange =
        listOfNotNull(user, programItem).firstOrNull { !it.isEmpty() && it.first >= 1 } ?: DEFAULT_REP_RANGE

    /** Legs (by body part or by a leg muscle as a primary) progress in bigger steps. */
    fun region(bodyPart: String, primaryMuscles: List<String>): BodyRegion = if (bodyPart == "legs" ||
        primaryMuscles.any { it in LOWER_BODY_MUSCLES }
    ) {
        BodyRegion.LOWER
    } else {
        BodyRegion.UPPER
    }

    /** The step up after a hit, in [unit]: the user's own increment, else 2.5/5 kg or 5/10 lb. */
    fun increment(region: BodyRegion, unit: WeightUnit, userIncrementKg: Double? = null): Double = when {
        userIncrementKg != null && userIncrementKg > 0 -> unit.fromKg(userIncrementKg)
        region == BodyRegion.LOWER -> unit.lowerIncrement
        else -> unit.upperIncrement
    }

    /**
     * The next target from [history]: finished sessions of this exercise, newest first, each with its sets.
     * Per session only completed non-warm-up sets count; W = the top weight, and the session is a hit when every set
     * at W reached the top of [repRange] (lighter ramp-up sets don't matter). A hit → W + increment at the bottom of
     * the range; [MISSES_BEFORE_DELOAD] misses in a row *at the same W* → 10% off, rounded down to a plate step;
     * otherwise W again at the top of the range. All maths in the user's [unit], so lb users get round lb numbers.
     */
    fun suggest(
        history: List<List<LoggedSet>>,
        repRange: IntRange,
        region: BodyRegion,
        unit: WeightUnit,
        userIncrementKg: Double? = null,
    ): NextTarget {
        val sessions = history.mapNotNull { Session.of(it, unit) }
        val newest = sessions.firstOrNull()
        return when {
            newest == null -> NextTarget(null, repRange.first, NextTarget.Reason.FIRST_TIME)

            newest.top == 0.0 ->
                NextTarget(0.0, (newest.bestReps + 1).coerceAtMost(SetInput.MAX_REPS), NextTarget.Reason.BODYWEIGHT)

            newest.hit(repRange) -> NextTarget(
                unit.toKg(newest.top + increment(region, unit, userIncrementKg)),
                repRange.first,
                NextTarget.Reason.INCREASE,
            )

            sessions.takeWhile { it.top == newest.top && !it.hit(repRange) }.size >= MISSES_BEFORE_DELOAD ->
                NextTarget(unit.toKg(deload(newest.top, unit)), repRange.last, NextTarget.Reason.DELOAD)

            else -> NextTarget(unit.toKg(newest.top), repRange.last, NextTarget.Reason.REPEAT)
        }
    }

    /** 10% off [top] (in [unit]), rounded down to a plate step — but never below one step ("0 kg" isn't a deload). */
    private fun deload(top: Double, unit: WeightUnit): Double {
        val steps = floor(top * DELOAD_FACTOR / unit.step + FLOOR_TOLERANCE)
        return max(steps * unit.step, minOf(top, unit.step))
    }

    /** One past session reduced to its top weight (in the display unit) and the sets done at it. */
    private class Session(val top: Double, private val topReps: List<Int>) {
        val bestReps: Int get() = topReps.max()

        fun hit(range: IntRange): Boolean = topReps.all { it >= range.last }

        companion object {
            fun of(sets: List<LoggedSet>, unit: WeightUnit): Session? {
                val work = sets.filter { it.isWork }.map { unit.fromKg(it.weightKg) to it.reps }
                val top = work.maxOfOrNull { it.first } ?: return null
                return Session(top, work.filter { it.first == top }.map { it.second })
            }
        }
    }

    /**
     * @param repsPerSet reps actually done in each working set, e.g. [8, 8, 7]
     * @param repRange the target range, e.g. 6..8 (only the top, 8, matters here)
     * @param previousMisses consecutive sessions already missed before this one
     */
    fun next(
        weightKg: Double,
        repsPerSet: List<Int>,
        repRange: IntRange,
        region: BodyRegion,
        previousMisses: Int = 0,
    ): Suggestion {
        require(repsPerSet.isNotEmpty()) { "Need at least one set" }

        if (repsPerSet.all { it >= repRange.last }) {
            val step = if (region == BodyRegion.UPPER) UPPER_INCREMENT_KG else LOWER_INCREMENT_KG
            return Suggestion.Increase(weightKg + step)
        }

        val misses = previousMisses + 1
        return if (misses >= MISSES_BEFORE_DELOAD) {
            // 10% off, rounded down to a weight you can actually load with 1.25 kg plates.
            Suggestion.Deload(floor(weightKg * DELOAD_FACTOR / PLATE_STEP_KG) * PLATE_STEP_KG)
        } else {
            Suggestion.Repeat(weightKg, misses)
        }
    }
}
