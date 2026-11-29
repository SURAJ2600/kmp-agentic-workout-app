// Writes the dataset into the catalog (as app_admin, like the admin panel) and publishes it locally.
//
// import: every record is found again by `source_key`, so running it twice changes nothing.
//   - New record          -> a DRAFT row (columns written directly) + its exercise_media rows + its image files.
//   - Existing draft      -> left alone, unless `update` (then its columns and media are rewritten).
//   - Published / hidden  -> its published columns are NEVER touched. With `update`, fields where the dataset now
//                            differs go into `pending` (an admin's own pending edits win), to review and Publish in
//                            the admin panel like any other edit.
//   Image files are copied through the MediaStore whenever one is missing (e.g. after wiping infra/local/media).
package app.yeahbuddy.tools.catalog

import app.yeahbuddy.server.catalog.ExerciseMedia
import app.yeahbuddy.server.catalog.Exercises
import app.yeahbuddy.server.catalog.MediaPaths
import app.yeahbuddy.server.catalog.MediaStore
import app.yeahbuddy.server.catalog.RowStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.statements.UpdateBuilder
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.select
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.exposed.v1.jdbc.update
import java.nio.file.Files
import java.nio.file.Path
import java.time.OffsetDateTime
import java.util.UUID
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import kotlin.uuid.toJavaUuid

/** What one import run did (counts of exercises). */
data class ImportResult(
    val created: Int,
    val updatedDrafts: Int,
    val pendingForPublished: Int,
    val unchanged: Int,
    val imagesCopied: Int,
    val imagesMissing: List<String>,
)

class CatalogImporter(private val db: Database, private val media: MediaStore) {

    /** Imports `dist/exercises.json` (and the images under `exercises/`) from a free-exercise-db checkout. */
    suspend fun import(source: Path, now: OffsetDateTime, update: Boolean = false): ImportResult {
        val records = SourceExercise.parseAll(Files.readString(source.resolve(DATASET_FILE)))
        val mapped = records.map(ExerciseMapping::map)

        val (counts, finalRows) = withContext(Dispatchers.IO) {
            transaction(db) { writeRows(mapped, now, update) }
        }
        val (copied, missing) = copyImages(source.resolve(IMAGES_DIR), finalRows)
        return ImportResult(counts[CREATED], counts[UPDATED], counts[PENDING], counts[UNCHANGED], copied, missing)
    }

    // ---- import: database ----

    /** Returns counts by outcome and, per record, the row as it is now (its slug decides its media paths). */
    private fun writeRows(
        mapped: List<MappedExercise>,
        now: OffsetDateTime,
        update: Boolean,
    ): Pair<IntArray, List<MappedExercise>> {
        val existing = Exercises.selectAll().associateBy { it[Exercises.sourceKey] }
        val takenSlugs = Exercises.select(Exercises.slug).map { it[Exercises.slug] }.toMutableSet()
        val counts = IntArray(OUTCOMES)
        val rows = mapped.map { record ->
            val row = existing[record.sourceKey]
            when {
                row == null -> {
                    val fresh = record.copy(slug = uniqueSlug(record.slug, takenSlugs))
                    takenSlugs += fresh.slug
                    insertDraft(fresh, now)
                    counts[CREATED]++
                    fresh
                }

                // Slug and id are fixed once a row exists (contract: slug is immutable).
                else -> {
                    val current = record.copy(id = row[Exercises.id], slug = row[Exercises.slug])
                    counts[updateExisting(row, current, now, update)]++
                    current
                }
            }
        }
        return counts to rows
    }

    private fun updateExisting(row: ResultRow, record: MappedExercise, now: OffsetDateTime, update: Boolean): Int =
        when {
            !update -> UNCHANGED

            row[Exercises.status] == RowStatus.DRAFT -> {
                Exercises.update({ Exercises.id eq record.id }) {
                    it.writeColumns(record)
                    it[updatedAt] = now
                }
                replaceMedia(record, now)
                UPDATED
            }

            else -> addPendingEdits(row, record, now)
        }

    /** Published or hidden: the dataset's changes become pending edits; an admin's own pending edits win. */
    private fun addPendingEdits(row: ResultRow, record: MappedExercise, now: OffsetDateTime): Int {
        val changes = changedFields(row, record)
        if (changes.isEmpty()) return UNCHANGED
        val merged = JsonObject(changes + row[Exercises.pending].orEmpty())
        Exercises.update({ Exercises.id eq record.id }) {
            it[pending] = merged
            it[updatedAt] = now
        }
        return PENDING
    }

