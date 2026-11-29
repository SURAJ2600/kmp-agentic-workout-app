// Body-stat units on s-body-stats and s-account. The server always stores kg and cm; lb and feet-inches are only
// how a user sees and enters them. Every "from display" function keeps the stored value when the user didn't change
// what they see, so opening a field or switching units back and forth never drifts (180 cm stays 180, not 180.3).
package app.yeahbuddy.profile

import app.yeahbuddy.model.account.Units
import app.yeahbuddy.units.WeightUnit
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/** A height in feet and inches, as an imperial user enters it (5′11″ = FeetInches(5, 11)). */
data class FeetInches(val feet: Int, val inches: Int)

object BodyUnits {
    const val CM_PER_INCH = 2.54
    private const val INCHES_PER_FOOT = 12

    /** [kg] in the user's [units], rounded to 0.1 for display. */
    fun displayWeight(kg: Double, units: String): Double = roundTo(
        if (units ==
            Units.LB
        ) {
            kg / WeightUnit.KG_PER_LB
        } else {
            kg
        },
        1,
    )

    /**
     * The kg to store for a weight the user sees as [value] in [units]. If [value] is what [previousKg] already
     * shows, [previousKg] is kept as it is, so opening and closing the field (or switching units) never drifts.
     */
    fun weightKgFromDisplay(value: Double, units: String, previousKg: Double?): Double {
        if (previousKg != null && displayWeight(previousKg, units) == value) return previousKg
        return roundTo(if (units == Units.LB) value * WeightUnit.KG_PER_LB else value, 2)
    }

    /** [cm] as the nearest whole feet and inches: 180 cm -> 5′11″. */
    fun feetInches(cm: Double): FeetInches {
        val totalInches = (cm / CM_PER_INCH).roundToInt()
        return FeetInches(totalInches / INCHES_PER_FOOT, totalInches % INCHES_PER_FOOT)
    }

    /** The cm to store for [value]; keeps [previousCm] when it already shows as [value] (no drift). */
    fun heightCmFromFeetInches(value: FeetInches, previousCm: Double?): Double {
        if (previousCm != null && feetInches(previousCm) == value) return previousCm
        return roundTo((value.feet * INCHES_PER_FOOT + value.inches) * CM_PER_INCH, 1)
    }

    /** The cm to store for a whole-cm entry [cm]; keeps [previousCm] when it already rounds to [cm]. */
    fun heightCmFromWholeCm(cm: Int, previousCm: Double?): Double =
        if (previousCm != null && previousCm.roundToInt() == cm) previousCm else cm.toDouble()

    private fun roundTo(value: Double, decimals: Int): Double {
        val factor = 10.0.pow(decimals)
        return (value * factor).roundToLong() / factor
    }
}
