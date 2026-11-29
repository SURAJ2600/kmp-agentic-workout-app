// Exposed DSL mapping of the companion schema (V012__companion.sql, V015 coach styles). Flyway owns the schema; these
// objects only describe it for queries (run as app_api). Enum-like columns are plain strings (text + CHECK in SQL).
package app.yeahbuddy.server.companion

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.jetbrains.exposed.v1.core.Table
import org.jetbrains.exposed.v1.core.java.javaUUID
import org.jetbrains.exposed.v1.javatime.timestampWithTimeZone
import org.jetbrains.exposed.v1.json.jsonb

object PersonaPresets : Table("companion.persona_presets") {
    val id = javaUUID("id")
    val key = text("key")
    val name = text("name")
    val description = text("description")
    val systemPrompt = text("system_prompt")
    val sampleLine = text("sample_line") // the setup preview; sample_lines (M10) is no longer read
    val position = short("position") // list order
    val active = bool("active")
    val version = integer("version")
    val updatedBy = javaUUID("updated_by").nullable()
    val createdAt = timestampWithTimeZone("created_at")
    val updatedAt = timestampWithTimeZone("updated_at")

    override val primaryKey = PrimaryKey(id)
}

object Companions : Table("companion.companions") {
    val userId = text("user_id")
    val name = text("name")
    val emoji = text("emoji")
    val personaPresetId = javaUUID("persona_preset_id")
    val createdAt = timestampWithTimeZone("created_at")
    val updatedAt = timestampWithTimeZone("updated_at")

    override val primaryKey = PrimaryKey(userId)
}

object ChatMessages : Table("companion.chat_messages") {
    val id = javaUUID("id") // user message: made on the phone; reply: UUIDv7 made here
    val userId = text("user_id")
    val role = text("role") // user | assistant | system_notice
    val kind = text("kind") // chat | proactive | voice_log | photo
    val content = text("content")
    val contentHash = text("content_hash").nullable() // SHA-256 hex of a user message's content
    val replyToId = javaUUID("reply_to_id").nullable()
    val status = text("status") // streaming | complete | failed | blocked
    val errorCode = text("error_code").nullable()
    val creditsCharged = integer("credits_charged")
    val personaVersion = integer("persona_version").nullable()
    val createdAt = timestampWithTimeZone("created_at")
    val updatedAt = timestampWithTimeZone("updated_at")

    override val primaryKey = PrimaryKey(id)

    /** The CHECK on content (a reply longer than this is cut). */
    const val CONTENT_MAX = 8000
}

object Cards : Table("companion.cards") {
    val id = javaUUID("id")
    val userId = text("user_id")
    val messageId = javaUUID("message_id")
    val type = text("type") // plan
    val payload = jsonb<JsonObject>("payload", Json) // PlanCardDto as built by our code
    val status = text("status") // proposed | started | dismissed
    val workoutId = javaUUID("workout_id").nullable()
    val createdAt = timestampWithTimeZone("created_at")
    val updatedAt = timestampWithTimeZone("updated_at")

    override val primaryKey = PrimaryKey(id)
}

object MessageReports : Table("companion.message_reports") {
    val id = javaUUID("id")
    val messageId = javaUUID("message_id")
    val userId = text("user_id")
    val reason = text("reason")
    val comment = text("comment").nullable()
    val reviewStatus = text("review_status") // open | reviewed | actioned
    val createdAt = timestampWithTimeZone("created_at")
    val updatedAt = timestampWithTimeZone("updated_at")

    override val primaryKey = PrimaryKey(id)
}

/** The summary of older messages (filled by memory upkeep); only a companion reset touches it here. */
object ConversationSummaries : Table("companion.conversation_summaries") {
    val userId = text("user_id")

    override val primaryKey = PrimaryKey(userId)
}

object CompanionSettingsTable : Table("companion.settings") {
    val id = bool("id")
    val messagesPerMinute = integer("messages_per_minute")
    val maxModelCalls = integer("max_model_calls")
    val historyMessages = integer("history_messages")

    override val primaryKey = PrimaryKey(id)
}
