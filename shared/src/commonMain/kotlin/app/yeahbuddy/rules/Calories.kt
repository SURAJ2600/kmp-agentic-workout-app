// Estimated calories for a finished workout: kcal = MET × body weight (kg) × hours. MET ("metabolic equivalent")
// says how hard an activity is; values are from the Compendium of Physical Activities. The catalog has no MET per
// exercise yet, so each exercise falls back to its category. Always shown as "estimated".
package app.yeahbuddy.rules

import kotlin.math.roundToInt

/** One exercise of the workout: its catalog MET (null = unknown), category, and how many sets were completed. */
data class ExerciseEffort(val met: Double?, val category: String, val completedSets: Int)

/** [assumedBodyWeight] = no body weight known, so 70 kg was used (the summary's info tip says so). */
data class CalorieEstimate(val kcal: Int, val assumedBodyWeight: Boolean)

object Calories {
    const val FALLBACK_BODY_WEIGHT_KG = 70.0
    const val MAX_DURATION_MS = 3 * 60 * 60 * 1000L // a workout left open all afternoon is not 6 hours of lifting
    private const val MS_PER_HOUR = 60 * 60 * 1000.0
    private const val DEFAULT_MET = 3.5

    /** Category → MET when the exercise has none (the dataset's category names). */
    private val CATEGORY_MET = mapOf(
        "strength" to 3.5,
        "powerlifting" to 6.0,
        "olympic weightlifting" to 6.0,
        "strongman" to 6.0,
        "plyometrics" to 8.0,
        "cardio" to 7.0,
        "stretching" to 2.3,
    )

    fun metOf(met: Double?, category: String): Double = met?.takeIf { it > 0 } ?: CATEGORY_MET[category] ?: DEFAULT_MET

    /**
     * MET is averaged over the exercises weighted by their completed sets; the duration is clamped to 0–3 h (a clock
     * that went backwards gives 0). Null when no set was completed. A missing or non-positive [bodyWeightKg] → 70 kg.
     */
    fun estimate(
        exercises: List<ExerciseEffort>,
        startedAtMs: Long,
        endedAtMs: Long,
        bodyWeightKg: Double?,
    ): CalorieEstimate? {
        val done = exercises.filter { it.completedSets > 0 }
        if (done.isEmpty()) return null
        val met = done.sumOf { metOf(it.met, it.category) * it.completedSets } / done.sumOf { it.completedSets }
        val hours = (endedAtMs - startedAtMs).coerceIn(0, MAX_DURATION_MS) / MS_PER_HOUR
        val weight = bodyWeightKg?.takeIf { it > 0 }
        val kcal = (met * (weight ?: FALLBACK_BODY_WEIGHT_KG) * hours).roundToInt()
        return CalorieEstimate(kcal, assumedBodyWeight = weight == null)
    }
}
