// The catalog snapshot the apps bundle (shared/catalog/catalog-snapshot.json): exactly what GET /v1/catalog?since=0
// returns right now (CatalogRepository.delta(0), the shared CatalogDeltaDto), so a fresh install has the whole
// library offline and then only asks the server for changes after `version`. Rows are ordered by id and fields
// in a fixed order, so the same database always exports the same bytes (clean git diffs).
package app.yeahbuddy.tools.catalog

import app.yeahbuddy.model.catalog.CatalogDeltaDto
import app.yeahbuddy.server.catalog.CatalogRepository
import kotlinx.serialization.json.Json
import java.nio.file.Files
import java.nio.file.Path

object Snapshot {

    // One exercise per line keeps diffs readable without doubling the file size.
    private val json = Json { encodeDefaults = false }

    suspend fun export(repository: CatalogRepository, out: Path): CatalogDeltaDto {
        val delta = repository.delta(since = 0)
        out.parent?.let { Files.createDirectories(it) }
        Files.writeString(out, encode(delta))
        return delta
    }

    fun encode(delta: CatalogDeltaDto): String = buildString {
        append("{\"version\":").append(delta.version).append(",\n\"exercises\":[")
        delta.exercises.forEachIndexed { i, exercise ->
            append(if (i == 0) "\n" else ",\n").append(json.encodeToString(exercise))
        }
        append("\n],\n\"programs\":[")
        delta.programs.forEachIndexed { i, program ->
            append(if (i == 0) "\n" else ",\n").append(json.encodeToString(program))
        }
        append("\n]}\n")
    }

    fun decode(text: String): CatalogDeltaDto = json.decodeFromString(text)
}
