// Turns what the user types in the body-stat boxes into the kg / cm / age the shared stores take, and back. The
// unit maths (lb, feet-inches, no drift when a value is left alone) is shared BodyUnits; this only parses text and
// prints numbers without a trailing ".0". Both decimal points and commas are accepted ("78,5").
package app.yeahbuddy.android.ui.onboarding

import app.yeahbuddy.profile.BodyUnits
import app.yeahbuddy.profile.FeetInches
import kotlin.math.roundToInt

internal object BodyStatsInput {
    /** Longest text a box takes ("123.45"). */
    const val MAX_LENGTH = 6

    fun parse(text: String): Double? = text.trim().replace(',', '.').toDoubleOrNull()

    /** 78.0 -> "78", 78.5 -> "78.5". */
    fun format(value: Double): String =
        if (value == value.roundToInt().toDouble()) value.roundToInt().toString() else value.toString()

    /** Only digits (and one decimal separator when [decimal]), at most [MAX_LENGTH] characters. */
    fun clean(text: String, decimal: Boolean = false): String {
        val kept = text.filter { it.isDigit() || (decimal && (it == '.' || it == ',')) }.take(MAX_LENGTH)
        val separator = kept.indexOfFirst { it == '.' || it == ',' }
        return if (separator < 0) kept else kept.take(separator + 1) + kept.drop(separator + 1).filter { it.isDigit() }
    }

    fun weightText(kg: Double?, unit: String): String = kg?.let { format(BodyUnits.displayWeight(it, unit)) }.orEmpty()

    /** The kg to store, or null when the box is empty or not a number. */
    fun weightKg(text: String, unit: String, previousKg: Double?): Double? =
        parse(text)?.let { BodyUnits.weightKgFromDisplay(it, unit, previousKg) }

    fun cmText(cm: Double?): String = cm?.roundToInt()?.toString().orEmpty()

    fun heightCmFromCm(text: String, previousCm: Double?): Double? =
        parse(text)?.roundToInt()?.let { BodyUnits.heightCmFromWholeCm(it, previousCm) }

    fun feetText(cm: Double?): String = cm?.let { BodyUnits.feetInches(it).feet.toString() }.orEmpty()

    fun inchesText(cm: Double?): String = cm?.let { BodyUnits.feetInches(it).inches.toString() }.orEmpty()

    /** Feet are needed; empty inches count as 0. */
    fun heightCmFromFeetInches(feet: String, inches: String, previousCm: Double?): Double? {
        val ft = feet.toIntOrNull()
        val inch = if (inches.isBlank()) 0 else inches.toIntOrNull()
        return if (ft == null ||
            inch == null
        ) {
            null
        } else {
            BodyUnits.heightCmFromFeetInches(FeetInches(ft, inch), previousCm)
        }
    }
}
