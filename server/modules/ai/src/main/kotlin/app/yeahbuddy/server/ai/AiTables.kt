// Exposed DSL mapping of the AI gateway schema (V011__ai_gateway.sql), shared with the admin service. Flyway owns the
// schema; these objects only describe it for queries. Enum-like columns are plain strings (text + CHECK in SQL).
// Money is micro-dollars in bigint (1 USD = 1_000_000 micros).
package app.yeahbuddy.server.ai

import org.jetbrains.exposed.v1.core.Table
import org.jetbrains.exposed.v1.core.java.javaUUID
import org.jetbrains.exposed.v1.javatime.date
import org.jetbrains.exposed.v1.javatime.timestampWithTimeZone

object ModelPrices : Table("ai.model_prices") {
    val model = text("model") // OpenRouter id, e.g. "google/gemini-3-flash"
    val inputMicrosPerMtok = long("input_micros_per_mtok")
    val outputMicrosPerMtok = long("output_micros_per_mtok")
    val imageMicros = long("image_micros")
    val priceSource = text("source") // openrouter_sync | manual (`source` is taken by Table)
    val createdAt = timestampWithTimeZone("created_at")
    val updatedAt = timestampWithTimeZone("updated_at")

    override val primaryKey = PrimaryKey(model)
}

object ModelRoutes : Table("ai.model_routes") {
    val task = text("task") // AiTask.wire
    val primaryModel = text("primary_model").references(ModelPrices.model)
    val fallbackModel = text("fallback_model").references(ModelPrices.model).nullable()
    val maxOutputTokens = integer("max_output_tokens")
    val maxCostMicros = long("max_cost_micros")
    val enabled = bool("enabled")
    val updatedBy = javaUUID("updated_by").nullable()
    val createdAt = timestampWithTimeZone("created_at")
    val updatedAt = timestampWithTimeZone("updated_at")

    override val primaryKey = PrimaryKey(task)
}

/** One row per model attempt; append-only (a trigger rejects UPDATE/DELETE/TRUNCATE). Never prompt or reply text. */
object AiCalls : Table("ai.ai_calls") {
    val id = javaUUID("id") // UUIDv7, generated in Kotlin
    val userId = text("user_id").nullable()
    val task = text("task")
    val model = text("model")
    val attempt = short("attempt") // 1 = primary, 2 = fallback
    val provider = text("provider").nullable()
    val generationId = text("generation_id").nullable()
    val requestId = text("request_id").nullable()
    val messageId = javaUUID("message_id").nullable()
    val inputTokens = integer("input_tokens")
    val outputTokens = integer("output_tokens")
    val cachedInputTokens = integer("cached_input_tokens") // V013: part of input_tokens read from the prompt cache
    val cacheWriteTokens = integer("cache_write_tokens") // V013: part of input_tokens written to the prompt cache
    val imageCount = short("image_count")
    val costMicros = long("cost_micros")
    val costSource = text("cost_source") // provider | estimated | none
    val creditsCharged = integer("credits_charged")
    val billedTo = text("billed_to") // user | system
    val latencyMs = integer("latency_ms").nullable()
    val firstTokenMs = integer("first_token_ms").nullable()
    val finishReason = text("finish_reason").nullable() // stop | length | tool_calls | content_filter | error
    val status = text("status") // ok | error | timeout | blocked | cancelled
    val errorCode = text("error_code").nullable() // ^[a-z0-9_]{1,40}$, null exactly when status = ok
    val createdAt = timestampWithTimeZone("created_at")

    override val primaryKey = PrimaryKey(id)
}

/** `is_off = true` means switched OFF. Keys: all | companion | task:<wire> | model:<id>. */
object KillSwitchRows : Table("ai.kill_switches") {
    val key = text("key")
    val isOff = bool("is_off")
    val reason = text("reason").nullable()
    val updatedBy = javaUUID("updated_by").nullable()
    val createdAt = timestampWithTimeZone("created_at")
    val updatedAt = timestampWithTimeZone("updated_at")

    override val primaryKey = PrimaryKey(key)
}

/** Single row (id is always true). A null hard limit means essential tasks (chat) are never blocked. */
object SpendSettings : Table("ai.spend_settings") {
    val id = bool("id")
    val softLimitMicros = long("soft_limit_micros")
    val hardLimitMicros = long("hard_limit_micros").nullable()
    val updatedBy = javaUUID("updated_by").nullable()
    val createdAt = timestampWithTimeZone("created_at")
    val updatedAt = timestampWithTimeZone("updated_at")

    override val primaryKey = PrimaryKey(id)
}

/** Global spend per UTC day: settled cost plus money held by calls still running. */
object SpendDays : Table("ai.spend_days") {
    val day = date("day")
    val spentMicros = long("spent_micros")
    val reservedMicros = long("reserved_micros")
    val createdAt = timestampWithTimeZone("created_at")
    val updatedAt = timestampWithTimeZone("updated_at")

    override val primaryKey = PrimaryKey(day)
}