    private fun insertDraft(record: MappedExercise, now: OffsetDateTime) {
        Exercises.insert {
            it[id] = record.id
            it[slug] = record.slug
            it[sourceKey] = record.sourceKey
            it.writeColumns(record)
            it[defaultRestSeconds] = DEFAULT_REST_SECONDS
            it[contraindications] = emptyList()
            it[alternativeIds] = emptyList()
            it[status] = RowStatus.DRAFT
            it[featured] = false
            it[catalogVersion] = 0
            it[createdAt] = now
            it[updatedAt] = now
        }
        insertMedia(record, now)
    }

    private fun UpdateBuilder<*>.writeColumns(record: MappedExercise) {
        this[Exercises.name] = record.name
        this[Exercises.bodyPart] = record.bodyPart
        this[Exercises.pplTag] = record.pplTag
        this[Exercises.primaryMuscles] = record.primaryMuscles
        this[Exercises.secondaryMuscles] = record.secondaryMuscles
        this[Exercises.equipment] = record.equipment
        this[Exercises.level] = record.level
        this[Exercises.category] = record.category
        this[Exercises.force] = record.force
        this[Exercises.mechanic] = record.mechanic
        this[Exercises.instructions] = record.instructions
    }

    private fun replaceMedia(record: MappedExercise, now: OffsetDateTime) {
        ExerciseMedia.deleteWhere { exerciseId eq record.id }
        insertMedia(record, now)
    }

    private fun insertMedia(record: MappedExercise, now: OffsetDateTime) {
        record.media().forEachIndexed { position, (_, path) ->
            ExerciseMedia.insert {
                it[id] = newId()
                it[exerciseId] = record.id
                it[kind] = "image"
                it[objectPath] = MediaPaths.requireSafe(path)
                it[ExerciseMedia.position] = position.toShort()
                it[createdAt] = now
                it[updatedAt] = now
            }
        }
    }

    /** The dataset fields that differ from the published columns, in `pending` format (column name -> value). */
    private fun changedFields(row: ResultRow, record: MappedExercise): Map<String, JsonElement> = buildMap {
        fun text(key: String, published: String?, value: String?) {
            if (published != value) put(key, value?.let(::JsonPrimitive) ?: JsonNull)
        }
        fun texts(key: String, published: List<String>, value: List<String>) {
            if (published != value) put(key, JsonArray(value.map(::JsonPrimitive)))
        }
        text("name", row[Exercises.name], record.name)
        text("body_part", row[Exercises.bodyPart], record.bodyPart)
        text("ppl_tag", row[Exercises.pplTag], record.pplTag)
        texts("primary_muscles", row[Exercises.primaryMuscles], record.primaryMuscles)
        texts("secondary_muscles", row[Exercises.secondaryMuscles], record.secondaryMuscles)
        text("equipment", row[Exercises.equipment], record.equipment)
        text("level", row[Exercises.level], record.level)
        text("category", row[Exercises.category], record.category)
        text("force", row[Exercises.force], record.force)
        text("mechanic", row[Exercises.mechanic], record.mechanic)
        texts("instructions", row[Exercises.instructions], record.instructions)
    }

    // ---- import: files ----

    /** Copies each record's images that the media store doesn't have yet. Returns (copied, missing in dataset). */
    private suspend fun copyImages(imagesDir: Path, rows: List<MappedExercise>): Pair<Int, List<String>> {
        var copied = 0
        val missing = mutableListOf<String>()
        for (row in rows) {
            for ((image, path) in row.media()) {
                val file = imagesDir.resolve(image).normalize()
                when {
                    !file.startsWith(imagesDir.normalize()) || !Files.isRegularFile(file) -> missing += image

                    media.read(path) == null -> {
                        media.put(path, withContext(Dispatchers.IO) { Files.readAllBytes(file) }, contentTypeOf(path))
                        copied++
                    }
                }
            }
        }
        return copied to missing
    }

    private fun contentTypeOf(path: String) = when (path.substringAfterLast('.')) {
        "png" -> "image/png"
        "webp" -> "image/webp"
        "gif" -> "image/gif"
        else -> "image/jpeg"
    }

    private fun uniqueSlug(slug: String, taken: Set<String>): String =
        generateSequence(2) { it + 1 }.map { "$slug-$it" }.let { sequenceOf(slug) + it }.first { it !in taken }

    private companion object {
        const val DATASET_FILE = "dist/exercises.json"
        const val IMAGES_DIR = "exercises"
        const val DEFAULT_REST_SECONDS: Short = 90

        // Indexes into the counts array.
        const val CREATED = 0
        const val UPDATED = 1
        const val PENDING = 2
        const val UNCHANGED = 3
        const val OUTCOMES = 4

        @OptIn(ExperimentalUuidApi::class)
        fun newId(): UUID = Uuid.generateV7().toJavaUuid()
    }
}
