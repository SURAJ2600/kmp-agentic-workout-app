// Catalog reads for the coach: search (search_exercises) and lookup by id (propose_workout's check). PUBLISHED
// exercises only: drafts aren't on any phone and hidden ones are being removed from the library.
// The text query is a "contains" match with %, _ and \ escaped, so "%" matches a literal percent sign, not everything.
// [candidates] is the safe-alternative pool (M11 S3b): the published exercises of some body parts, which the plan check
// filters in code (ExerciseRisk, EquipmentRules) when an exercise's admin alternatives aren't safe for the user.
package app.yeahbuddy.server.companion.tools

import app.yeahbuddy.model.catalog.CatalogStatus
import app.yeahbuddy.server.catalog.Exercises
import app.yeahbuddy.server.core.db.readCommitted
import org.jetbrains.exposed.v1.core.Op
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.core.like
import org.jetbrains.exposed.v1.core.lowerCase
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.selectAll
import java.util.UUID

class ExerciseSearch(private val db: Database) {

    suspend fun search(query: ExerciseQuery): List<CatalogExercise> = db.readCommitted {
        var where: Op<Boolean> = Exercises.status eq CatalogStatus.PUBLISHED
        query.text?.let { where = where and (Exercises.name.lowerCase() like containsPattern(it.lowercase())) }
        // "full_body" = a whole-body session: any split may go in it, so it doesn't filter.
        query.pplTag?.takeIf { it != FULL_BODY }?.let { where = where and (Exercises.pplTag eq it) }
        query.bodyPart?.let { where = where and (Exercises.bodyPart eq it) }
        query.equipment?.let {
            where = where and (Exercises.equipment.lowerCase() like containsPattern(it.lowercase()))
        }
        Exercises.selectAll()
            .where(where)
            .orderBy(Exercises.featured to SortOrder.DESC, Exercises.name to SortOrder.ASC)
            .limit(query.limit)
            .map { it.toCatalogExercise() }
    }

    /** The published exercises among [ids], plus their published alternatives (for the injury swap). */
    suspend fun withAlternatives(ids: Collection<UUID>): Map<UUID, CatalogExercise> = db.readCommitted {
        val found = published(ids)
        val alternatives = found.values.flatMap { it.alternativeIds }.filterNot { it in found }
        found + published(alternatives)
    }

    /** Every published exercise of [bodyParts]: where the plan check looks for a safe swap (a few hundred rows). */
    suspend fun candidates(bodyParts: Set<String>): List<CatalogExercise> = if (bodyParts.isEmpty()) {
        emptyList()
    } else {
        db.readCommitted {
            Exercises.selectAll()
                .where { (Exercises.bodyPart inList bodyParts) and (Exercises.status eq CatalogStatus.PUBLISHED) }
                .map { it.toCatalogExercise() }
        }
    }

    private fun published(ids: Collection<UUID>): Map<UUID, CatalogExercise> = if (ids.isEmpty()) {
        emptyMap()
    } else {
        Exercises.selectAll()
            .where { (Exercises.id inList ids.distinct()) and (Exercises.status eq CatalogStatus.PUBLISHED) }
            .map { it.toCatalogExercise() }
            .associateBy { it.id }
    }

    private fun ResultRow.toCatalogExercise() = CatalogExercise(
        id = this[Exercises.id],
        name = this[Exercises.name],
        equipment = this[Exercises.equipment],
        primaryMuscles = this[Exercises.primaryMuscles],
        secondaryMuscles = this[Exercises.secondaryMuscles],
        bodyPart = this[Exercises.bodyPart],
        featured = this[Exercises.featured],
        contraindications = this[Exercises.contraindications],
        alternativeIds = this[Exercises.alternativeIds],
        defaultRestSeconds = this[Exercises.defaultRestSeconds].toInt(),
    )

    companion object {
        const val FULL_BODY = "full_body"

        /** A LIKE pattern matching [text] anywhere; `%`, `_` and `\` in it match themselves. */
        fun containsPattern(text: String): String =
            "%" + text.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"
    }
}

/** Validated search_exercises arguments. */
data class ExerciseQuery(
    val text: String? = null,
    val pplTag: String? = null,
    val bodyPart: String? = null,
    val equipment: String? = null,
    val limit: Int = DEFAULT_LIMIT,
) {
    companion object {
        const val DEFAULT_LIMIT = 8
    }
}

data class CatalogExercise(
    val id: UUID,
    val name: String,
    val equipment: String,
    val primaryMuscles: List<String>,
    val contraindications: List<String>,
    val alternativeIds: List<UUID>,
    val defaultRestSeconds: Int,
    val secondaryMuscles: List<String> = emptyList(),
    val bodyPart: String = "",
    val featured: Boolean = false,
)
