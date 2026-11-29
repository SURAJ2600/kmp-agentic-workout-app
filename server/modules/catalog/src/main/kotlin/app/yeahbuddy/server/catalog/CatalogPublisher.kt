// Publish: turns every waiting edit into the next catalog version (runs as app_admin). In ONE transaction it
//   1. takes a Postgres advisory lock, so two Publish clicks run one after the other (versions commit in order and a
//      phone at ?since=N can never miss a version that committed late),
//   2. inserts a catalog_versions row (the new version number),
//   3. locks every row with `pending` (SELECT ... FOR UPDATE), so an admin edit that arrives meanwhile waits and lands
//      in `pending` AFTER this publish instead of being wiped by it,
//   4. copies each `pending` into the columns, stamps the version and clears `pending`.
// Anything malformed (unknown field, wrong type, a value a CHECK rejects) throws and rolls everything back.
//
// `pending` format: {column name: new value}, e.g. {"name": "Bent-over row", "status": "hidden"}. Extra keys replace
// child rows: exercises take "media": [{"kind": "image", "path": "exercises/x/0.jpg", "position": 0}], programs take
// "items": [{"exercise_id": "...", "position": 0, "sets": 3, "rep_min": 8, "rep_max": 12, "rest_seconds": 90}].
// A draft goes out when its pending contains {"status": "published"}; other drafts are left alone.
package app.yeahbuddy.server.catalog

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import org.jetbrains.exposed.v1.core.Column
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.isNotNull
import org.jetbrains.exposed.v1.core.statements.UpdateStatement
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.select
import org.jetbrains.exposed.v1.jdbc.transactions.TransactionManager
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.exposed.v1.jdbc.update
import java.math.BigDecimal
import java.time.OffsetDateTime
import java.util.UUID
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import kotlin.uuid.toJavaUuid

/** What one Publish did: the new [version] and how many exercises and programs it shipped. */
data class PublishResult(val version: Long, val exercises: Int, val programs: Int)

class CatalogPublisher(private val db: Database) {

    /** Publishes in its own transaction. [adminId] is who pressed Publish (null for a script, e.g. the import). */
    suspend fun publish(adminId: UUID?, note: String?, now: OffsetDateTime): PublishResult =
        withContext(Dispatchers.IO) { transaction(db) { publishInCurrentTransaction(adminId, note, now) } }

    /** Same, inside the caller's transaction, so the admin service can write its audit row in the same commit. */
    fun publishInCurrentTransaction(adminId: UUID?, note: String?, now: OffsetDateTime): PublishResult {
        TransactionManager.current().exec("SELECT pg_advisory_xact_lock($PUBLISH_LOCK_KEY)")
        val version = CatalogVersions.insert {
            it[publishedBy] = adminId
            it[CatalogVersions.note] = note
            it[publishedAt] = now
            it[createdAt] = now
        }[CatalogVersions.version]

        val exercises = waiting(Exercises.id, Exercises.status, Exercises.pending)
        exercises.forEach { (id, pending) -> applyExercise(id, pending, version, now) }
        val programs = waiting(Programs.id, Programs.status, Programs.pending)
        programs.forEach { (id, pending) -> applyProgram(id, pending, version, now) }
        return PublishResult(version, exercises.size, programs.size)
    }

    /** Rows with pending edits, locked until commit. A draft only counts once it is marked for publishing. */
    private fun waiting(
        id: Column<UUID>,
        status: Column<String>,
        pending: Column<JsonObject?>,
    ): List<Pair<UUID, JsonObject>> = id.table.select(id, status, pending)
        .where { pending.isNotNull() }
        .forUpdate()
        .mapNotNull { row ->
            val edits = row[pending]!!
            if (row[status] == RowStatus.DRAFT && STATUS !in edits) null else row[id] to edits
        }

    private fun applyExercise(id: UUID, pending: JsonObject, version: Long, now: OffsetDateTime) {
        Exercises.update({ Exercises.id eq id }) { row ->
            pending.forEach { (key, value) ->
                if (key != MEDIA) {
                    val set = EXERCISE_FIELDS[key] ?: throw IllegalArgumentException("unknown exercise field '$key'")
                    set(row, value)
                }
            }
            row[catalogVersion] = version
            row[Exercises.pending] = null
            row[updatedAt] = now
        }
        pending[MEDIA]?.let { replaceMedia(id, it, now) }
    }

    private fun applyProgram(id: UUID, pending: JsonObject, version: Long, now: OffsetDateTime) {
        Programs.update({ Programs.id eq id }) { row ->
            pending.forEach { (key, value) ->
                if (key != ITEMS) {
                    val set = PROGRAM_FIELDS[key] ?: throw IllegalArgumentException("unknown program field '$key'")
                    set(row, value)
                }
            }
            row[catalogVersion] = version
            row[Programs.pending] = null
            row[updatedAt] = now
        }
        pending[ITEMS]?.let { replaceItems(id, it, now) }
    }

    private fun replaceMedia(exerciseId: UUID, media: JsonElement, now: OffsetDateTime) {
        ExerciseMedia.deleteWhere { ExerciseMedia.exerciseId eq exerciseId }
        media.array(MEDIA).forEach { element ->
            val item = element.obj(MEDIA)
            ExerciseMedia.insert {
                it[id] = newId()
                it[ExerciseMedia.exerciseId] = exerciseId
                it[kind] = item["kind"]?.text("kind") ?: "image"
                it[objectPath] = item.field("path").text("path")
                it[position] = item.field("position").short("position")
                it[createdAt] = now
                it[updatedAt] = now
            }
        }
    }

