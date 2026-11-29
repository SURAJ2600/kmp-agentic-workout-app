// Every value a user types or steps into a set row goes through here, so it always fits the database (and later the
// server: same limits as its CHECK constraints). Steppers move in the user's unit (kg ±2.5, lb ±5); storage is kg.
package app.yeahbuddy.rules

import app.yeahbuddy.units.WeightUnit

object SetInput {
    const val MAX_REPS = 1000
    const val MAX_WEIGHT_KG = 9999.99
    const val MAX_DURATION_SECONDS = 24 * 60 * 60
    const val DURATION_STEP_SECONDS = 15

    fun reps(value: Int): Int = value.coerceIn(0, MAX_REPS)

    /** Clamped to 0–9999.99 and rounded to 2 decimals (what the DB keeps); NaN → 0. */
    fun weightKg(value: Double): Double =
        if (value.isNaN()) 0.0 else WeightUnit.roundTo(value.coerceIn(0.0, MAX_WEIGHT_KG), 2)

    fun durationSeconds(value: Int): Int = value.coerceIn(0, MAX_DURATION_SECONDS)

    /** One tap on the weight stepper: [steps] × the unit's step (2.5 kg / 5 lb), from the value the user sees. */
    fun stepWeight(currentKg: Double, unit: WeightUnit, steps: Int): Double =
        weightKg(unit.toKg(unit.fromKg(currentKg) + steps * unit.step))

    fun stepReps(current: Int, steps: Int): Int = reps(current + steps)

    fun stepDuration(currentSeconds: Int, steps: Int): Int =
        durationSeconds(currentSeconds + steps * DURATION_STEP_SECONDS)

    /** Typed weight in [unit] ("62,5" works too) → stored kg; null when it isn't a number. */
    fun parseWeight(text: String, unit: WeightUnit): Double? =
        text.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() }?.let { weightKg(unit.toKg(it)) }

    /** Typed reps → 0–1000; null when it isn't a whole number. */
    fun parseReps(text: String): Int? = text.trim().toIntOrNull()?.let(::reps)

    /** Cardio and holds (planks, wall sits) log a duration instead of weight × reps. */
    fun isTimeBased(category: String, force: String?): Boolean = category == "cardio" || force == "static"
}
