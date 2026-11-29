// Turns tokens.json into every generated file (path relative to the repo root → content), and finds colour sets
// left over from tokens that were removed. Pure functions: Main does the reading and writing.
package app.yeahbuddy.tools.tokens

import java.io.File

object Generator {
    const val TOKENS_PATH = "docs/design/tokens.json"
    const val KOTLIN_PATH = "androidApp/src/main/kotlin/app/yeahbuddy/android/ui/theme/generated/YbTokens.kt"
    const val SWIFT_PATH = "iosApp/iosApp/DesignSystem/Tokens.generated.swift"
    const val CATALOG_PATH = "iosApp/iosApp/DesignSystem/Colors.xcassets"
    const val CSS_PATH = "web/assets/tokens.css"

    fun generate(tokensJson: String): Map<String, String> {
        val set = TokenParser.parse(tokensJson)
        val tokens = Themes.split(set)
        return buildMap {
            put(KOTLIN_PATH, KotlinEmitter.emit(tokens, set.groupDescriptions))
            put(SWIFT_PATH, SwiftEmitter.emit(tokens, set.groupDescriptions))
            put("$CATALOG_PATH/Contents.json", SwiftEmitter.CATALOG_CONTENTS)
            tokens.colors.forEach { color ->
                put(
                    "$CATALOG_PATH/${SwiftEmitter.colorSetName(color)}.colorset/Contents.json",
                    SwiftEmitter.colorSet(color),
                )
            }
            put(CSS_PATH, CssEmitter.emit(tokens))
        }
    }

    /** Colour sets in the catalog that the current tokens no longer produce. */
    fun staleFiles(repoRoot: File, generated: Set<String>): List<String> = File(repoRoot, CATALOG_PATH).walkTopDown()
        .filter { it.isFile }
        .map { it.relativeTo(repoRoot).invariantSeparatorsPath }
        .filter { it !in generated }
        .sorted()
        .toList()
}
