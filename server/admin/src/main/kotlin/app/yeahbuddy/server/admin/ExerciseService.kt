// The exercise editor's rules (s-ex, s-ex-ed), apart from HTML. An exercise's editable state is a JSON object keyed by
// column name, the same shape CatalogPublisher reads from `pending`, so "what changed" is a key-by-key diff:
//   - never-published draft (catalog_version 0): the columns (and media rows) are edited directly; choosing
//     Published/Hidden puts {"status": ...} into pending, so the next Publish ships it;
//   - published or hidden row: only the CHANGED keys go into pending; phones keep the published values until Publish.
// Every save: row lock + updated_at check (someone else saved meanwhile -> 409), validation, then adminAction with
// before/after of the changed keys. Hiding an exercise a program uses is refused with the programs' names.
package app.yeahbuddy.server.admin

import app.yeahbuddy.server.catalog.ExerciseMedia
import app.yeahbuddy.server.catalog.Exercises
import app.yeahbuddy.server.catalog.ProgramItems
import app.yeahbuddy.server.catalog.Programs
import app.yeahbuddy.server.catalog.RowStatus
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.jetbrains.exposed.v1.core.Op
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.count
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.core.isNotNull
import org.jetbrains.exposed.v1.core.like
import org.jetbrains.exposed.v1.core.lowerCase
import org.jetbrains.exposed.v1.core.neq
import org.jetbrains.exposed.v1.core.or
import org.jetbrains.exposed.v1.core.statements.UpdateBuilder
import org.jetbrains.exposed.v1.jdbc.JdbcTransaction
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.select
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.update
import org.jetbrains.exposed.v1.json.extract
import java.math.BigDecimal
import java.time.OffsetDateTime
import java.util.UUID

/** The allowed values (CHECKs in V006). Equipment and category are open lists (dataset words), only shape-checked. */
object Vocab {
    val BODY_PARTS = listOf("chest", "back", "shoulders", "arms", "legs", "core", "full_body", "cardio")
    val SPLITS = listOf("push", "pull", "legs", "core", "cardio", "full_body")
    val LEVELS = listOf("beginner", "intermediate", "expert")
    val FORCES = listOf("push", "pull", "static")
    val MECHANICS = listOf("compound", "isolation")
    val STATUSES = listOf(RowStatus.DRAFT, RowStatus.PUBLISHED, RowStatus.HIDDEN)
    val WORD = Regex("[a-z0-9][a-z0-9 _.-]{0,39}")
}

/** A user-facing refusal: 422 (invalid input) or 409 (stale / conflicting). Shown as a message on the page. */
class EditRejected(val conflict: Boolean, val messages: List<String>) : RuntimeException(messages.joinToString("; "))

data class ExerciseListFilter(
    val query: String? = null,
    val status: String? = null,
    val split: String? = null,
    val equipment: String? = null,
    val level: String? = null,
)

data class ExerciseRow(
    val id: UUID,
    val name: String,
    val split: String?,
    val bodyPart: String,
    val muscles: List<String>,
    val equipment: String,
    val level: String,
    val status: String,
    val featured: Boolean,
    val hasPending: Boolean,
    val thumbnail: String?,
    val updatedAt: OffsetDateTime,
)

data class ExerciseList(val rows: List<ExerciseRow>, val total: Long, val counts: Map<String, Long>)

/** One exercise as the editor shows it: [values] = published columns with pending edits on top. */
data class ExerciseEdit(
    val id: UUID,
    val slug: String,
    val status: String,
    val catalogVersion: Long,
    val values: JsonObject,
    val media: List<MediaRef>,
    val hasPending: Boolean,
    val updatedAt: OffsetDateTime,
) {
    val isDraft: Boolean get() = catalogVersion == 0L
    fun text(key: String): String = (values[key] as? JsonPrimitive)?.takeUnless { it is JsonNull }?.content.orEmpty()
    fun texts(key: String): List<String> = (values[key] as? JsonArray)?.map { it.jsonPrimitive.content }.orEmpty()
}

data class MediaRef(val kind: String, val path: String)

class ExerciseService(private val ctx: AdminContext) {

