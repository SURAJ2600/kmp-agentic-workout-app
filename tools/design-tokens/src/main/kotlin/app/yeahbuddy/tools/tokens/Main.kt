// Command line: `generate <repoRoot>` writes the files; `check <repoRoot>` only compares and exits 1 when
// anything is stale (CI uses it so nobody forgets to regenerate after editing tokens.json).
package app.yeahbuddy.tools.tokens

import java.io.File
import kotlin.system.exitProcess

fun main(args: Array<String>) {
    val (mode, root) = args.takeIf { it.size == 2 } ?: usage()
    val repoRoot = File(root)
    val outputs = Generator.generate(File(repoRoot, Generator.TOKENS_PATH).readText())
    val stale = Generator.staleFiles(repoRoot, outputs.keys)
    when (mode) {
        "generate" -> {
            outputs.forEach { (path, content) ->
                File(repoRoot, path).apply { parentFile.mkdirs() }.writeText(content)
            }
            stale.forEach { File(repoRoot, it).delete() }
            stale.map { File(repoRoot, it).parentFile }.filter { it.list()?.isEmpty() == true }.forEach(File::delete)
            println("Design tokens: wrote ${outputs.size} files, removed ${stale.size}.")
        }

        "check" -> {
            val changed = outputs.filter { (path, content) ->
                File(repoRoot, path).let {
                    !it.isFile ||
                        it.readText() != content
                }
            }
            if (changed.isNotEmpty() || stale.isNotEmpty()) {
                System.err.println("Design tokens are out of date (run ./gradlew :tools:design-tokens:generate):")
                (changed.keys + stale).forEach { System.err.println("  $it") }
                exitProcess(1)
            }
            println("Design tokens: all ${outputs.size} generated files are up to date.")
        }

        else -> usage()
    }
}

private fun usage(): Nothing {
    System.err.println("usage: (generate|check) <repoRoot>")
    exitProcess(2)
}
