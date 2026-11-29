// The program editor's rules (s-prog, s-prog-ed). Decision 6: one row per variant (gym / home dumbbells /
// bodyweight); "sibling" rows share name + split + level and show up as tabs. Same draft/pending model as exercises:
// a draft's columns and items change directly; a published program's changes wait in pending ("items" replaces its
// item rows at Publish). Items may only use exercises that are published now; sets 1-10, rep max >= rep min.
package app.yeahbuddy.server.admin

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
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.core.like
import org.jetbrains.exposed.v1.jdbc.JdbcTransaction
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.select
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.update
import java.time.OffsetDateTime
import java.util.UUID

object ProgramVocab {
    val SPLITS = listOf("push", "pull", "legs", "upper", "lower", "full_body")
    val LEVELS = listOf("beginner", "intermediate")
    val LOCATIONS = listOf("full_gym", "home_dumbbells", "bodyweight")
}

data class ProgramItem(val exerciseId: UUID, val sets: Int, val repMin: Int, val repMax: Int, val restSeconds: Int?)

data class Variant(val id: UUID, val location: String, val status: String, val items: Int, val hasPending: Boolean)

data class ProgramFamily(val name: String, val split: String, val level: String, val variants: List<Variant>)

data class ProgramEdit(
    val id: UUID,
    val status: String,
    val catalogVersion: Long,
    val values: JsonObject,
    val items: List<ProgramItem>,
    val hasPending: Boolean,
    val updatedAt: OffsetDateTime,
    val siblings: List<Variant>,
) {
    val isDraft: Boolean get() = catalogVersion == 0L
    fun text(key: String): String = values.str(key)
}

class ProgramService(private val ctx: AdminContext) {

    suspend fun families(level: String?, status: String?): List<ProgramFamily> = ctx.db.read {
        val itemCounts = ProgramItems.select(ProgramItems.programId).toList().groupingBy {
            it[ProgramItems.programId]
        }.eachCount()
        Programs.selectAll()
            .orderBy(Programs.name to SortOrder.ASC)
            .filter {
                (level == null || it[Programs.level] == level) &&
                    (status == null || it[Programs.status] == status)
            }
            .groupBy { Triple(it[Programs.name], it[Programs.split], it[Programs.level]) }
            .map { (key, rows) ->
                ProgramFamily(
                    key.first,
                    key.second,
                    key.third,
                    rows.map {
                        it.toVariant(itemCounts[it[Programs.id]] ?: 0)
                    },
                )
            }
    }

    suspend fun get(id: UUID): ProgramEdit? = ctx.db.read { load(id, lock = false) }

    suspend fun create(actor: Actor, name: String, split: String, level: String, location: String): UUID {
        val id = newId()
        val values = buildJsonObject {
            put("name", name.trim())
            put("split", split)
            put("level", level)
            put("location_type", location)
            put("description", JsonNull)
            put(STATUS, RowStatus.DRAFT)
        }
        return ctx.db.adminAction(actor, "program.create", "program", id.toString()) { entry ->
            val errors = validateMeta(values)
            if (errors.isNotEmpty()) throw EditRejected(false, errors)
            val now = ctx.db.now()
            Programs.insert {
                it[Programs.id] = id
                it[slug] = uniqueSlug(slugOf("$name-$location"))
                it[Programs.name] = values.str("name")
                it[Programs.split] = split
                it[Programs.level] = level
                it[locationType] = location
                it[status] = RowStatus.DRAFT
                it[catalogVersion] = 0
                it[createdAt] = now
                it[updatedAt] = now
            }
            entry.after = values
            id
        }
    }

    /** A new draft variant next to [id] (same name, split, level, description) for another location. */
    suspend fun addVariant(actor: Actor, id: UUID, location: String): UUID {
        val source = get(id) ?: throw EditRejected(true, listOf("This program no longer exists."))
        if (source.siblings.any { it.location == location }) throw EditRejected(true, listOf("That variant exists."))
        return create(actor, source.text("name"), source.text("split"), source.text("level"), location)
    }

