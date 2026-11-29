// M07 muscle balance (decision D3): how many working sets hit each muscle group in a window (7 days on Today, 7 or
// 30 on the muscle map). Primary muscles only, whole sets: a set counts 1 in every display group that holds one of
// its primary muscles — never 2 in the same group (a set for "lats" + "middle back" is 1 back set).
// The 17 catalog muscle names (shared/catalog/catalog-snapshot.json) map to 8 groups; anything else is OTHER.
package app.yeahbuddy.rules

import kotlinx.datetime.TimeZone

/** The four rows on the Today card; each muscle group belongs to one. [split] picks its hue and pictogram. */
enum class BalanceRow(val label: String, val split: String) {
    PUSH("Chest, shoulders", "push"),
    PULL("Back, biceps", "pull"),
    CORE("Core", "core"),
    LEGS("Legs", "legs"),
}

/** A display group of the body map. [row] is null for [OTHER], which is counted but never shown. */
enum class MuscleGroup(val label: String, val row: BalanceRow?, val muscles: Set<String>) {
    CHEST("Chest", BalanceRow.PUSH, setOf("chest")),
    SHOULDERS_TRICEPS("Shoulders, triceps", BalanceRow.PUSH, setOf("shoulders", "triceps")),
    BACK_BICEPS(
        "Back, biceps",
        BalanceRow.PULL,
        setOf("lats", "middle back", "traps", "biceps", "forearms", "neck"),
    ),
    LOWER_BACK("Lower back", BalanceRow.CORE, setOf("lower back")),
    ABS("Abs", BalanceRow.CORE, setOf("abdominals")),
    QUADS("Quads", BalanceRow.LEGS, setOf("quadriceps", "adductors")),
    GLUTES_HAMSTRINGS("Glutes, hamstrings", BalanceRow.LEGS, setOf("glutes", "hamstrings", "abductors")),
    CALVES("Calves", BalanceRow.LEGS, setOf("calves")),
    OTHER("Other", null, emptySet()),
    ;

    companion object {
        private val byMuscle: Map<String, MuscleGroup> = entries.flatMap { g -> g.muscles.map { it to g } }.toMap()

        /** A catalog muscle name ("middle back") → its group; unknown or blank → [OTHER]. */
        fun of(muscle: String): MuscleGroup = byMuscle[muscle.trim().lowercase()] ?: OTHER
    }
}

/**
 * How dark a group is drawn: 0 sets, 1–3, 4–6, 7–9, 10+. [level] is 0 (none) … 4 (darkest); [share] is how much of
 * the split hue covers surfaceRaised (the design's color-mix 0 / 30 / 55 / 80 / 100 %; 0 = plain surfaceRaised).
 */
enum class Shade(val share: Double) {
    NONE(0.0),
    LIGHT(SHARE_LIGHT),
    MEDIUM(SHARE_MEDIUM),
    STRONG(SHARE_STRONG),
    MAX(1.0),
    ;

    val level: Int get() = ordinal

    companion object {
        private const val SETS_PER_STEP = 3

        /** The [share] of a shade [level] (outside 0…4 is clamped). */
        fun share(level: Int): Double = entries[level.coerceIn(0, MAX.level)].share

        fun of(sets: Int): Shade = when {
            sets <= 0 -> NONE
            else -> entries[((sets - 1) / SETS_PER_STEP + 1).coerceAtMost(MAX.level)]
        }
    }
}

// The design's color-mix steps between none (0) and full (1).
private const val SHARE_LIGHT = 0.30
private const val SHARE_MEDIUM = 0.55
private const val SHARE_STRONG = 0.80

data class MuscleBalance(
    val setsByGroup: Map<MuscleGroup, Int>, // every group, OTHER included; 0 when not trained
    val setsByRow: Map<BalanceRow, Int>, // a set counts once per row, like once per group
) {
    fun shade(group: MuscleGroup): Shade = Shade.of(setsByGroup[group] ?: 0)

    companion object {
        /** Muscle balance over the window of [days] local days ending today (same window as [TrainingStats]). */
        fun of(workouts: List<FinishedWorkout>, nowMs: Long, tz: TimeZone, days: Int): MuscleBalance =
            of(TrainingStats.inWindow(workouts, nowMs, tz, days).flatMap { it.sets })

        /** Muscle balance of these sets: working sets only (warm-ups left out), primary muscles only. */
        fun of(sets: List<StatSet>): MuscleBalance {
            val groupsPerSet = sets.filter { it.loggedSet().isWork }.map { set ->
                set.primaryMuscles.map(MuscleGroup::of).ifEmpty { setOf(MuscleGroup.OTHER) }
            }
            return MuscleBalance(
                setsByGroup = MuscleGroup.entries.associateWith { g -> groupsPerSet.count { g in it } },
                setsByRow = BalanceRow.entries.associateWith { row ->
                    groupsPerSet.count { groups -> groups.any { it.row == row } }
                },
            )
        }
    }
}
