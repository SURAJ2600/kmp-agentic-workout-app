// Pulls the theme-aware colours out of the token set. A colour lives under a "dark" and a "light" key
// (color.dark.text / color.light.text, or color.split.push.dark / .light); both halves become ONE named
// colour ("text", "splitPush") with a value per appearance. Everything else stays a plain token.
package app.yeahbuddy.tools.tokens

data class ThemedColor(val name: String, val dark: Long, val light: Long, val description: String?)

data class ThemedTokens(val colors: List<ThemedColor>, val plain: List<Token>)

object Themes {
    private val themeKeys = setOf("dark", "light")

    fun split(set: TokenSet): ThemedTokens {
        val (themed, plain) = set.tokens.partition { token ->
            token.path.first() == "color" && token.value is TokenValue.Color && token.path.any { it in themeKeys }
        }
        val byName = themed.groupBy { token -> Names.camel(token.path.drop(1).filter { it !in themeKeys }) }
        val colors = byName.map { (name, halves) ->
            fun half(theme: String) = halves.singleOrNull { theme in it.path }
                ?: throw TokenException("Colour $name needs exactly one dark and one light value")
            val dark = half("dark")
            // A split hue's description sits on its group (color.split.push), not on the dark/light halves.
            val parent = dark.path.dropLast(1)
            ThemedColor(
                name = name,
                dark = (dark.value as TokenValue.Color).argb,
                light = (half("light").value as TokenValue.Color).argb,
                description = halves.firstNotNullOfOrNull { it.description }
                    ?: set.groupDescriptions[parent]?.takeIf { parent.last() !in themeKeys },
            )
        }
        return ThemedTokens(colors, plain)
    }
}
