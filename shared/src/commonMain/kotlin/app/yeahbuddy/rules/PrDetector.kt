// Personal records: does a just-completed set beat everything the user did on this exercise before?
// A PR needs something to beat: the very first session on an exercise sets the baseline and celebrates nothing.
package app.yeahbuddy.rules

import app.yeahbuddy.units.WeightUnit
import kotlin.math.abs

/** In priority order: a set that is several PRs at once celebrates only the first. */
enum class PrKind(val db: String) {
    MAX_WEIGHT("max_weight"),
    E1RM("e1rm"),
    MAX_REPS_AT_WEIGHT("max_reps_at_weight"),
    MAX_DURATION("max_duration"),
}

/** [value] is kg for MAX_WEIGHT and E1RM, reps for MAX_REPS_AT_WEIGHT, seconds for MAX_DURATION. */
data class PrHit(val kind: PrKind, val value: Double)

object PrDetector {
    /** Epley is only trustworthy up to about 12 reps. */
    const val E1RM_MAX_REPS = 12
    private const val EPLEY_DIVISOR = 30.0
    private const val E1RM_MARGIN = 0.01 // float noise is not a PR
    private const val SAME_WEIGHT_KG = 0.01 // stored kg have 2 decimals
    private const val E1RM_DECIMALS = 2

    /** Estimated one-rep max (Epley `w × (1 + r/30)`): w itself at 1 rep, null above 12 reps or below 1. */
    fun e1rm(weightKg: Double, reps: Int): Double? = when {
        reps == 1 -> weightKg
        reps in 2..E1RM_MAX_REPS -> weightKg * (1 + reps / EPLEY_DIVISOR)
        else -> null
    }

    /**
     * Every record [set] breaks, best first (empty = none). [baseline] = this exercise's sets from earlier finished
     * workouts plus the earlier sets of this workout; only completed non-warm-up sets count, so callers can pass
     * them unfiltered. Bodyweight sets (0 kg) can only be reps PRs; time-based sets only duration PRs.
     */
    fun detect(set: LoggedSet, baseline: List<LoggedSet>): List<PrHit> {
        if (!set.isWork) return emptyList()
        return weightHits(set, baseline.filter { it.isWork && it.reps >= 1 }) +
            listOfNotNull(durationHit(set, baseline.filter { it.isWork && (it.durationSeconds ?: 0) > 0 }))
    }

    private fun weightHits(set: LoggedSet, base: List<LoggedSet>): List<PrHit> {
        if (set.reps < 1 || base.isEmpty()) return emptyList()
        val hits = mutableListOf<PrHit>()
        if (set.weightKg > base.maxOf { it.weightKg } + SAME_WEIGHT_KG / 2) {
            hits += PrHit(PrKind.MAX_WEIGHT, set.weightKg)
        }
        val setE1rm = e1rm(set.weightKg, set.reps)
        val bestE1rm = base.mapNotNull { e1rm(it.weightKg, it.reps) }.maxOrNull()
        if (setE1rm != null && bestE1rm != null && setE1rm > bestE1rm + E1RM_MARGIN) {
            hits += PrHit(PrKind.E1RM, WeightUnit.roundTo(setE1rm, E1RM_DECIMALS))
        }
        val bestRepsHere = base.filter { abs(it.weightKg - set.weightKg) <= SAME_WEIGHT_KG }.maxOfOrNull { it.reps }
        if (bestRepsHere != null && set.reps > bestRepsHere) {
            hits += PrHit(PrKind.MAX_REPS_AT_WEIGHT, set.reps.toDouble())
        }
        return hits
    }

    private fun durationHit(set: LoggedSet, base: List<LoggedSet>): PrHit? {
        val seconds = set.durationSeconds
        val best = base.maxOfOrNull { it.durationSeconds ?: 0 }
        return if (seconds != null && best != null &&
            seconds > best
        ) {
            PrHit(PrKind.MAX_DURATION, seconds.toDouble())
        } else {
            null
        }
    }
}