    suspend fun save(
        actor: Actor,
        id: UUID,
        form: JsonObject,
        items: List<ProgramItem>,
        expectedUpdatedAt: OffsetDateTime?,
    ): Set<String> = ctx.db.adminAction(actor, "program.update", "program", id.toString()) { entry ->
        val current = load(id, lock = true) ?: throw EditRejected(true, listOf("This program no longer exists."))
        if (expectedUpdatedAt == null || !current.updatedAt.toInstant().equals(expectedUpdatedAt.toInstant())) {
            throw EditRejected(
                true,
                listOf("Someone saved this program after you opened it. Reload to see their changes."),
            )
        }
        val errors = validateMeta(form) + validateItems(items, form.str(STATUS))
        if (errors.isNotEmpty()) throw EditRejected(false, errors)
        val changed = form.keys.filter { form[it] != current.values[it] }.toMutableSet()
        if (items != current.items) changed += ITEMS
        if (changed.isEmpty()) return@adminAction emptySet()
        val now = ctx.db.nextStamp(current.updatedAt)
        if (current.isDraft) {
            Programs.update({ Programs.id eq id }) {
                writeProgramColumns(it, form)
                it[pending] =
                    form.str(STATUS).takeIf { s ->
                        s != RowStatus.DRAFT
                    }?.let { s -> buildJsonObject { put(STATUS, s) } }
                it[updatedAt] = now
            }
            if (ITEMS in changed) replaceItemRows(id, items, now)
        } else {
            if (form.str(STATUS) == RowStatus.DRAFT) {
                throw EditRejected(false, listOf("A published program can't go back to draft; hide it instead."))
            }
            val published = Programs.selectAll().where { Programs.id eq id }.single().let(::programColumns)
            val publishedItems = itemRows(id)
            val pending = buildMap<String, JsonElement> {
                form.forEach { (key, value) -> if (value != published[key]) put(key, value) }
                if (items != publishedItems) put(ITEMS, itemsJson(items))
            }
            Programs.update({ Programs.id eq id }) {
                it[Programs.pending] = JsonObject(pending).takeIf { p -> p.isNotEmpty() }
                it[updatedAt] = now
            }
        }
        val before = current.values + (ITEMS to itemsJson(current.items))
        val after = form + (ITEMS to itemsJson(items))
        entry.before = JsonObject(before.filterKeys { it in changed })
        entry.after = JsonObject(after.filterKeys { it in changed })
        changed
    }

    private fun JdbcTransaction.load(id: UUID, lock: Boolean): ProgramEdit? {
        val query = Programs.selectAll().where { Programs.id eq id }
        val row = (if (lock) query.forUpdate() else query).firstOrNull() ?: return null
        val pending = row[Programs.pending]
        val items = pending?.get(ITEMS)?.let(::parseItems) ?: itemRows(id)
        val siblings = Programs.selectAll()
            .where {
                (Programs.name eq row[Programs.name]) and (Programs.split eq row[Programs.split]) and
                    (Programs.level eq row[Programs.level])
            }
            .map { sibling -> sibling.toVariant(0) }
            .sortedBy { ProgramVocab.LOCATIONS.indexOf(it.location) }
        return ProgramEdit(
            id = id,
            status = row[Programs.status],
            catalogVersion = row[Programs.catalogVersion],
            values = JsonObject(programColumns(row) + pending.orEmpty().filterKeys { it != ITEMS }),
            items = items,
            hasPending = pending != null,
            updatedAt = row[Programs.updatedAt],
            siblings = siblings,
        )
    }

    private fun itemRows(id: UUID): List<ProgramItem> = ProgramItems.selectAll().where { ProgramItems.programId eq id }
        .orderBy(ProgramItems.position to SortOrder.ASC)
        .map {
            ProgramItem(
                it[ProgramItems.exerciseId],
                it[ProgramItems.sets].toInt(),
                it[ProgramItems.repMin].toInt(),
                it[ProgramItems.repMax].toInt(),
                it[ProgramItems.restSeconds]?.toInt(),
            )
        }

    private fun replaceItemRows(id: UUID, items: List<ProgramItem>, now: OffsetDateTime) {
        ProgramItems.deleteWhere { programId eq id }
        items.forEachIndexed { index, item ->
            ProgramItems.insert {
                it[ProgramItems.id] = newId()
                it[programId] = id
                it[exerciseId] = item.exerciseId
                it[position] = index.toShort()
                it[sets] = item.sets.toShort()
                it[repMin] = item.repMin.toShort()
                it[repMax] = item.repMax.toShort()
                it[restSeconds] = item.restSeconds?.toShort()
                it[createdAt] = now
                it[updatedAt] = now
            }
        }
    }

    private fun validateMeta(v: JsonObject): List<String> = buildList {
        val name = v.str("name")
        if (name.isBlank() || name.length > MAX_NAME) add("Name is required (up to $MAX_NAME characters).")
        if (v.str("split") !in ProgramVocab.SPLITS) add("Choose a split.")
        if (v.str("level") !in ProgramVocab.LEVELS) add("Level must be beginner or intermediate.")
        if (v.str("location_type") !in ProgramVocab.LOCATIONS) add("Choose a variant.")
        if (v.str(STATUS) !in Vocab.STATUSES) add("Choose a status.")
        if (v.str("description").length > MAX_DESCRIPTION) add("Description: up to $MAX_DESCRIPTION characters.")
    }

