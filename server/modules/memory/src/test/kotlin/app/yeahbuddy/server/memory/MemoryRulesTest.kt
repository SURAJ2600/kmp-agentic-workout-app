// Memory text cleaning, write validation and the text-free fingerprint/topic.
package app.yeahbuddy.server.memory

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull

class MemoryRulesTest {

    @Test
    fun cleanText_flattensTrimsAndCaps() {
        assertEquals("Left knee sore", MemoryRules.cleanText("  Left\nknee \t  sore  "))
        assertNull(MemoryRules.cleanText(" \n "))
        val capped = MemoryRules.cleanText("x".repeat(301))!!
        assertEquals(300, capped.length)
        assertEquals('…', capped.last())
        assertEquals("a<b>", MemoryRules.cleanText("a<b>")) // stored flat, not escaped
    }

    @Test
    fun invalidField_namesTheFirstBadField() {
        assertNull(MemoryRules.invalidField("ok", "goal", 30))
        assertNull(MemoryRules.invalidField(null, null, null))
        assertEquals("text", MemoryRules.invalidField(" ", "goal", null))
        assertEquals("category", MemoryRules.invalidField("ok", "mood", null))
        assertEquals("expiresInDays", MemoryRules.invalidField("ok", "goal", 0))
        assertEquals("expiresInDays", MemoryRules.invalidField("ok", "goal", 31))
    }

    @Test
    fun severity_onlyForInjuries() {
        assertEquals("high", MemoryRules.severityFor("injury", "high"))
        assertNull(MemoryRules.severityFor("injury", "extreme"))
        assertNull(MemoryRules.severityFor("goal", "high"))
    }

    @Test
    fun fingerprint_ignoresCaseAndPunctuation_butNotTheUser() {
        val a = Fingerprint.of("u1", "Left knee, injured!")
        assertEquals(a, Fingerprint.of("u1", "  left KNEE injured "))
        assertNotEquals(a, Fingerprint.of("u2", "Left knee, injured!"))
        assertEquals(64, a.length)
        assertEquals("injury:knee,left", Fingerprint.topic("injury", listOf("left", "knee")))
    }
}
