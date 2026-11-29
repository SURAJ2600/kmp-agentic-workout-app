// The unit the user sees weights in. The database always stores kg (2 decimals); conversion happens only here, so
// "140 lb" typed today shows as "140 lb" tomorrow (140 lb → 63.50 kg → 139.99… lb → rounded back to 140).
package app.yeahbuddy.units

import kotlin.math.round

enum class WeightUnit(
    /** How far one tap on the weight stepper moves (and the plate step a deload rounds down to). */
    val step: Double,
    /** Default progression for upper-body exercises, in this unit. */
    val upperIncrement: Double,
    /** Default progression for lower-body exercises, in this unit. */
    val lowerIncrement: Double,
    /** Decimals shown and used for maths: enough to hide the 2-decimal kg storage error. */
    private val decimals: Int,
    val symbol: String,
) {
    KG(step = 2.5, upperIncrement = 2.5, lowerIncrement = 5.0, decimals = 2, symbol = "kg"),
    LB(step = 5.0, upperIncrement = 5.0, lowerIncrement = 10.0, decimals = 1, symbol = "lb"),
    ;

    /** A stored kg value in this unit, rounded to what the user sees. */
    fun fromKg(kg: Double): Double = roundTo(if (this == KG) kg else kg / KG_PER_LB, decimals)

    /** A value in this unit as stored kg (2 decimals). */
    fun toKg(value: Double): Double = roundTo(if (this == KG) value else value * KG_PER_LB, KG_DECIMALS)

    companion object {
        const val KG_PER_LB = 0.45359237 // exact, by definition
        private const val KG_DECIMALS = 2
        private const val DECIMAL_BASE = 10

        internal fun roundTo(value: Double, decimals: Int): Double {
            var scale = 1.0
            repeat(decimals) { scale *= DECIMAL_BASE }
            return round(value * scale) / scale
        }
    }
}
