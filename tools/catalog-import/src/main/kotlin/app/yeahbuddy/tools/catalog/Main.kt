// Command line: ./gradlew :tools:catalog-import:run --args="<command> [options]" (relative paths = repo root).
//   import --source <free-exercise-db checkout> [--media-dir infra/local/media] [--update]
//   publish-initial [--featured tools/catalog-import/featured.txt]          (APP_ENV local or dev only)
//   export-snapshot [--out shared/catalog/catalog-snapshot.json] [--media-base-url http://localhost:8080/media/]
//   suggest-featured --source <free-exercise-db checkout> [--out tools/catalog-import/featured.txt]
// Database: DB_URL (default the local Docker Postgres). Writes run as CATALOG_DB_USER / CATALOG_DB_PASSWORD
// (default app_admin, like the admin service); pending migrations first run as FLYWAY_USER / FLYWAY_PASSWORD.
package app.yeahbuddy.tools.catalog

import app.yeahbuddy.server.catalog.CatalogRepository
import app.yeahbuddy.server.catalog.LocalDiskMediaStore
import app.yeahbuddy.server.core.auth.DeployEnv
import app.yeahbuddy.server.core.db.Database
import app.yeahbuddy.server.core.db.DbConfig
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import java.nio.file.Path
import java.time.OffsetDateTime
import java.time.ZoneOffset
import kotlin.system.exitProcess

private const val USAGE = """Usage: catalog-import <command> [options]
  import --source <dir> [--media-dir infra/local/media] [--update]
  publish-initial [--featured tools/catalog-import/featured.txt]
  export-snapshot [--out shared/catalog/catalog-snapshot.json] [--media-base-url http://localhost:8080/media/]
  suggest-featured --source <dir> [--out tools/catalog-import/featured.txt]"""

fun main(args: Array<String>) {
    val command = args.firstOrNull()
    val options = Options.parse(args.drop(1))
    when (command) {
        "import" -> withDb { importCommand(it, options) }
        "publish-initial" -> withDb { publishInitialCommand(it, options) }
        "export-snapshot" -> withDb { exportCommand(it, options) }
        "suggest-featured" -> suggestFeaturedCommand(options)
        else -> fail(USAGE)
    }
}

private fun importCommand(db: Database, options: Options) = runBlocking {
    val source = Path.of(options.required("source"))
    val media = LocalDiskMediaStore(Path.of(options["media-dir"] ?: "infra/local/media"))
    val result = CatalogImporter(db.exposed, media).import(source, now(), update = options.flag("update"))
    println(
        "Imported: ${result.created} new drafts, ${result.updatedDrafts} drafts updated, " +
            "${result.pendingForPublished} published rows got pending edits, ${result.unchanged} unchanged; " +
            "${result.imagesCopied} images copied.",
    )
    if (result.imagesMissing.isNotEmpty()) println("Missing in the dataset: ${result.imagesMissing.joinToString()}")
}

private fun publishInitialCommand(db: Database, options: Options) = runBlocking {
    val env = DeployEnv.parse(System.getenv("APP_ENV"))
    if (env != DeployEnv.LOCAL && env != DeployEnv.DEV) {
        fail("publish-initial is for local/dev only (APP_ENV is ${env?.name?.lowercase() ?: "not set"}).")
    }
    val featured = Featured.read(Path.of(options["featured"] ?: "tools/catalog-import/featured.txt"))
    val result = publishInitial(db.exposed, featured, now())
    println(
        result?.let { "Published catalog version ${it.version}: ${it.exercises} exercises, ${it.programs} programs." }
            ?: "Nothing to publish: there are no drafts.",
    )
}

private fun exportCommand(db: Database, options: Options) = runBlocking {
    val out = Path.of(options["out"] ?: "shared/catalog/catalog-snapshot.json")
    val repository = CatalogRepository(db.exposed, options["media-base-url"] ?: "http://localhost:8080/media/")
    val delta = Snapshot.export(repository, out)
    val featured = delta.exercises.count { it.featured }
    println(
        "Wrote $out: catalog version ${delta.version}, ${delta.exercises.size} exercises ($featured featured), " +
            "${delta.programs.size} programs, ${Files.size(out)} bytes.",
    )
}

private fun suggestFeaturedCommand(options: Options) {
    val source = Path.of(options.required("source"))
    val records = SourceExercise.parseAll(Files.readString(source.resolve("dist/exercises.json")))
    val slugs = Featured.suggest(records)
    val out = Path.of(options["out"] ?: "tools/catalog-import/featured.txt")
    Files.writeString(out, Featured.render(slugs, datasetCommit(source)))
    println("Wrote $out: ${slugs.size} featured exercises.")
}

/** The dataset checkout's commit, for the featured.txt header (README pins the same one). */
private fun datasetCommit(source: Path): String = runCatching {
    val process = ProcessBuilder("git", "-C", source.toString(), "rev-parse", "HEAD").start()
    process.inputStream.bufferedReader().readText().trim().takeIf { process.waitFor() == 0 }
}.getOrNull() ?: "(unknown commit)"

private fun withDb(block: (Database) -> Unit) {
    val env = System.getenv()
    val url = env["DB_URL"] ?: "jdbc:postgresql://localhost:5432/yeahbuddy"
    val db = Database.connect(
        app = DbConfig(url, env["CATALOG_DB_USER"] ?: "app_admin", env["CATALOG_DB_PASSWORD"] ?: "local_role_pw"),
        migrate = DbConfig(url, env["FLYWAY_USER"] ?: "app_owner", env["FLYWAY_PASSWORD"] ?: "local_owner_pw"),
    )
    db.use(block)
}

private fun now(): OffsetDateTime = OffsetDateTime.now(ZoneOffset.UTC)

private fun fail(message: String): Nothing {
    System.err.println(message)
    exitProcess(1)
}

/** `--name value` pairs and bare `--flag`s. */
private class Options(private val values: Map<String, String?>) {
    operator fun get(name: String): String? = values[name]

    fun required(name: String): String = values[name] ?: fail("--$name is required.\n$USAGE")

    fun flag(name: String): Boolean = name in values

    companion object {
        fun parse(args: List<String>): Options {
            val values = mutableMapOf<String, String?>()
            var i = 0
            while (i < args.size) {
                val name =
                    args[i].removePrefix("--").takeIf { args[i].startsWith("--") } ?: fail("Unexpected '${args[i]}'.")
                val value = args.getOrNull(i + 1)?.takeUnless { it.startsWith("--") }
                values[name] = value
                i += if (value == null) 1 else 2
            }
            return Options(values)
        }
    }
}