    suspend fun list(filter: ExerciseListFilter, limit: Int = PAGE): ExerciseList = ctx.db.read {
        val where = filterOp(filter)
        val counts = Exercises.select(Exercises.status, Exercises.id.count())
            .where { filterOp(filter.copy(status = null)) }
            .groupBy(Exercises.status)
            .associate { it[Exercises.status] to it[Exercises.id.count()] }
        val total = Exercises.selectAll().where { where }.count()
        val rows = Exercises.selectAll().where { where }
            .orderBy(Exercises.name to SortOrder.ASC, Exercises.id to SortOrder.ASC)
            .limit(limit)
            .toList()
        val thumbs = firstImages(rows.map { it[Exercises.id] })
        ExerciseList(rows.map { it.toListRow(thumbs[it[Exercises.id]]) }, total, counts)
    }

    suspend fun get(id: UUID): ExerciseEdit? = ctx.db.read { load(id, lock = false) }

    /** Published exercises for pickers (alternatives, program items): id to name, A-Z. */
    suspend fun publishedNames(): List<Pair<UUID, String>> = ctx.db.read {
        Exercises.select(Exercises.id, Exercises.name).where { Exercises.status eq RowStatus.PUBLISHED }
            .orderBy(Exercises.name to SortOrder.ASC)
            .map { it[Exercises.id] to it[Exercises.name] }
    }

    suspend fun distinctWords(): Pair<List<String>, List<String>> = ctx.db.read {
        val equipment = Exercises.select(Exercises.equipment).withDistinct().map { it[Exercises.equipment] }.sorted()
        val categories = Exercises.select(Exercises.category).withDistinct().map { it[Exercises.category] }.sorted()
        equipment to categories
    }

    /** "New exercise": a draft with [values] (all required fields). Returns its id. */
    suspend fun create(actor: Actor, values: JsonObject): UUID {
        val id = newId()
        return ctx.db.adminAction(actor, "exercise.create", "exercise", id.toString()) { entry ->
            val errors = validate(values, null)
            if (errors.isNotEmpty()) throw EditRejected(false, errors)
            val now = ctx.db.now()
            val slug = uniqueSlug(slugOf(values.str("name")))
            Exercises.insert {
                it[Exercises.id] = id
                it[Exercises.slug] = slug
                it[status] = RowStatus.DRAFT
                it[catalogVersion] = 0
                it[createdAt] = now
                it[updatedAt] = now
                writeColumns(it, values.filterKeys { key -> key != STATUS })
            }
            if (values.str(STATUS) != RowStatus.DRAFT) markForPublish(id, values.str(STATUS), now)
            entry.after = values
            id
        }
    }

    /**
     * Saves the editor form. [expectedUpdatedAt] is the version the admin opened; a newer one means someone saved in
     * between (409). Returns the keys that changed (empty = nothing to do).
     */
    suspend fun save(actor: Actor, id: UUID, form: JsonObject, expectedUpdatedAt: OffsetDateTime?): Set<String> =
        ctx.db.adminAction(actor, "exercise.update", "exercise", id.toString()) { entry ->
            val current = load(id, lock = true) ?: throw EditRejected(true, listOf("This exercise no longer exists."))
            checkFresh(current.updatedAt, expectedUpdatedAt)
            val errors = validate(form, id)
            if (errors.isNotEmpty()) throw EditRejected(false, errors)
            val changed = form.keys.filter { form[it] != current.values[it] }.toSet()
            if (STATUS in changed && form.str(STATUS) == RowStatus.HIDDEN) refuseHidingUsedExercise(id)
            if (changed.isEmpty()) return@adminAction emptySet()
            val stamp = ctx.db.nextStamp(current.updatedAt)
            if (current.isDraft) saveDraft(id, form, changed, stamp) else saveToPending(id, form, stamp)
            entry.before = JsonObject(current.values.filterKeys { it in changed })
            entry.after = JsonObject(form.filterKeys { it in changed })
            changed
        }

    /**
     * Changes the image list (upload, remove, reorder) in one locked transaction with its audit row. Same
     * draft/pending rules as [save]: a draft's media rows change at once, a published one's list goes into pending.
     */
    suspend fun changeMedia(actor: Actor, id: UUID, action: String, change: (List<MediaRef>) -> List<MediaRef>) =
        ctx.db.adminAction(actor, action, "exercise", id.toString()) { entry ->
            val current = load(id, lock = true) ?: throw EditRejected(true, listOf("This exercise no longer exists."))
            val next = change(current.media)
            entry.before = buildJsonObject { put(MEDIA, mediaJson(current.media)) }
            entry.after = buildJsonObject { put(MEDIA, mediaJson(next)) }
            setMedia(id, current, next)
        }

