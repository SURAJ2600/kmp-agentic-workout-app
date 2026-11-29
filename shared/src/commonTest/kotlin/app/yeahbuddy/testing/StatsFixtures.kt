// Building blocks for the Today stats tests: local wall-clock times in a named zone as epoch ms, and finished
// workouts / sets with defaults (rules.TrainingStats, MuscleBalance, TodaySuggestion).
package app.yeahbuddy.testing

import app.yeahbuddy.rules.FinishedWorkout
import app.yeahbuddy.rules.SetKind
import app.yeahbuddy.rules.StatSet
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant

object StatsFixtures {
    val BERLIN = TimeZone.of("Europe/Berlin")
    val LOS_ANGELES = TimeZone.of("America/Los_Angeles")
    val AUCKLAND = TimeZone.of("Pacific/Auckland")

    const val HOUR_MS = 3_600_000L

    /** Epoch ms of the local wall-clock time [year]-[month]-[day] [hour]:[minute] in [tz]. */
    fun at(tz: TimeZone, year: Int, month: Int, day: Int, hour: Int = 12, minute: Int = 0): Long =
        LocalDateTime(year, month, day, hour, minute).toInstant(tz).toEpochMilliseconds()

    fun set(
        exerciseId: String = "bench",
        weightKg: Double? = 60.0,
        reps: Int? = 12,
        kind: SetKind = SetKind.WORKING,
        durationSec: Int? = null,
        pplTag: String? = "push",
        primaryMuscles: List<String> = listOf("chest"),
    ) = StatSet(exerciseId, kind, weightKg, reps, durationSec, pplTag, primaryMuscles)

    fun workout(
        startedAtMs: Long,
        sets: List<StatSet> = listOf(set()),
        id: String = "w$startedAtMs",
        endedAtMs: Long = startedAtMs + HOUR_MS,
        programSplit: String? = null,
        caloriesEst: Int? = null,
        title: String? = null,
    ) = FinishedWorkout(id, startedAtMs, endedAtMs, title, programSplit, caloriesEst, sets)
}