    private fun replaceItems(programId: UUID, items: JsonElement, now: OffsetDateTime) {
        ProgramItems.deleteWhere { ProgramItems.programId eq programId }
        items.array(ITEMS).forEach { element ->
            val item = element.obj(ITEMS)
            ProgramItems.insert {
                it[id] = newId()
                it[ProgramItems.programId] = programId
                it[exerciseId] = UUID.fromString(item.field("exercise_id").text("exercise_id"))
                it[position] = item.field("position").short("position")
                it[sets] = item.field("sets").short("sets")
                it[repMin] = item.field("rep_min").short("rep_min")
                it[repMax] = item.field("rep_max").short("rep_max")
                it[restSeconds] = item["rest_seconds"]?.takeUnless { v -> v is JsonNull }?.short("rest_seconds")
                it[createdAt] = now
                it[updatedAt] = now
            }
        }
    }

    private companion object {
        // Any fixed number works; it only has to be the same for every Publish. ASCII "catalog".
        const val PUBLISH_LOCK_KEY = 0x63_61_74_61_6C_6F_67L
        const val STATUS = "status"
        const val MEDIA = "media"
        const val ITEMS = "items"

        val EXERCISE_FIELDS: Map<String, (UpdateStatement, JsonElement) -> Unit> = mapOf(
            "name" to { row, v -> row[Exercises.name] = v.text("name") },
            "body_part" to { row, v -> row[Exercises.bodyPart] = v.text("body_part") },
            "ppl_tag" to { row, v -> row[Exercises.pplTag] = v.textOrNull("ppl_tag") },
            "primary_muscles" to { row, v -> row[Exercises.primaryMuscles] = v.texts("primary_muscles") },
            "secondary_muscles" to { row, v -> row[Exercises.secondaryMuscles] = v.texts("secondary_muscles") },
            "equipment" to { row, v -> row[Exercises.equipment] = v.text("equipment") },
            "level" to { row, v -> row[Exercises.level] = v.text("level") },
            "category" to { row, v -> row[Exercises.category] = v.text("category") },
            "force" to { row, v -> row[Exercises.force] = v.textOrNull("force") },
            "mechanic" to { row, v -> row[Exercises.mechanic] = v.textOrNull("mechanic") },
            "met" to { row, v -> row[Exercises.met] = v.decimalOrNull("met") },
            "default_rest_seconds" to { row, v -> row[Exercises.defaultRestSeconds] = v.short("default_rest_seconds") },
            "instructions" to { row, v -> row[Exercises.instructions] = v.texts("instructions") },
            "contraindications" to { row, v -> row[Exercises.contraindications] = v.texts("contraindications") },
            "alternative_ids" to { row, v ->
                row[Exercises.alternativeIds] = v.texts("alternative_ids").map(UUID::fromString)
            },
            "featured" to { row, v -> row[Exercises.featured] = v.bool("featured") },
            STATUS to { row, v -> row[Exercises.status] = v.shippedStatus() },
        )

        val PROGRAM_FIELDS: Map<String, (UpdateStatement, JsonElement) -> Unit> = mapOf(
            "name" to { row, v -> row[Programs.name] = v.text("name") },
            "split" to { row, v -> row[Programs.split] = v.text("split") },
            "level" to { row, v -> row[Programs.level] = v.text("level") },
            "location_type" to { row, v -> row[Programs.locationType] = v.text("location_type") },
            "description" to { row, v -> row[Programs.description] = v.textOrNull("description") },
            STATUS to { row, v -> row[Programs.status] = v.shippedStatus() },
        )

        // UUIDv7: time-ordered, so new rows land at the end of the index (DB design: ids are generated in Kotlin).
        @OptIn(ExperimentalUuidApi::class)
        fun newId(): UUID = Uuid.generateV7().toJavaUuid()
    }
}

// ---- Reading `pending` values. Each throws IllegalArgumentException naming the field, which rolls back Publish. ----

private fun JsonObject.field(key: String): JsonElement =
    this[key] ?: throw IllegalArgumentException("'$key' is missing")

private fun JsonElement.obj(key: String): JsonObject = this as? JsonObject ?: bad(key, "an object")

private fun JsonElement.array(key: String): JsonArray = this as? JsonArray ?: bad(key, "an array")

private fun JsonElement.text(key: String): String =
    (this as? JsonPrimitive)?.takeIf { it.isString }?.content ?: bad(key, "a string")

private fun JsonElement.textOrNull(key: String): String? = if (this is JsonNull) null else text(key)

private fun JsonElement.texts(key: String): List<String> = array(key).map { it.text(key) }

private fun JsonElement.short(key: String): Short =
    (this as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull?.toShort() ?: bad(key, "a whole number")

private fun JsonElement.bool(key: String): Boolean =
    (this as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull ?: bad(key, "true or false")

private fun JsonElement.decimalOrNull(key: String): BigDecimal? = when {
    this is JsonNull -> null
    this is JsonPrimitive && !isString -> content.toBigDecimalOrNull() ?: bad(key, "a number")
    else -> bad(key, "a number")
}

/** Publishing can only make a row published or hidden; back to draft is not a thing. */
private fun JsonElement.shippedStatus(): String =
    text("status").takeIf { it == RowStatus.PUBLISHED || it == RowStatus.HIDDEN }
        ?: bad("status", "published or hidden")

private fun bad(key: String, expected: String): Nothing = throw IllegalArgumentException("'$key' must be $expected")
