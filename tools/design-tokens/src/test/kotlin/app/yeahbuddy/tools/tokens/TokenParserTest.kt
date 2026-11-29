// Parsing docs/design/tokens.json: references, value formats, names, and failing loudly on anything unknown.
package app.yeahbuddy.tools.tokens

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class TokenParserTest {

    private fun parse(json: String) = TokenParser.parse(json)

    private fun TokenSet.value(vararg path: String) = tokens.single { it.path == path.toList() }.value

    @Test
    fun given_reference_when_parsed_then_resolvedToTheReferencedValue() {
        val set = parse(
            """
            {"color": {"dark": {"surface": {"${'$'}type": "color", "${'$'}value": "#14213A"}}},
             "elevation": {"level1": {"${'$'}type": "color", "${'$'}value": "{color.dark.surface}"}}}
            """,
        )

        assertEquals(TokenValue.Color(0xFF14213AL), set.value("elevation", "level1"))
    }

    @Test
    fun given_referenceInsideTypography_when_parsed_then_fontFamilyResolved() {
        val set = parse(
            """
            {"font": {"display": {"${'$'}type": "fontFamily", "${'$'}value": ["Archivo", "sans-serif"]}},
             "type": {"titleL": {"${'$'}type": "typography", "${'$'}value": {"fontFamily": "{font.display}",
               "fontSize": 22, "lineHeight": 28, "fontWeight": 600, "width": 100, "letterSpacing": "0"}}}}
            """,
        )

        val type = set.value("type", "titleL") as TokenValue.Typography
        assertEquals(listOf("Archivo", "sans-serif"), type.fontFamily)
        assertEquals(100, type.width)
        assertEquals(false, type.tabularNumerals)
    }

    @Test
    fun given_missingReference_when_parsed_then_failsNamingTheToken() {
        val error = assertFailsWith<TokenException> {
            parse("""{"a": {"${'$'}type": "color", "${'$'}value": "{nope.gone}"}}""")
        }

        assertTrue("a" in error.message.orEmpty() && "nope.gone" in error.message.orEmpty(), error.message)
    }

    @Test
    fun given_referenceCycle_when_parsed_then_fails() {
        assertFailsWith<TokenException> {
            parse(
                """
                {"a": {"${'$'}type": "color", "${'$'}value": "{b}"},
                 "b": {"${'$'}type": "color", "${'$'}value": "{a}"}}
                """,
            )
        }
    }

    @Test
    fun given_unknownType_when_parsed_then_fails() {
        val error = assertFailsWith<TokenException> {
            parse("""{"x": {"${'$'}type": "gradient", "${'$'}value": "red"}}""")
        }

        assertTrue("gradient" in error.message.orEmpty(), error.message)
    }

    @Test
    fun given_hexWithAlpha_when_parsed_then_argbHasAlphaFirst() {
        val set = parse("""{"scrim": {"${'$'}type": "color", "${'$'}value": "#050A12B3"}}""")

        assertEquals(TokenValue.Color(0xB3050A12L), set.value("scrim"))
    }

    @Test
    fun given_badHex_when_parsed_then_fails() {
        assertFailsWith<TokenException> { parse("""{"c": {"${'$'}type": "color", "${'$'}value": "#12345"}}""") }
    }

    @Test
    fun given_emTrackingAndTnum_when_parsed_then_readAsNumbers() {
        val set = parse(
            """
            {"n": {"${'$'}type": "typography", "${'$'}value": {"fontFamily": ["Archivo"], "fontSize": 64,
              "lineHeight": 64, "fontWeight": 700, "width": 75, "letterSpacing": "-0.02em", "fontFeature": "tnum"}}}
            """,
        )

        val type = set.value("n") as TokenValue.Typography
        assertEquals(-0.02, type.letterSpacingEm)
        assertEquals(true, type.tabularNumerals)
    }

    @Test
    fun given_durationAndBezier_when_parsed_then_millisAndFourPoints() {
        val set = parse(
            """
            {"fast": {"${'$'}type": "duration", "${'$'}value": "150ms"},
             "ease": {"${'$'}type": "cubicBezier", "${'$'}value": [0.16, 1, 0.3, 1]}}
            """,
        )

        assertEquals(TokenValue.Duration(150), set.value("fast"))
        assertEquals(TokenValue.CubicBezier(0.16, 1.0, 0.3, 1.0), set.value("ease"))
    }

    @Test
    fun given_descriptions_when_parsed_then_keptForTokensAndGroups() {
        val set = parse(
            """
            {"space": {"${'$'}description": "4-pt grid.", "xs": {"${'$'}type": "dimension", "${'$'}value": 4,
              "${'$'}description": "Hairline gaps."}}}
            """,
        )

        assertEquals("4-pt grid.", set.groupDescriptions[listOf("space")])
        assertEquals("Hairline gaps.", set.tokens.single().description)
    }
}