    suspend fun removeMedia(actor: Actor, id: UUID, path: String) =
        changeMedia(actor, id, "exercise.media_remove") { media ->
            if (media.none { it.path == path }) throw EditRejected(true, listOf("That image is no longer there."))
            media.filterNot { it.path == path }
        }

    /** Moves the image at [path] one place earlier ([up]) or later. */
    suspend fun moveMedia(actor: Actor, id: UUID, path: String, up: Boolean) =
        changeMedia(actor, id, "exercise.media_reorder") { media ->
            val from = media.indexOfFirst { it.path == path }
            val to = from + if (up) -1 else 1
            if (from < 0 || to !in media.indices) throw EditRejected(true, listOf("Reload and try again."))
            media.toMutableList().apply { add(to, removeAt(from)) }
        }

    private fun JdbcTransaction.setMedia(id: UUID, current: ExerciseEdit, media: List<MediaRef>): ExerciseEdit {
        val now = ctx.db.nextStamp(current.updatedAt)
        if (current.isDraft) {
            ExerciseMedia.deleteWhere { exerciseId eq id }
            media.forEachIndexed { index, ref ->
                ExerciseMedia.insert {
                    it[ExerciseMedia.id] = newId()
                    it[exerciseId] = id
                    it[kind] = ref.kind
                    it[objectPath] = ref.path
                    it[position] = index.toShort()
                    it[createdAt] = now
                    it[updatedAt] = now
                }
            }
            Exercises.update({ Exercises.id eq id }) { it[updatedAt] = now }
        } else {
            val published = mediaRows(id)
            val pending = currentPending(id).toMutableMap()
            if (media == published) pending.remove(MEDIA) else pending[MEDIA] = mediaJson(media)
            Exercises.update({ Exercises.id eq id }) {
                it[Exercises.pending] = JsonObject(pending).takeIf { p -> p.isNotEmpty() }
                it[updatedAt] = now
            }
        }
        return load(id, lock = false)!!
    }

    // ---- reading ----

    private fun JdbcTransaction.load(id: UUID, lock: Boolean): ExerciseEdit? {
        val query = Exercises.selectAll().where { Exercises.id eq id }
        val row = (if (lock) query.forUpdate() else query).firstOrNull() ?: return null
        val pending = row[Exercises.pending]
        val published = mediaRows(id)
        val media = pending?.get(MEDIA)?.let { parseMedia(it) } ?: published
        val values = JsonObject(columnsJson(row) + pending.orEmpty().filterKeys { it != MEDIA })
        return ExerciseEdit(
            id = id,
            slug = row[Exercises.slug],
            status = row[Exercises.status],
            catalogVersion = row[Exercises.catalogVersion],
            values = values,
            media = media,
            hasPending = pending != null,
            updatedAt = row[Exercises.updatedAt],
        )
    }

    private fun mediaRows(id: UUID): List<MediaRef> = ExerciseMedia.selectAll().where { ExerciseMedia.exerciseId eq id }
        .orderBy(ExerciseMedia.position to SortOrder.ASC)
        .map { MediaRef(it[ExerciseMedia.kind], it[ExerciseMedia.objectPath]) }

    private fun currentPending(id: UUID): JsonObject =
        Exercises.select(Exercises.pending).where { Exercises.id eq id }.single()[Exercises.pending]
            ?: JsonObject(emptyMap())

    private fun firstImages(ids: List<UUID>): Map<UUID, String> = if (ids.isEmpty()) {
        emptyMap()
    } else {
        ExerciseMedia.selectAll().where { (ExerciseMedia.exerciseId inList ids) and (ExerciseMedia.position eq 0) }
            .associate { it[ExerciseMedia.exerciseId] to it[ExerciseMedia.objectPath] }
    }

