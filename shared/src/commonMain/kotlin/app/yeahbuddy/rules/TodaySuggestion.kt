// M07 Today card: which split to train today. Among push / pull / legs, the one trained longest ago wins (never
// trained beats everything); ties → fewer working sets of that split in the last 7 days → the order push, pull,
// legs. "Last trained" is a local calendar day, so two splits trained on the same day tie. This only picks the
// SPLIT; what Start opens (a program of that split, else a repeat of its latest workout, else an empty one: D5) is
// the store's job. [rankPrograms] orders the caller's visible programs of the split by the profile's location/level.
package app.yeahbuddy.rules

import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.daysUntil

data class SplitSuggestion(
    val split: String, // "push" | "pull" | "legs"
    val lastTrained: LocalDate?, // null: never trained
    val daysSince: Int?, // null: never trained; 0: trained today
)

/** A visible program the Today card could start. */
data class ProgramCandidate(val id: String, val split: String, val location: String, val level: String)

object TodaySuggestion {
    val SPLITS = listOf("push", "pull", "legs")

    /**
     * The split to suggest today. [workouts]: finished workouts (all history, or at least back to each split's
     * latest); a future-dated start is ignored. A workout's split is [TrainingStats.workoutSplit].
     */
    fun suggest(workouts: List<FinishedWorkout>, nowMs: Long, tz: TimeZone): SplitSuggestion {
        val today = TrainingStats.localDate(nowMs, tz)
        val past = workouts.filter { it.startedAtMs <= nowMs }
        val lastTrained: Map<String, LocalDate> = past
            .mapNotNull { w -> TrainingStats.workoutSplit(w)?.let { it to TrainingStats.localDate(w.startedAtMs, tz) } }
            .groupBy({ it.first }, { it.second })
            .mapValues { (_, days) -> days.max() }
        val windowSets = TrainingStats.inWindow(past, nowMs, tz).flatMap { it.sets }.filter { it.loggedSet().isWork }
        val setsThisWeek = SPLITS.associateWith { split -> windowSets.count { it.pplTag == split } }

        val split = SPLITS.minWith(
            compareBy<String, LocalDate?>(nullsFirst(naturalOrder())) { lastTrained[it] } // never trained first
                .thenBy { setsThisWeek.getValue(it) }
                .thenBy { SPLITS.indexOf(it) },
        )
        val last = lastTrained[split]
        return SplitSuggestion(split = split, lastTrained = last, daysSince = last?.daysUntil(today))
    }

    /**
     * Programs of [split] best first: same location and level, then same location, then same level, then the rest
     * (each group keeps the caller's order). A null profile value matches nothing.
     */
    fun rankPrograms(
        candidates: List<ProgramCandidate>,
        split: String,
        location: String?,
        level: String?,
    ): List<ProgramCandidate> = candidates
        .filter { it.split == split }
        .sortedWith(
            compareByDescending<ProgramCandidate> { it.location == location }.thenByDescending { it.level == level },
        )
}
