// Token names → identifiers. Code can't start a name with a digit, so "2xl" becomes "xl2" (Kotlin and Swift);
// CSS custom properties keep the original spelling in kebab-case ("--yb-space-2xl").
package app.yeahbuddy.tools.tokens

object Names {
    private val leadingDigits = Regex("^(\\d+)(.*)$")

    fun code(name: String): String =
        leadingDigits.matchEntire(name)?.destructured?.let { (digits, rest) -> rest + digits } ?: name

    /** "numeralXL" → "numeral-xl", "surfaceRaised" → "surface-raised". */
    fun css(name: String): String = name.replace(Regex("([a-z0-9])([A-Z])"), "$1-$2").lowercase()

    /** "split", "push" → "SplitPush". */
    fun pascal(vararg parts: String): String = pascal(parts.asList())

    /** "split", "push" → "splitPush". */
    fun camel(parts: List<String>): String = pascal(parts).replaceFirstChar(Char::lowercase)

    private fun pascal(parts: List<String>) = parts.joinToString("") { code(it).replaceFirstChar(Char::uppercase) }
}