    private fun filterOp(filter: ExerciseListFilter): Op<Boolean> {
        var op: Op<Boolean> = Op.TRUE
        filter.query?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }?.let { q ->
            // ILIKE-style "contains": the trigram index (ix_exercises_name_trgm) serves the published name. A saved
            // but unpublished rename (pending's "name", the one the list shows) matches too. % and _ are escaped.
            val pattern = containsPattern(q)
            val pendingName = Exercises.pending.extract<String>("name").lowerCase()
            op = op and ((Exercises.name.lowerCase() like pattern) or (pendingName like pattern))
        }
        filter.status?.takeIf { it in Vocab.STATUSES }?.let { op = op and (Exercises.status eq it) }
        filter.split?.takeIf { it in Vocab.SPLITS }?.let { op = op and (Exercises.pplTag eq it) }
        filter.equipment?.takeIf { it.isNotBlank() }?.let { op = op and (Exercises.equipment eq it) }
        filter.level?.takeIf { it in Vocab.LEVELS }?.let { op = op and (Exercises.level eq it) }
        return op
    }

    private fun ResultRow.toListRow(thumbnail: String?): ExerciseRow {
        val pending = this[Exercises.pending]
        return ExerciseRow(
            id = this[Exercises.id],
            name = pending?.get("name")?.jsonPrimitive?.content ?: this[Exercises.name],
            split = this[Exercises.pplTag],
            bodyPart = this[Exercises.bodyPart],
            // The app's rule (CatalogRepository): primary, then secondary minus primary. Rows are cleaned on write;
            // this still covers any saved before that.
            muscles = this[Exercises.primaryMuscles].distinct().let { primary ->
                primary + (this[Exercises.secondaryMuscles].distinct() - primary.toSet())
            },
            equipment = this[Exercises.equipment],
            level = this[Exercises.level],
            status = this[Exercises.status],
            featured = this[Exercises.featured],
            hasPending = pending != null,
            thumbnail = thumbnail,
            updatedAt = this[Exercises.updatedAt],
        )
    }

    // ---- writing ----

    private fun saveDraft(id: UUID, form: JsonObject, changed: Set<String>, now: OffsetDateTime) {
        Exercises.update({ Exercises.id eq id }) {
            writeColumns(it, form.filterKeys { key -> key in changed && key != STATUS })
            it[updatedAt] = now
        }
        if (STATUS in changed || form.str(STATUS) != RowStatus.DRAFT) markForPublish(id, form.str(STATUS), now)
    }

    /** A draft goes out with the next Publish when its pending holds {"status": published|hidden}. */
    private fun markForPublish(id: UUID, status: String, now: OffsetDateTime) {
        Exercises.update({ Exercises.id eq id }) {
            it[pending] = if (status == RowStatus.DRAFT) null else buildJsonObject { put(STATUS, status) }
            it[updatedAt] = now
        }
    }

    /** pending = every form value that differs from the published column (a value set back drops out again). */
    private fun saveToPending(id: UUID, form: JsonObject, now: OffsetDateTime) {
        if (form.str(STATUS) == RowStatus.DRAFT) {
            throw EditRejected(false, listOf("A published exercise can't go back to draft; hide it instead."))
        }
        val columns = Exercises.selectAll().where { Exercises.id eq id }.single().let(::columnsJson)
        val pending = currentPending(id).toMutableMap()
        form.forEach { (key, value) -> if (value == columns[key]) pending.remove(key) else pending[key] = value }
        Exercises.update({ Exercises.id eq id }) {
            it[Exercises.pending] = JsonObject(pending).takeIf { p -> p.isNotEmpty() }
            it[updatedAt] = now
        }
    }

    private fun refuseHidingUsedExercise(id: UUID) {
        val inItems = (ProgramItems innerJoin Programs).select(Programs.name)
            .where { (ProgramItems.exerciseId eq id) and (Programs.status neq RowStatus.HIDDEN) }
            .map { it[Programs.name] }
        val inPending = Programs.select(Programs.name, Programs.pending).where { Programs.pending.isNotNull() }
            .filter { row ->
                row[Programs.pending]!![ITEMS]?.let { items ->
                    (items as? JsonArray)?.any { it.jsonObject["exercise_id"]?.jsonPrimitive?.content == id.toString() }
                } == true
            }
            .map { it[Programs.name] }
        val programs = (inItems + inPending).distinct().sorted()
        if (programs.isNotEmpty()) {
            throw EditRejected(true, listOf("Used by ${programs.joinToString()}. Remove it from these programs first."))
        }
    }

    private fun checkFresh(actual: OffsetDateTime, expected: OffsetDateTime?) {
        if (expected == null || !actual.toInstant().equals(expected.toInstant())) {
            throw EditRejected(
                true,
                listOf("Someone saved this exercise after you opened it. Reload to see their changes."),
            )
        }
    }

    private fun uniqueSlug(base: String): String {
        val taken = Exercises.select(Exercises.slug).where {
            Exercises.slug like "$base%"
        }.map { it[Exercises.slug] }.toSet()
        return generateSequence(1) { it + 1 }.map { if (it == 1) base else "$base-$it" }.first { it !in taken }
    }

    // ---- validation ----

    private fun JdbcTransaction.validate(v: JsonObject, self: UUID?): List<String> =
        validateChoices(v) + validateNumbersAndText(v) + validateAlternatives(v, self)

    /** The fixed vocabularies (CHECKs in V006) and the shape of the open word lists. */
    private fun validateChoices(v: JsonObject): List<String> = buildList {
        fun need(ok: Boolean, message: String) {
            if (!ok) add(message)
        }
        val name = v.str("name")
        need(name.isNotBlank() && name.length <= MAX_NAME, "Name is required (up to $MAX_NAME characters).")
        need(v.str("body_part") in Vocab.BODY_PARTS, "Choose a body part.")
        need(v.strOrNull("ppl_tag").let { it == null || it in Vocab.SPLITS }, "Choose a split.")
        need(v.str("level") in Vocab.LEVELS, "Choose a level.")
        need(v.strOrNull("force").let { it == null || it in Vocab.FORCES }, "Force must be push, pull or static.")
        need(
            v.strOrNull("mechanic").let { it == null || it in Vocab.MECHANICS },
            "Mechanic must be compound or isolation.",
        )
        need(Vocab.WORD.matches(v.str("equipment")), "Equipment: lower-case words, up to 40 characters.")
        need(Vocab.WORD.matches(v.str("category")), "Category: lower-case words, up to 40 characters.")
        need(v.str(STATUS) in Vocab.STATUSES, "Choose a status.")
        listOf("primary_muscles", "secondary_muscles", "contraindications").forEach { key ->
            need(v.list(key).all { Vocab.WORD.matches(it) }, "${pretty(key)}: lower-case words, comma separated.")
        }
    }

    private fun validateNumbersAndText(v: JsonObject): List<String> = buildList {
        val rest = (v["default_rest_seconds"] as? JsonPrimitive)?.content?.toIntOrNull()
        if (rest == null || rest !in 0..MAX_REST) add("Default rest must be 0-$MAX_REST seconds.")
        val met = (v["met"] as? JsonPrimitive)?.takeUnless { it is JsonNull }?.content?.toBigDecimalOrNull()
        if (met != null && (met < BigDecimal.ZERO || met > MAX_MET)) add("MET must be between 0 and $MAX_MET.")
        val steps = v.list("instructions")
        if (steps.size > MAX_STEPS || steps.any { it.length > MAX_STEP }) {
            add("Up to $MAX_STEPS steps of $MAX_STEP characters.")
        }
    }

    /** Every alternative must be a real UUID of a published exercise (anything else would break Publish later). */
    private fun validateAlternatives(v: JsonObject, self: UUID?): List<String> = buildList {
        val raw = v.list("alternative_ids")
        val alternatives = raw.mapNotNull { runCatching { UUID.fromString(it) }.getOrNull() }
        if (self != null && self in alternatives) add("An exercise can't be its own alternative.")
        val published = if (alternatives.isEmpty()) {
            0L
        } else {
            Exercises.select(Exercises.id)
                .where { (Exercises.id inList alternatives) and (Exercises.status eq RowStatus.PUBLISHED) }
                .count()
        }
        if (alternatives.size != raw.size || published != alternatives.size.toLong()) {
            add("Unknown alternative exercise.")
        }
    }

    companion object {
        const val PAGE = 100
        const val STATUS = "status"
        const val MEDIA = "media"
        const val ITEMS = "items"
        private const val MAX_NAME = 120
        private const val MAX_REST = 600
        private val MAX_MET: BigDecimal = BigDecimal("30")
        private const val MAX_STEPS = 20
        private const val MAX_STEP = 500
    }
}

