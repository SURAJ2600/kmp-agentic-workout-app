// The gateway's reads and writes outside money: which models serve a task (model_routes + their prices) and one
// ai_calls row per model attempt. Runs as app_api, which may only SELECT config tables and SELECT/INSERT ai_calls.
// Like a Room DAO: short transactions on the IO pool, never held open across a model call (pool of 5).
package app.yeahbuddy.server.ai

import app.yeahbuddy.server.core.db.readCommitted
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll
import java.util.UUID
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import kotlin.uuid.toJavaUuid

/** A model's price (ai.model_prices), micros per million tokens. */
data class ModelPrice(
    val model: String,
    val inputMicrosPerMtok: Long,
    val outputMicrosPerMtok: Long,
    val imageMicros: Long,
)

/** Which models serve a task. A disabled route means the task is switched off by config ("task_disabled"). */
data class AiRoute(
    val task: AiTask,
    val primary: ModelPrice,
    val fallback: ModelPrice?,
    val maxOutputTokens: Int,
    val maxCostMicros: Long,
    val enabled: Boolean,
)

enum class CostSource(val wire: String) { PROVIDER("provider"), ESTIMATED("estimated"), NONE("none") }

enum class CallStatus(val wire: String) {
    OK("ok"),
    ERROR("error"),
    TIMEOUT("timeout"),
    BLOCKED("blocked"),
    CANCELLED("cancelled"),
}

/**
 * One ai.ai_calls row (one model attempt). [errorCode] is a short code like `model_unavailable`, never provider text
 * (error bodies can echo the prompt); the DB rejects anything but `^[a-z0-9_]{1,40}$`, and null exactly when OK.
 */
data class AiCallRow(
    val id: UUID = newCallId(),
    val userId: String?,
    val task: AiTask,
    val model: String,
    val attempt: Int,
    val billedTo: BilledTo,
    val status: CallStatus,
    val errorCode: String? = null,
    val provider: String? = null,
    val generationId: String? = null,
    val requestId: String? = null,
    val messageId: UUID? = null,
    val inputTokens: Int = 0,
    val outputTokens: Int = 0,
    val cachedInputTokens: Int = 0,
    val cacheWriteTokens: Int = 0,
    val imageCount: Int = 0,
    val costMicros: Long = 0,
    val costSource: CostSource = CostSource.NONE,
    val creditsCharged: Int = 0,
    val latencyMs: Int? = null,
    val firstTokenMs: Int? = null,
    val finishReason: FinishReason? = null,
)

/** UUIDv7: time-ordered, so new rows land at the end of the index (DB design: ids are generated in Kotlin). */
@OptIn(ExperimentalUuidApi::class)
fun newCallId(): UUID = Uuid.generateV7().toJavaUuid()

/** DB value of a finish reason: the enum name in lower case (stop, length, tool_calls, ...). */
val FinishReason.wire: String get() = name.lowercase()

class AiRepository(private val db: Database) {

    /** The route for [task] with both models' prices, or null when no route is configured. */
    suspend fun route(task: AiTask): AiRoute? = db.readCommitted {
        ModelRoutes.selectAll().where { ModelRoutes.task eq task.wire }.singleOrNull()?.let { row ->
            val models = listOfNotNull(row[ModelRoutes.primaryModel], row[ModelRoutes.fallbackModel])
            val prices = ModelPrices.selectAll().where { ModelPrices.model inList models }
                .associate { it[ModelPrices.model] to it.toPrice() }
            AiRoute(
                task = task,
                primary = prices.getValue(row[ModelRoutes.primaryModel]),
                fallback = row[ModelRoutes.fallbackModel]?.let(prices::getValue),
                maxOutputTokens = row[ModelRoutes.maxOutputTokens],
                maxCostMicros = row[ModelRoutes.maxCostMicros],
                enabled = row[ModelRoutes.enabled],
            )
        }
    }

    /** Appends one attempt row; created_at is the DB's now(). */
    suspend fun insertCall(call: AiCallRow) {
        db.readCommitted {
            AiCalls.insert {
                it[id] = call.id
                it[userId] = call.userId
                it[task] = call.task.wire
                it[model] = call.model
                it[attempt] = call.attempt.toShort()
                it[provider] = call.provider
                it[generationId] = call.generationId
                it[requestId] = call.requestId
                it[messageId] = call.messageId
                it[inputTokens] = call.inputTokens
                it[outputTokens] = call.outputTokens
                it[cachedInputTokens] = call.cachedInputTokens
                it[cacheWriteTokens] = call.cacheWriteTokens
                it[imageCount] = call.imageCount.toShort()
                it[costMicros] = call.costMicros
                it[costSource] = call.costSource.wire
                it[creditsCharged] = call.creditsCharged
                it[billedTo] = call.billedTo.wire
                it[latencyMs] = call.latencyMs
                it[firstTokenMs] = call.firstTokenMs
                it[finishReason] = call.finishReason?.wire
                it[status] = call.status.wire
                it[errorCode] = call.errorCode
            }
        }
    }

    private fun ResultRow.toPrice() = ModelPrice(
        model = this[ModelPrices.model],
        inputMicrosPerMtok = this[ModelPrices.inputMicrosPerMtok],
        outputMicrosPerMtok = this[ModelPrices.outputMicrosPerMtok],
        imageMicros = this[ModelPrices.imageMicros],
    )
}
