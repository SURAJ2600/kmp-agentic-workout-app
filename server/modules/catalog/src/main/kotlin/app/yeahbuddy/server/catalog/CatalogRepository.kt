// Read side of the catalog, for GET /v1/catalog (runs as app_api, which may only SELECT). Like a Room DAO: it turns
// published rows into the shared DTOs. Only published and hidden rows ever leave the server, always with their
// published column values — unpublished edits wait in `pending`, which is never read here.
package app.yeahbuddy.server.catalog

import app.yeahbuddy.model.catalog.CatalogDeltaDto
import app.yeahbuddy.model.catalog.ExerciseDto
import app.yeahbuddy.model.catalog.ExerciseMediaDto
import app.yeahbuddy.model.catalog.ProgramDto
import app.yeahbuddy.model.catalog.ProgramItemDto
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.greater
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.core.max
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.select
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import java.sql.Connection

/** @param mediaBaseUrl where media paths are served from, e.g. "http://10.0.2.2:8080/media/" (URL = base + path). */
class CatalogRepository(private val db: Database, mediaBaseUrl: String) {

    private val mediaBase = mediaBaseUrl.trimEnd('/') + "/"

    /** The newest published catalog version; 0 before the first Publish. */
    suspend fun latestVersion(): Long = readOnly { latestVersionNow() }

    /**
     * Every published or hidden exercise and program that changed after version [since]. A phone whose [since] is
     * ahead of the server (e.g. a database restored from backup) gets everything, so it can replace its copy.
     * Runs in one REPEATABLE READ snapshot: the version and the rows always belong together, even while a Publish
     * commits next to it.
     */
    suspend fun delta(since: Long): CatalogDeltaDto {
        require(since >= 0) { "since must be >= 0" }
        return readOnly {
            val latest = latestVersionNow()
            val from = if (since > latest) 0 else since
            CatalogDeltaDto(version = latest, exercises = exercisesAfter(from), programs = programsAfter(from))
        }
    }

    private fun latestVersionNow(): Long {
        val newest = CatalogVersions.version.max()
        return CatalogVersions.select(newest).single()[newest] ?: 0
    }

    private fun exercisesAfter(since: Long): List<ExerciseDto> {
        val shipped = (Exercises.status inList SHIPPED) and (Exercises.catalogVersion greater since)
        val media = (ExerciseMedia innerJoin Exercises)
            .select(ExerciseMedia.exerciseId, ExerciseMedia.kind, ExerciseMedia.objectPath, ExerciseMedia.position)
            .where { shipped }
            .orderBy(ExerciseMedia.position to SortOrder.ASC)
            .groupBy({ it[ExerciseMedia.exerciseId] }, { it.toMedia() })
        return Exercises.select(Exercises.columns - Exercises.pending)
            .where { shipped }
            .orderBy(Exercises.id to SortOrder.ASC)
            .map { it.toExercise(media[it[Exercises.id]].orEmpty()) }
    }

    private fun programsAfter(since: Long): List<ProgramDto> {
        val shipped = (Programs.status inList SHIPPED) and (Programs.catalogVersion greater since)
        val items = (ProgramItems innerJoin Programs)
            .select(ProgramItems.columns)
            .where { shipped }
            .orderBy(ProgramItems.position to SortOrder.ASC)
            .groupBy({ it[ProgramItems.programId] }, { it.toItem() })
        return Programs.select(Programs.columns - Programs.pending)
            .where { shipped }
            .orderBy(Programs.id to SortOrder.ASC)
            .map { it.toProgram(items[it[Programs.id]].orEmpty()) }
    }

    private fun ResultRow.toMedia(): ExerciseMediaDto {
        val path = this[ExerciseMedia.objectPath]
        return ExerciseMediaDto(
            kind = this[ExerciseMedia.kind],
            url = mediaBase + path,
            position = this[ExerciseMedia.position].toInt(),
            path = path,
        )
    }

    private suspend fun <T> readOnly(block: () -> T): T = withContext(Dispatchers.IO) {
        transaction(db, transactionIsolation = Connection.TRANSACTION_REPEATABLE_READ, readOnly = true) { block() }
    }

    private companion object {
        val SHIPPED = listOf(RowStatus.PUBLISHED, RowStatus.HIDDEN)
    }
}

private fun ResultRow.toExercise(media: List<ExerciseMediaDto>) = ExerciseDto(
    id = this[Exercises.id].toString(),
    slug = this[Exercises.slug],
    name = this[Exercises.name],
    bodyPart = this[Exercises.bodyPart],
    primaryMuscles = this[Exercises.primaryMuscles],
    equipment = this[Exercises.equipment],
    level = this[Exercises.level],
    category = this[Exercises.category],
    defaultRestSeconds = this[Exercises.defaultRestSeconds].toInt(),
    status = this[Exercises.status],
    media = media,
    pplTag = this[Exercises.pplTag],
    secondaryMuscles = this[Exercises.secondaryMuscles],
    force = this[Exercises.force],
    mechanic = this[Exercises.mechanic],
    met = this[Exercises.met]?.toDouble(),
    instructions = this[Exercises.instructions],
    contraindications = this[Exercises.contraindications],
    alternativeIds = this[Exercises.alternativeIds].map { it.toString() },
    featured = this[Exercises.featured],
)

private fun ResultRow.toItem() = ProgramItemDto(
    exerciseId = this[ProgramItems.exerciseId].toString(),
    position = this[ProgramItems.position].toInt(),
    sets = this[ProgramItems.sets].toInt(),
    repMin = this[ProgramItems.repMin].toInt(),
    repMax = this[ProgramItems.repMax].toInt(),
    restSeconds = this[ProgramItems.restSeconds]?.toInt(),
)

private fun ResultRow.toProgram(items: List<ProgramItemDto>) = ProgramDto(
    id = this[Programs.id].toString(),
    slug = this[Programs.slug],
    name = this[Programs.name],
    split = this[Programs.split],
    level = this[Programs.level],
    locationType = this[Programs.locationType],
    status = this[Programs.status],
    items = items,
    description = this[Programs.description],
)