// ---- JSON <-> columns (keys = the column names CatalogPublisher understands) ----

internal fun columnsJson(row: ResultRow): Map<String, JsonElement> = mapOf(
    "name" to JsonPrimitive(row[Exercises.name]),
    "body_part" to JsonPrimitive(row[Exercises.bodyPart]),
    "ppl_tag" to JsonPrimitive(row[Exercises.pplTag]),
    "primary_muscles" to strings(row[Exercises.primaryMuscles]),
    "secondary_muscles" to strings(row[Exercises.secondaryMuscles]),
    "equipment" to JsonPrimitive(row[Exercises.equipment]),
    "level" to JsonPrimitive(row[Exercises.level]),
    "category" to JsonPrimitive(row[Exercises.category]),
    "force" to JsonPrimitive(row[Exercises.force]),
    "mechanic" to JsonPrimitive(row[Exercises.mechanic]),
    "met" to JsonPrimitive(row[Exercises.met]),
    "default_rest_seconds" to JsonPrimitive(row[Exercises.defaultRestSeconds].toInt()),
    "instructions" to strings(row[Exercises.instructions]),
    "contraindications" to strings(row[Exercises.contraindications]),
    "alternative_ids" to strings(row[Exercises.alternativeIds].map { it.toString() }),
    "featured" to JsonPrimitive(row[Exercises.featured]),
    ExerciseService.STATUS to JsonPrimitive(row[Exercises.status]),
)

