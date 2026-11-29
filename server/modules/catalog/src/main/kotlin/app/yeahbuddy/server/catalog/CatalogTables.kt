// Exposed DSL mapping of the catalog schema (V006__catalog.sql). Flyway owns the schema; these objects only describe
// it for queries. Enum-like columns are plain strings (text + CHECK in SQL); the allowed values live in the migration.
// `pending` holds unpublished edits to a published/hidden row as {column name: new value} (see CatalogPublisher).
package app.yeahbuddy.server.catalog

import app.yeahbuddy.model.catalog.CatalogStatus
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.jetbrains.exposed.v1.core.Table
import org.jetbrains.exposed.v1.core.java.javaUUID
import org.jetbrains.exposed.v1.javatime.timestampWithTimeZone
import org.jetbrains.exposed.v1.json.jsonb
import java.util.UUID

object Exercises : Table("catalog.exercises") {
    val id = javaUUID("id") // UUIDv7, generated in Kotlin
    val slug = text("slug") // stable key, e.g. "barbell-bench-press"
    val sourceKey = text("source_key").nullable() // original dataset id, for re-imports
    val name = text("name")
    val bodyPart = text("body_part") // chest | back | shoulders | arms | legs | core | full_body | cardio
    val pplTag = text("ppl_tag").nullable() // push | pull | legs | core | cardio | full_body
    val primaryMuscles = array<String>("primary_muscles")
    val secondaryMuscles = array<String>("secondary_muscles")
    val equipment = text("equipment")
    val level = text("level") // beginner | intermediate | expert
    val category = text("category")
    val force = text("force").nullable() // push | pull | static
    val mechanic = text("mechanic").nullable() // compound | isolation
    val met = decimal("met", MET_PRECISION, MET_SCALE).nullable()
    val defaultRestSeconds = short("default_rest_seconds")
    val instructions = jsonb<List<String>>("instructions", Json) // ordered steps
    val contraindications = array<String>("contraindications")
    val alternativeIds = array<UUID>("alternative_ids")
    val status = text("status") // draft | published | hidden
    val featured = bool("featured")
    val catalogVersion = long("catalog_version") // 0 = never published
    val pending = jsonb<JsonObject>("pending", Json).nullable()
    val createdAt = timestampWithTimeZone("created_at")
    val updatedAt = timestampWithTimeZone("updated_at")

    override val primaryKey = PrimaryKey(id)

    private const val MET_PRECISION = 4
    private const val MET_SCALE = 1
}

object ExerciseMedia : Table("catalog.exercise_media") {
    val id = javaUUID("id")
    val exerciseId = javaUUID("exercise_id").references(Exercises.id)
    val kind = text("kind") // image | video
    val objectPath = text("object_path") // relative media path; URL = media base URL + path
    val position = short("position")
    val createdAt = timestampWithTimeZone("created_at")
    val updatedAt = timestampWithTimeZone("updated_at")

    override val primaryKey = PrimaryKey(id)
}

object Programs : Table("catalog.programs") {
    val id = javaUUID("id")
    val slug = text("slug")
    val name = text("name")
    val split = text("split") // push | pull | legs | upper | lower | full_body
    val level = text("level") // beginner | intermediate
    val locationType = text("location_type") // full_gym | home_dumbbells | bodyweight
    val description = text("description").nullable()
    val status = text("status") // draft | published | hidden
    val catalogVersion = long("catalog_version")
    val pending = jsonb<JsonObject>("pending", Json).nullable()
    val createdAt = timestampWithTimeZone("created_at")
    val updatedAt = timestampWithTimeZone("updated_at")

    override val primaryKey = PrimaryKey(id)
}

object ProgramItems : Table("catalog.program_items") {
    val id = javaUUID("id")
    val programId = javaUUID("program_id").references(Programs.id)
    val exerciseId = javaUUID("exercise_id").references(Exercises.id)
    val position = short("position")
    val sets = short("sets") // 1-10
    val repMin = short("rep_min")
    val repMax = short("rep_max") // >= rep_min
    val restSeconds = short("rest_seconds").nullable()
    val createdAt = timestampWithTimeZone("created_at")
    val updatedAt = timestampWithTimeZone("updated_at")

    override val primaryKey = PrimaryKey(id)
}

/** One row per Publish; [version] is what phones send back as `?since=`. */
object CatalogVersions : Table("catalog.catalog_versions") {
    val version = long("version").autoIncrement() // bigserial
    val publishedBy = javaUUID("published_by").nullable() // admin.admin_users id
    val note = text("note").nullable()
    val publishedAt = timestampWithTimeZone("published_at")
    val createdAt = timestampWithTimeZone("created_at")

    override val primaryKey = PrimaryKey(version)
}

/** `status` values in the catalog tables (phones only ever see published and hidden). */
object RowStatus {
    const val DRAFT = "draft"
    const val PUBLISHED = CatalogStatus.PUBLISHED
    const val HIDDEN = CatalogStatus.HIDDEN
}
