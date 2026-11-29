// Colours under color.dark / color.light (and split.<hue>.dark / .light) become one theme-aware colour each.
package app.yeahbuddy.tools.tokens

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class ThemesTest {

    @Test
    fun given_darkAndLightColors_when_split_then_pairedByName_andOtherTokensStayPlain() {
        val set = TokenParser.parse(
            """
            {"color": {
              "dark": {"text": {"${'$'}type": "color", "${'$'}value": "#EEF2F7"}},
              "light": {"text": {"${'$'}type": "color", "${'$'}value": "#0D1726"}},
              "split": {"push": {"dark": {"${'$'}type": "color", "${'$'}value": "#6CBBF2"},
                                 "light": {"${'$'}type": "color", "${'$'}value": "#1A69AA"}},
                        "tintAlpha": {"${'$'}type": "number", "${'$'}value": 0.16}}},
             "space": {"xs": {"${'$'}type": "dimension", "${'$'}value": 4}}}
            """,
        )

        val themed = Themes.split(set)

        assertEquals(
            listOf(
                ThemedColor("text", dark = 0xFFEEF2F7L, light = 0xFF0D1726L, description = null),
                ThemedColor("splitPush", dark = 0xFF6CBBF2L, light = 0xFF1A69AAL, description = null),
            ),
            themed.colors,
        )
        assertEquals(listOf(listOf("color", "split", "tintAlpha"), listOf("space", "xs")), themed.plain.map { it.path })
    }

    @Test
    fun given_colorOnlyInDark_when_split_then_fails() {
        val set = TokenParser.parse("""{"color": {"dark": {"x": {"${'$'}type": "color", "${'$'}value": "#000000"}}}}""")

        assertFailsWith<TokenException> { Themes.split(set) }
    }
}
