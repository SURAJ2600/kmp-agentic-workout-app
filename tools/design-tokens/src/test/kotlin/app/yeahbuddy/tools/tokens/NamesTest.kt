// Token names become code identifiers: Kotlin/Swift can't start a name with a digit, CSS uses kebab-case.
package app.yeahbuddy.tools.tokens

import kotlin.test.Test
import kotlin.test.assertEquals

class NamesTest {

    @Test
    fun given_leadingDigit_when_codeName_then_digitsMoveToTheEnd() {
        assertEquals("xl2", Names.code("2xl"))
        assertEquals("xl6", Names.code("6xl"))
        assertEquals("md", Names.code("md"))
    }

    @Test
    fun given_camelCase_when_cssName_then_kebabCase_andDigitsKept() {
        assertEquals("numeral-xl", Names.css("numeralXL"))
        assertEquals("surface-raised", Names.css("surfaceRaised"))
        assertEquals("2xl", Names.css("2xl"))
    }

    @Test
    fun given_path_when_pascalCase_then_eachSegmentCapitalised() {
        assertEquals("WindowClass", Names.pascal("windowClass"))
        assertEquals("SplitPush", Names.pascal("split", "push"))
    }
}
