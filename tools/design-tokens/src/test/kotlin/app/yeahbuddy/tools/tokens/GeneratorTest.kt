// A colour removed from tokens.json must not leave its old colour set behind in the asset catalog.
package app.yeahbuddy.tools.tokens

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals

class GeneratorTest {

    @Test
    fun given_colourSetWithNoToken_when_staleFiles_then_listed_andGeneratedOnesNot() {
        val root = Files.createTempDirectory("tokens").toFile()
        val kept = "${Generator.CATALOG_PATH}/YBText.colorset/Contents.json"
        val old = "${Generator.CATALOG_PATH}/YBOld.colorset/Contents.json"
        listOf(kept, old).forEach { root.resolve(it).apply { parentFile.mkdirs() }.writeText("{}") }

        val stale = Generator.staleFiles(root, generated = setOf(kept))

        assertEquals(listOf(old), stale)
        root.deleteRecursively()
    }
}
