// The checked-in generated files must be exactly what the generator makes from docs/design/tokens.json today.
// If this fails, run ./gradlew :tools:design-tokens:generate and commit the result.
package app.yeahbuddy.tools.tokens

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class GoldenTest {

    private val repoRoot = File(System.getProperty("yb.repoRoot") ?: error("yb.repoRoot not set by Gradle"))

    @Test
    fun given_tokensJson_when_generated_then_equalsCheckedInFiles() {
        val outputs = Generator.generate(File(repoRoot, Generator.TOKENS_PATH).readText())

        assertTrue(outputs.size > 3, "expected Kotlin, Swift, CSS and colour sets, got ${outputs.keys}")
        outputs.forEach { (path, content) ->
            assertEquals(content, File(repoRoot, path).readText(), "stale generated file: $path")
        }
        assertEquals(emptyList(), Generator.staleFiles(repoRoot, outputs.keys), "colour sets with no token")
    }

    @Test
    fun given_realTokens_when_generated_then_kotlinHasRenamedSpacingAndBothThemes() {
        val kotlin = Generator.generate(File(repoRoot, Generator.TOKENS_PATH).readText())
            .getValue(Generator.KOTLIN_PATH)

        assertTrue("val xl2: Dp = 24.dp" in kotlin)
        assertTrue("val darkColors: YbColorScheme" in kotlin && "val lightColors: YbColorScheme" in kotlin)
        assertTrue("accent = ComposeColor(0xFFFF8A2A)" in kotlin)
    }

    @Test
    fun given_realTokens_when_generated_then_swiftHasEveryThemedColourIncludingSplitHues() {
        val outputs = Generator.generate(File(repoRoot, Generator.TOKENS_PATH).readText())
        val swift = outputs.getValue(Generator.SWIFT_PATH)
        val colorSets = outputs.keys.filter { it.endsWith(".colorset/Contents.json") }

        assertTrue("struct YBColors: Sendable {" in swift)
        assertTrue("let splitPush = Color(\"YBSplitPush\")" in swift)
        assertEquals(colorSets.size, Regex("""let \w+ = Color\("YB\w+"\)""").findAll(swift).count())
    }
}
