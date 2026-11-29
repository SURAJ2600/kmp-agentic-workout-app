// An exercise's past, as the rules and screens need it: database rows → rule inputs (LoggedSet, sessions), the
// catalog facts the rules read (body region, category, rest), and the text both apps show ("77.5 × 8", "1:30").
package app.yeahbuddy.workout

import app.yeahbuddy.catalog.decodeMuscles
import app.yeahbuddy.db.Catalog_exercise
import app.yeahbuddy.db.HistoryOf
import app.yeahbuddy.db.Workout_set
import app.yeahbuddy.rules.BodyRegion
import app.yeahbuddy.rules.LoggedSet
import app.yeahbuddy.rules.ProgressionRule
import app.yeahbuddy.rules.SetInput
import app.yeahbuddy.rules.SetKind
import app.yeahbuddy.units.WeightFormat
import app.yeahbuddy.units.WeightUnit

/** "Last time 77.5 kg × 8, 8, 7 · Best 80 kg × 6" on the exercise detail; both null = never logged. */
data class ExerciseHistory(
    /** The newest finished session's working sets: "77.5 kg × 8, 8, 7". */
    val lastTime: String?,
    /** The heaviest working set ever (more reps wins a tie): "80 kg × 6". */
    val best: String?,
) {
    val isEmpty: Boolean get() = lastTime == null && best == null
}

/** What the workout code needs from the catalog about one exercise; defaults when it is missing from the phone. */
internal data class ExerciseFacts(
    val name: String,
    val region: BodyRegion,
    val category: String,
    val met: Double?,
    val mechanic: String?,
    val defaultRestSeconds: Int,
    val timeBased: Boolean,
    val split: String?,
    /** Catalog equipment "body only": an empty weight means 0 kg (push-ups), not "not typed yet". */
    val bodyweight: Boolean = false,
) {
    companion object {
        private const val DEFAULT_REST_SECONDS = 90
        private const val BODY_ONLY = "body only"

        fun of(row: Catalog_exercise?, fallbackName: String): ExerciseFacts = if (row == null) {
            ExerciseFacts(fallbackName, BodyRegion.UPPER, "strength", null, null, DEFAULT_REST_SECONDS, false, null)
        } else {
            val primaries = decodeMuscles(row.primary_muscles)
            ExerciseFacts(
                name = row.name,
                region = ProgressionRule.region(row.body_part, primaries),
                category = row.category,
                met = row.met,
                mechanic = row.mechanic,
                defaultRestSeconds = row.default_rest_seconds.toInt(),
                timeBased = SetInput.isTimeBased(row.category, row.force),
                split = row.ppl_tag,
                bodyweight = row.equipment == BODY_ONLY,
            )
        }
    }
}

internal object WorkoutRows {
    /**
     * Can progression and PRs judge a set with this stored weight? On a weight-based exercise a null weight means
     * "never typed" — not 0 kg — so the set is left out (it still counts for volume, as 0, and for calories). On a
     * bodyweight or time-based exercise an empty weight is simply 0 kg.
     */
    fun weightKnown(weightKg: Double?, facts: ExerciseFacts): Boolean =
        weightKg != null || facts.bodyweight || facts.timeBased

    /** A stored set as the rules see it: null weight / reps count as 0 (callers drop unknown weights first). */
    fun loggedSet(set: Workout_set) = LoggedSet(
        weightKg = set.weight_kg ?: 0.0,
        reps = set.reps?.toInt() ?: 0,
        kind = SetKind.fromDb(set.kind),
        completed = set.completed_at != null,
        durationSeconds = set.duration_seconds?.toInt(),
    )

    fun loggedSet(row: HistoryOf) = LoggedSet(
        weightKg = row.weight_kg ?: 0.0,
        reps = row.reps?.toInt() ?: 0,
        kind = SetKind.fromDb(row.kind),
        completed = true,
        durationSeconds = row.duration_seconds?.toInt(),
    )

    /** History rows (newest workout first) → one list of sets per session, same order. */
    fun sessions(rows: List<HistoryOf>): List<List<LoggedSet>> =
        rows.groupBy { it.workout_id }.values.map { session -> session.map(::loggedSet) }

    /** [sessions] with only the sets the rules can judge ([weightKnown]). */
    fun judgedSessions(rows: List<HistoryOf>, facts: ExerciseFacts): List<List<LoggedSet>> =
        sessions(rows.filter { weightKnown(it.weight_kg, facts) })
}

internal object WorkoutText {
    private const val SECONDS_PER_MINUTE = 60
    private const val SECONDS_PER_HOUR = 3600
    private const val CLOCK_DIGITS = 2

    /** "1:12", "0:05": a countdown or a hold. */
    fun minutesSeconds(totalSeconds: Long): String {
        val s = totalSeconds.coerceAtLeast(0)
        return "${s / SECONDS_PER_MINUTE}:${(s % SECONDS_PER_MINUTE).toString().padStart(CLOCK_DIGITS, '0')}"
    }

    /** The session clock: "24:18", "1:02:05" past an hour. */
    fun elapsed(totalSeconds: Long): String {
        val s = totalSeconds.coerceAtLeast(0)
        if (s < SECONDS_PER_HOUR) return minutesSeconds(s)
        val minutes = (s % SECONDS_PER_HOUR) / SECONDS_PER_MINUTE
        return "${s / SECONDS_PER_HOUR}:${minutes.toString().padStart(CLOCK_DIGITS, '0')}:" +
            (s % SECONDS_PER_MINUTE).toString().padStart(CLOCK_DIGITS, '0')
    }

    /** One set as the "Previous" column and "Last time" show it: "77.5 × 8", "0:45" for a hold, "× 12" bodyweight. */
    fun set(set: LoggedSet, unit: WeightUnit, timeBased: Boolean): String = when {
        timeBased -> minutesSeconds((set.durationSeconds ?: 0).toLong())
        set.weightKg == 0.0 -> "× ${set.reps}"
        else -> WeightFormat.set(set.weightKg, set.reps, unit)
    }

    /** A session's working sets with the unit: "77.5 kg × 8, 8, 7" (one weight) or "80 kg × 8, 75 kg × 8". */
    fun session(sets: List<LoggedSet>, unit: WeightUnit, timeBased: Boolean): String? {
        val work = sets.filter { it.isWork }
        val weights = work.map { it.weightKg }.distinct()
        return when {
            work.isEmpty() -> null
            timeBased -> work.joinToString(", ") { minutesSeconds((it.durationSeconds ?: 0).toLong()) }
            weights.size == 1 -> weightPrefix(weights.single(), unit) + work.joinToString(", ") { it.reps.toString() }
            else -> work.joinToString(", ") { setWithUnit(it.weightKg, it.reps, unit) }
        }
    }

    /** "77.5 kg × " (or "× " for bodyweight), before one or more rep counts. */
    private fun weightPrefix(weightKg: Double, unit: WeightUnit): String =
        if (weightKg == 0.0) "× " else "${WeightFormat.withUnit(weightKg, unit)} × "

    /** "80 kg × 6" (one set, with the unit). */
    fun setWithUnit(weightKg: Double, reps: Int, unit: WeightUnit): String = weightPrefix(weightKg, unit) + reps

    /** "1 set", "3 sets". */
    fun count(n: Int, one: String, many: String = one + "s"): String = "$n ${if (n == 1) one else many}"
}
