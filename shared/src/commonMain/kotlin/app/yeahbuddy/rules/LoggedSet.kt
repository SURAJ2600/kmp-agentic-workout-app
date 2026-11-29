// One set as the rules see it (progression, PRs, volume): plain values, no database types, so the rules stay pure.
package app.yeahbuddy.rules

enum class SetKind(val db: String) {
    WARMUP("warmup"),
    WORKING("working"),
    DROP("drop"),
    FAILURE("failure"),
    ;

    companion object {
        /** The DB value back to a kind; anything unknown counts as a working set. */
        fun fromDb(value: String): SetKind = entries.firstOrNull { it.db == value } ?: WORKING
    }
}

data class LoggedSet(
    val weightKg: Double = 0.0, // 0 = bodyweight
    val reps: Int = 0,
    val kind: SetKind = SetKind.WORKING,
    val completed: Boolean = true,
    val durationSeconds: Int? = null, // time-based sets (planks, cardio)
) {
    /** Done and not a warm-up: the sets progression, PRs and volume look at. */
    val isWork: Boolean get() = completed && kind != SetKind.WARMUP
}

object Volume {
    /** Σ weight × reps over completed, non-warm-up sets, in kg. */
    fun totalKg(sets: List<LoggedSet>): Double = sets.filter { it.isWork }.sumOf { it.weightKg * it.reps }
}
