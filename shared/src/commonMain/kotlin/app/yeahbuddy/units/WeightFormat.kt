// Turns stored kg into the text both apps show ("77.5", "77.5 kg", "77.5 × 8", "2,160 kg"), so Android and iOS never
// disagree. No trailing zeros ("80", not "80.0"). Plain digits and "." on purpose: numbers in a gym app read the
// same everywhere, and commonMain has no String.format.
package app.yeahbuddy.units

import kotlin.math.abs
import kotlin.math.round

object WeightFormat {
    private const val WEIGHT_DECIMALS = 2
    private const val GROUP_SIZE = 3
    private const val DECIMAL_BASE = 10

    /** "77.5" / "140": the weight in [unit], without the unit (stepper value). */
    fun number(kg: Double, unit: WeightUnit): String = decimal(unit.fromKg(kg), WEIGHT_DECIMALS)

    /** "77.5 kg" / "140 lb". */
    fun withUnit(kg: Double, unit: WeightUnit): String = "${number(kg, unit)} ${unit.symbol}"

    /** "77.5 × 8": one set, as in "Last time" and set rows. */
    fun set(kg: Double, reps: Int, unit: WeightUnit): String = "${number(kg, unit)} × $reps"

    /** "2,160 kg": total volume, whole units with thousands separators. */
    fun volume(kg: Double, unit: WeightUnit): String = "${volumeNumber(kg, unit)} ${unit.symbol}"

    /** "2,160": the volume without its unit (a numeral cell; the unit goes underneath). */
    fun volumeNumber(kg: Double, unit: WeightUnit): String = decimal(unit.fromKg(kg), 0, grouped = true)

    internal fun decimal(value: Double, maxDecimals: Int, grouped: Boolean = false): String {
        var scale = 1L
        repeat(maxDecimals) { scale *= DECIMAL_BASE }
        val scaled = round(abs(value) * scale).toLong()
        val whole = (scaled / scale).toString()
        val fraction = if (maxDecimals == 0) "" else (scaled % scale).toString().padStart(maxDecimals, '0').trimEnd('0')
        val sign = if (value < 0 && scaled != 0L) "-" else ""
        val wholeText = if (grouped) whole.reversed().chunked(GROUP_SIZE).joinToString(",").reversed() else whole
        return sign + wholeText + if (fraction.isEmpty()) "" else ".$fraction"
    }
}
