package app.yeahbuddy.profile

import app.yeahbuddy.model.account.Units
import kotlin.test.Test
import kotlin.test.assertEquals

class BodyUnitsTest {

    @Test
    fun given_weight_when_shownInEachUnit_then_roundedToOneDecimal() {
        assertEquals(172.0, BodyUnits.displayWeight(78.0, Units.LB))
        assertEquals(78.0, BodyUnits.displayWeight(78.0, Units.KG))
        assertEquals(82.3, BodyUnits.displayWeight(82.25, Units.KG)) // half rounds up
    }

    @Test
    fun given_untouchedWeight_when_readBackFromTheDisplay_then_theStoredKgDoesNotDrift() {
        val shown = BodyUnits.displayWeight(78.0, Units.LB) // 172.0 lb

        assertEquals(78.0, BodyUnits.weightKgFromDisplay(shown, Units.LB, previousKg = 78.0))
        // A changed value is converted and rounded to the column's 2 decimals.
        assertEquals(78.47, BodyUnits.weightKgFromDisplay(173.0, Units.LB, previousKg = 78.0))
        assertEquals(78.02, BodyUnits.weightKgFromDisplay(shown, Units.LB, previousKg = null))
        assertEquals(80.5, BodyUnits.weightKgFromDisplay(80.5, Units.KG, previousKg = 78.0))
    }

    @Test
    fun given_180cm_when_shownInFeetAndInches_then_5ft11_andUntouchedItStays180() {
        val shown = BodyUnits.feetInches(180.0)

        assertEquals(FeetInches(5, 11), shown)
        assertEquals(180.0, BodyUnits.heightCmFromFeetInches(shown, previousCm = 180.0))
        assertEquals(180.3, BodyUnits.heightCmFromFeetInches(shown, previousCm = null)) // 71 in = 180.34
        assertEquals(182.9, BodyUnits.heightCmFromFeetInches(FeetInches(6, 0), previousCm = 180.0))
        assertEquals(FeetInches(6, 0), BodyUnits.feetInches(182.9)) // 72.0 in, not 5'12"
    }

    @Test
    fun given_wholeCmEntry_when_untouched_then_theStoredDecimalIsKept() {
        assertEquals(180.5, BodyUnits.heightCmFromWholeCm(181, previousCm = 180.5))
        assertEquals(182.0, BodyUnits.heightCmFromWholeCm(182, previousCm = 180.5))
        assertEquals(175.0, BodyUnits.heightCmFromWholeCm(175, previousCm = null))
    }
}