    private fun validateItems(items: List<ProgramItem>, status: String): List<String> = buildList {
        if (items.isEmpty() && status != RowStatus.DRAFT) add("Add at least one exercise before publishing.")
        if (items.size > MAX_ITEMS) add("Up to $MAX_ITEMS exercises.")
        items.forEachIndexed { index, item ->
            val n = index + 1
            if (item.sets !in 1..MAX_SETS) add("#$n: sets must be 1-$MAX_SETS.")
            if (item.repMin !in 1..MAX_REPS || item.repMax !in 1..MAX_REPS) add("#$n: reps must be 1-$MAX_REPS.")
            if (item.repMax < item.repMin) add("#$n: rep max must be at least rep min.")
            if (item.restSeconds != null && item.restSeconds !in 0..MAX_REST) add("#$n: rest must be 0-$MAX_REST s.")
        }
        val ids = items.map { it.exerciseId }.distinct()
        if (ids.isNotEmpty()) {
            // Published now AND staying published: a status waiting in pending (e.g. hidden) wins at the next Publish.
            val published = Exercises.select(Exercises.id, Exercises.pending)
                .where { (Exercises.id inList ids) and (Exercises.status eq RowStatus.PUBLISHED) }
                .filter { row ->
                    val pendingStatus = row[Exercises.pending]?.get(STATUS)?.jsonPrimitive?.contentOrNull
                    pendingStatus == null || pendingStatus == RowStatus.PUBLISHED
                }
                .map { it[Exercises.id] }.toSet()
            if (ids.any { it !in published }) add("Programs can only use published exercises.")
        }
    }

    private fun uniqueSlug(base: String): String {
        val taken = Programs.select(Programs.slug).where {
            Programs.slug like "$base%"
        }.map { it[Programs.slug] }.toSet()
        return generateSequence(1) { it + 1 }.map { if (it == 1) base else "$base-$it" }.first { it !in taken }
    }

    private fun ResultRow.toVariant(items: Int) = Variant(
        this[Programs.id],
        this[Programs.locationType],
        this[Programs.status],
        items,
        this[Programs.pending] != null,
    )

    companion object {
        const val STATUS = "status"
        const val ITEMS = "items"
        private const val MAX_NAME = 120
        private const val MAX_DESCRIPTION = 1000
        private const val MAX_ITEMS = 20
        private const val MAX_SETS = 10
        private const val MAX_REPS = 100
        private const val MAX_REST = 600
    }
}

private fun programColumns(row: ResultRow): Map<String, JsonElement> = mapOf(
    "name" to JsonPrimitive(row[Programs.name]),
    "split" to JsonPrimitive(row[Programs.split]),
    "level" to JsonPrimitive(row[Programs.level]),
    "location_type" to JsonPrimitive(row[Programs.locationType]),
    "description" to JsonPrimitive(row[Programs.description]),
    ProgramService.STATUS to JsonPrimitive(row[Programs.status]),
)

private fun writeProgramColumns(row: org.jetbrains.exposed.v1.core.statements.UpdateBuilder<*>, v: JsonObject) {
    row[Programs.name] = v.str("name")
    row[Programs.split] = v.str("split")
    row[Programs.level] = v.str("level")
    row[Programs.locationType] = v.str("location_type")
    row[Programs.description] = v.strOrNull("description")
}

internal fun itemsJson(items: List<ProgramItem>) = JsonArray(
    items.mapIndexed { index, item ->
        buildJsonObject {
            put("exercise_id", item.exerciseId.toString())
            put("position", index)
            put("sets", item.sets)
            put("rep_min", item.repMin)
            put("rep_max", item.repMax)
            put("rest_seconds", item.restSeconds)
        }
    },
)

private fun parseItems(json: JsonElement): List<ProgramItem> = json.jsonArray
    .map { it.jsonObject }
    .sortedBy { it["position"]?.jsonPrimitive?.intOrNull ?: 0 }
    .map {
        ProgramItem(
            UUID.fromString(it.getValue("exercise_id").jsonPrimitive.content),
            it.getValue("sets").jsonPrimitive.int,
            it.getValue("rep_min").jsonPrimitive.int,
            it.getValue("rep_max").jsonPrimitive.int,
            it["rest_seconds"]?.jsonPrimitive?.intOrNull,
        )
    }