/** Writes validated [values] into the columns of a draft (the publisher does the same for pending, at Publish). */
internal fun writeColumns(row: UpdateBuilder<*>, values: Map<String, JsonElement>) {
    values.forEach { (key, value) ->
        val write = COLUMN_WRITERS[key] ?: error("unknown exercise field '$key'")
        write(row, value)
    }
}

private val COLUMN_WRITERS: Map<String, (UpdateBuilder<*>, JsonElement) -> Unit> = mapOf(
    "name" to { row, v -> row[Exercises.name] = v.jsonPrimitive.content },
    "body_part" to { row, v -> row[Exercises.bodyPart] = v.jsonPrimitive.content },
    "ppl_tag" to { row, v -> row[Exercises.pplTag] = v.strOrNull() },
    "primary_muscles" to { row, v -> row[Exercises.primaryMuscles] = v.list() },
    "secondary_muscles" to { row, v -> row[Exercises.secondaryMuscles] = v.list() },
    "equipment" to { row, v -> row[Exercises.equipment] = v.jsonPrimitive.content },
    "level" to { row, v -> row[Exercises.level] = v.jsonPrimitive.content },
    "category" to { row, v -> row[Exercises.category] = v.jsonPrimitive.content },
    "force" to { row, v -> row[Exercises.force] = v.strOrNull() },
    "mechanic" to { row, v -> row[Exercises.mechanic] = v.strOrNull() },
    "met" to { row, v -> row[Exercises.met] = v.strOrNull()?.toBigDecimal() },
    "default_rest_seconds" to { row, v -> row[Exercises.defaultRestSeconds] = v.jsonPrimitive.content.toShort() },
    "instructions" to { row, v -> row[Exercises.instructions] = v.list() },
    "contraindications" to { row, v -> row[Exercises.contraindications] = v.list() },
    "alternative_ids" to { row, v -> row[Exercises.alternativeIds] = v.list().map(UUID::fromString) },
    "featured" to { row, v -> row[Exercises.featured] = v.jsonPrimitive.content.toBoolean() },
)

internal fun mediaJson(media: List<MediaRef>) = JsonArray(
    media.mapIndexed { index, ref ->
        buildJsonObject {
            put("kind", ref.kind)
            put("path", ref.path)
            put("position", index)
        }
    },
)

private fun parseMedia(json: JsonElement): List<MediaRef> = json.jsonArray
    .sortedBy { it.jsonObject["position"]?.jsonPrimitive?.content?.toIntOrNull() ?: 0 }
    .map {
        MediaRef(
            it.jsonObject["kind"]?.jsonPrimitive?.content ?: "image",
            it.jsonObject.getValue("path").jsonPrimitive.content,
        )
    }

private fun strings(values: List<String>) = JsonArray(values.map(::JsonPrimitive))

private fun JsonElement.strOrNull(): String? = (this as? JsonPrimitive)?.takeUnless { it is JsonNull }?.content

private fun JsonElement.list(): List<String> = (this as? JsonArray)?.map { it.jsonPrimitive.content }.orEmpty()

internal fun JsonObject.str(key: String): String = this[key]?.strOrNull().orEmpty()

internal fun JsonObject.strOrNull(key: String): String? = this[key]?.strOrNull()?.ifEmpty { null }

internal fun JsonObject.list(key: String): List<String> = this[key]?.list().orEmpty()

/** "Barbell Bench-Press!" -> "barbell-bench-press". */
fun slugOf(name: String): String =
    name.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').take(SLUG_MAX).ifEmpty { "exercise" }

private const val SLUG_MAX = 80
