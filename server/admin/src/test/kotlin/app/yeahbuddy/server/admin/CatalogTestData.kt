// Catalog rows for the editor tests, written straight into Postgres as app_admin (like the import would). Names carry
// the harness's run id, so tests sharing the one database never see each other's rows by accident. Publish ships
// every waiting change in the database, so tests only ever check their OWN rows and compare versions relatively.
package app.yeahbuddy.server.admin

import app.yeahbuddy.server.catalog.CatalogRepository
import app.yeahbuddy.server.catalog.ExerciseMedia
import app.yeahbuddy.server.catalog.Exercises
import app.yeahbuddy.server.catalog.ProgramItems
import app.yeahbuddy.server.catalog.Programs
import app.yeahbuddy.server.catalog.RowStatus
import io.ktor.http.Parameters
import io.ktor.http.ParametersBuilder
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll
import java.util.UUID

class CatalogTestData(private val h: AdminHarness) {
    val repository by lazy { CatalogRepository(h.db.exposed, "http://media.test/") }

    /** A published (or [status]) exercise at catalog version 1, with [images] media rows. */
    fun exercise(name: String, status: String = RowStatus.PUBLISHED, split: String = "pull", images: Int = 0): UUID {
        val id = newId()
        h.sql {
            Exercises.insert {
                it[Exercises.id] = id
                it[slug] = slugOf("$name-${h.run}-$id")
                it[Exercises.name] = name
                it[bodyPart] = "back"
                it[pplTag] = split
                it[primaryMuscles] = listOf("lats")
                it[secondaryMuscles] = listOf("biceps")
                it[equipment] = "barbell"
                it[level] = "intermediate"
                it[category] = "strength"
                it[defaultRestSeconds] = 90
                it[instructions] = listOf("Hinge.", "Pull.")
                it[contraindications] = emptyList()
                it[alternativeIds] = emptyList()
                it[Exercises.status] = status
                it[featured] = false
                it[catalogVersion] = if (status == RowStatus.DRAFT) 0 else 1
                it[createdAt] = h.now()
                it[updatedAt] = h.now()
            }
            repeat(images) { position ->
                ExerciseMedia.insert {
                    it[ExerciseMedia.id] = newId()
                    it[exerciseId] = id
                    it[kind] = "image"
                    it[objectPath] = "exercises/test/$id-$position.jpg"
                    it[ExerciseMedia.position] = position.toShort()
                    it[createdAt] = h.now()
                    it[updatedAt] = h.now()
                }
            }
        }
        return id
    }

    /** A published program (gym variant) using [exercises] as items, 3 x 8-12 each. */
    fun program(name: String, exercises: List<UUID>, location: String = "full_gym"): UUID {
        val id = newId()
        h.sql {
            Programs.insert {
                it[Programs.id] = id
                it[slug] = slugOf("$name-$location-${h.run}-$id")
                it[Programs.name] = name
                it[split] = "pull"
                it[level] = "beginner"
                it[locationType] = location
                it[status] = RowStatus.PUBLISHED
                it[catalogVersion] = 1
                it[createdAt] = h.now()
                it[updatedAt] = h.now()
            }
            exercises.forEachIndexed { index, exercise ->
                ProgramItems.insert {
                    it[ProgramItems.id] = newId()
                    it[programId] = id
                    it[exerciseId] = exercise
                    it[position] = index.toShort()
                    it[sets] = 3
                    it[repMin] = 8
                    it[repMax] = 12
                    it[restSeconds] = 90
                    it[createdAt] = h.now()
                    it[updatedAt] = h.now()
                }
            }
        }
        return id
    }

    fun exerciseRow(id: UUID) = h.sql { Exercises.selectAll().where { Exercises.id eq id }.single() }

    fun programRow(id: UUID) = h.sql { Programs.selectAll().where { Programs.id eq id }.single() }

    fun items(id: UUID) = h.sql {
        ProgramItems.selectAll().where { ProgramItems.programId eq id }.orderBy(ProgramItems.position)
            .map { it[ProgramItems.exerciseId] to it[ProgramItems.sets].toInt() }
    }

    /** The editor form exactly as the page would post it for [id], with [changes] applied. */
    fun exerciseForm(id: UUID, changes: Map<String, String> = emptyMap()): Parameters {
        val row = exerciseRow(id)
        val values = mapOf(
            "updated_at" to row[Exercises.updatedAt].toString(),
            "name" to row[Exercises.name],
            "ppl_tag" to row[Exercises.pplTag].orEmpty(),
            "body_part" to row[Exercises.bodyPart],
            "primary_muscles" to row[Exercises.primaryMuscles].joinToString(", "),
            "secondary_muscles" to row[Exercises.secondaryMuscles].joinToString(", "),
            "equipment" to row[Exercises.equipment],
            "category" to row[Exercises.category],
            "level" to row[Exercises.level],
            "met" to row[Exercises.met]?.toPlainString().orEmpty(),
            "force" to row[Exercises.force].orEmpty(),
            "mechanic" to row[Exercises.mechanic].orEmpty(),
            "default_rest_seconds" to row[Exercises.defaultRestSeconds].toString(),
            "instructions" to row[Exercises.instructions].joinToString("\n"),
            "contraindications" to row[Exercises.contraindications].joinToString(", "),
            "status" to row[Exercises.status],
        ) + changes
        return ParametersBuilder().apply {
            values.forEach { (k, v) -> append(k, v) }
            if (row[Exercises.featured]) append("featured", "true")
            row[Exercises.alternativeIds].forEach { append("alternative_ids", it.toString()) }
        }.build()
    }
}
