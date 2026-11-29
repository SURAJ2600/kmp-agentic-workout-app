// Exposed DSL mappings of the memory schema (V008 + V014). Health data: only MemoryStore (and the identity hooks it
// implements) may query these, always after HealthAiConsent.isCurrent in the same transaction. Never log a row's text
// or category next to a uid (an "injury" label is health data).
package app.yeahbuddy.server.memory

import app.yeahbuddy.server.identity.Users
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.jetbrains.exposed.v1.core.Table
import org.jetbrains.exposed.v1.core.java.javaUUID
import org.jetbrains.exposed.v1.javatime.timestampWithTimeZone
import org.jetbrains.exposed.v1.json.jsonb

/** memory.memories: one remembered fact. */
object Memories : Table("memory.memories") {
    val id = javaUUID("id") // UUIDv7, generated in Kotlin
    val userId = text("user_id").references(Users.id)
    val category = text("category") // MemoryCategory
    val text = text("text") // 1..300, flattened (MemoryRules.cleanText)
    val entities = array<String>("entities") // EntityVocabulary values: ["knee", "left"], ["lacks:barbell"]
    val severity = text("severity").nullable() // low | medium | high (injuries only)
    val confidence = float("confidence")
    val memorySource = text("source") // MemorySource
    val sourceMessageId = javaUUID("source_message_id").nullable() // FK companion.chat_messages, SET NULL
    val gymLabel = text("gym_label").nullable()
    val status = text("status") // active | archived
    val expiresAt = timestampWithTimeZone("expires_at").nullable()
    val revision = integer("revision")
    val userEditedAt = timestampWithTimeZone("user_edited_at").nullable()
    val archivedAt = timestampWithTimeZone("archived_at").nullable()
    val fingerprint = text("fingerprint").nullable() // Fingerprint.of(uid, text); null only before V014's backfill
    val createdAt = timestampWithTimeZone("created_at")
    val updatedAt = timestampWithTimeZone("updated_at")

    override val primaryKey = PrimaryKey(id)

    const val STATUS_ACTIVE = "active"
    const val STATUS_ARCHIVED = "archived"
}

/** memory.memory_events: one row per change. Append-only for the app; erased with its memory or account (E3). */
object MemoryEvents : Table("memory.memory_events") {
    val id = javaUUID("id") // UUIDv7; the memory card's id
    val userId = text("user_id").references(Users.id)
    val memoryId = javaUUID("memory_id").references(Memories.id)
    val action = text("action") // MemoryAction
    val actor = text("actor") // Actor.wire
    val sourceMessageId = javaUUID("source_message_id").nullable()
    val undoes = javaUUID("undoes").nullable()
    val before = jsonb<JsonObject>("before", Json).nullable() // the memory before this change
    val createdAt = timestampWithTimeZone("created_at")

    override val primaryKey = PrimaryKey(id)
}

/** memory.forgotten: "the user removed this" markers. No text: a fingerprint and a topic only. */
object Forgotten : Table("memory.forgotten") {
    val id = javaUUID("id")
    val userId = text("user_id").references(Users.id)
    val fingerprint = text("fingerprint")
    val topic = text("topic") // Fingerprint.topic(category, entities)
    val reason = text("reason") // deleted | undone | cleared
    val createdAt = timestampWithTimeZone("created_at")

    override val primaryKey = PrimaryKey(id)

    const val REASON_DELETED = "deleted"
    const val REASON_UNDONE = "undone"
    const val REASON_CLEARED = "cleared"
}

/** memory.consolidation_state: how far the nightly job has read [userId]'s chat. */
object ConsolidationState : Table("memory.consolidation_state") {
    val userId = text("user_id").references(Users.id)
    val consolidatedUntil = timestampWithTimeZone("consolidated_until")
    val leaseUntil = timestampWithTimeZone("lease_until").nullable()
    val lastOutcome = text("last_outcome").nullable()
    val createdAt = timestampWithTimeZone("created_at")
    val updatedAt = timestampWithTimeZone("updated_at")

    override val primaryKey = PrimaryKey(userId)
}

/** memory_events.action values. */
object MemoryAction {
    const val CREATED = "created"
    const val UPDATED = "updated"
    const val FORGOTTEN = "forgotten"
    const val RESTORED = "restored"
    const val MERGED = "merged"
    const val EXPIRED = "expired"
    const val UNDONE = "undone"
}

/** Who made a change (memory_events.actor). */
enum class Actor(val wire: String) {
    COMPANION("companion"),
    CONSOLIDATION("consolidation"),
    USER("user"),
    ONBOARDING("onboarding"),
    SYSTEM("system"),
}
