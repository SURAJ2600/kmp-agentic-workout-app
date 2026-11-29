// What the body-stat boxes send to the store: typed text → kg / cm / age (the unit maths is shared BodyUnits, tested
// in :shared), and stored values → the text shown, without drift or a trailing ".0".
package app.yeahbuddy.android.ui.onboarding

import app.yeahbuddy.model.account.Units
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class BodyStatsInputTest {

    @Test
    fun given_numbers_when_formatted_then_noTrailingZero() {
        assertEquals("78", BodyStatsInput.format(78.0))
        assertEquals("78.5", BodyStatsInput.format(78.5))
    }

    @Test
    fun given_typedText_when_cleaned_then_digitsAndOneSeparatorOnly() {
        assertEquals("78.53", BodyStatsInput.clean(decimal = true, text = "78.5.3")) // a second separator is dropped
        assertEquals("78,5", BodyStatsInput.clean(decimal = true, text = "78,5kg"))
        assertEquals("123456", BodyStatsInput.clean(decimal = true, text = "1234567"))
        assertEquals("29", BodyStatsInput.clean("2.9")) // whole numbers: no separator
    }

    @Test
    fun given_commaOrPoint_when_parsed_then_sameNumber_emptyIsNull() {
        assertEquals(78.5, BodyStatsInput.parse("78,5"))
        assertEquals(78.5, BodyStatsInput.parse(" 78.5 "))
        assertNull(BodyStatsInput.parse(""))
        assertNull(BodyStatsInput.parse("."))
    }

    @Test
    fun given_pounds_when_typed_then_storedInKg() {
        assertEquals(78.02, BodyStatsInput.weightKg("172", Units.LB, previousKg = null))
        assertEquals(78.0, BodyStatsInput.weightKg("78", Units.KG, previousKg = null))
        assertNull(BodyStatsInput.weightKg("", Units.KG, previousKg = 78.0))
    }

    @Test
    fun given_storedKg_when_shownInPounds_andUntouched_then_noDrift() {
        val text = BodyStatsInput.weightText(78.0, Units.LB)
        assertEquals("172", text)
        assertEquals(78.0, BodyStatsInput.weightKg(text, Units.LB, previousKg = 78.0)) // not 78.02
    }

    @Test
    fun given_feetAndInches_when_typed_then_cm_andEmptyInchesCountAsZero() {
        assertEquals(180.3, BodyStatsInput.heightCmFromFeetInches("5", "11", previousCm = null))
        assertEquals(152.4, BodyStatsInput.heightCmFromFeetInches("5", "", previousCm = null))
        assertNull(BodyStatsInput.heightCmFromFeetInches("", "11", previousCm = null))
    }

    @Test
    fun given_storedCm_when_shownAsFeetInches_andUntouched_then_noDrift() {
        assertEquals("5", BodyStatsInput.feetText(180.0))
        assertEquals("11", BodyStatsInput.inchesText(180.0))
        assertEquals(180.0, BodyStatsInput.heightCmFromFeetInches("5", "11", previousCm = 180.0))
        assertEquals(180.0, BodyStatsInput.heightCmFromCm("180", previousCm = 180.0))
    }
}
