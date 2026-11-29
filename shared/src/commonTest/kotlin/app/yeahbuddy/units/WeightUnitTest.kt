// Unit tests for the units seam: kg ↔ lb conversion, display text, and the M05 default sources.
package app.yeahbuddy.units

import kotlin.test.Test
import kotlin.test.assertEquals

class WeightUnitTest {

    @Test
    fun given_everyPlateLoadedPoundValue_when_storedAndReadBack_then_identical() {
        for (lb in 5..1000 step 5) {
            val stored = WeightUnit.LB.toKg(lb.toDouble())

            assertEquals(lb.toDouble(), WeightUnit.LB.fromKg(stored), "$lb lb came back different")
        }
    }

    @Test
    fun given_kg_when_converted_then_roundedToTwoDecimals() {
        assertEquals(61.25, WeightUnit.KG.toKg(61.249))
        assertEquals(61.25, WeightUnit.KG.fromKg(61.25))
    }

    @Test
    fun given_stored140lb_when_formatted_then_shownAs140() {
        val stored = WeightUnit.LB.toKg(140.0)

        assertEquals(63.5, stored)
        assertEquals("140", WeightFormat.number(stored, WeightUnit.LB))
        assertEquals("140 lb", WeightFormat.withUnit(stored, WeightUnit.LB))
    }

    @Test
    fun given_kgValues_when_formatted_then_noTrailingZeros() {
        assertEquals("80", WeightFormat.number(80.0, WeightUnit.KG))
        assertEquals("77.5", WeightFormat.number(77.5, WeightUnit.KG))
        assertEquals("61.25", WeightFormat.number(61.25, WeightUnit.KG))
        assertEquals("0", WeightFormat.number(0.0, WeightUnit.KG))
        assertEquals("77.5 kg", WeightFormat.withUnit(77.5, WeightUnit.KG))
    }

    @Test
    fun given_set_when_formatted_then_weightTimesReps() {
        assertEquals("77.5 × 8", WeightFormat.set(77.5, 8, WeightUnit.KG))
        assertEquals("145 × 8", WeightFormat.set(65.77, 8, WeightUnit.LB))
    }

    @Test
    fun given_volume_when_formatted_then_wholeUnitsWithThousandsSeparators() {
        assertEquals("2,160 kg", WeightFormat.volume(2160.0, WeightUnit.KG))
        assertEquals("999 kg", WeightFormat.volume(999.4, WeightUnit.KG))
        assertEquals("1,234,568 kg", WeightFormat.volume(1_234_567.6, WeightUnit.KG))
        assertEquals("0 kg", WeightFormat.volume(0.0, WeightUnit.KG))
    }

    @Test
    fun given_negativeValue_when_formattedAsDecimal_then_signKept_butNotForZero() {
        assertEquals("-2.5", WeightFormat.decimal(-2.5, 2))
        assertEquals("0", WeightFormat.decimal(-0.001, 2))
    }
}
