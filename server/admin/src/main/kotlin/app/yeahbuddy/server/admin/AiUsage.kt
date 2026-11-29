// s-usage data: one ai.ai_calls row per model attempt (numbers only: the table has no prompt or reply column).
// Today's stats are for the UTC day; chat latency p50/p95 come from Postgres' percentile_cont. The log is newest
// first, 50 rows a page, "Load older" by keyset (created_at, id) so paging stays fast however big the table gets.
// User ids are masked (u_8fK2…Qa91): enough to tell rows apart, not enough to look a person up from a screenshot.
package app.yeahbuddy.server.admin

import app.yeahbuddy.server.ai.AiCalls
import app.yeahbuddy.server.ai.AiTask
import app.yeahbuddy.server.ai.CallStatus
import app.yeahbuddy.server.ai.ModelPrices
import org.jetbrains.exposed.v1.core.Op
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.count
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.greaterEq
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.core.less
import org.jetbrains.exposed.v1.core.max
import org.jetbrains.exposed.v1.core.or
import org.jetbrains.exposed.v1.core.statements.StatementType
import org.jetbrains.exposed.v1.core.sum
import org.jetbrains.exposed.v1.javatime.JavaOffsetDateTimeColumnType
import org.jetbrains.exposed.v1.jdbc.JdbcTransaction
import org.jetbrains.exposed.v1.jdbc.select
import org.jetbrains.exposed.v1.jdbc.selectAll
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

/** The Result filter: what an attempt ended as. */
enum class UsageResult(val wire: String, val label: String) {
    OK("ok", "ok"),
    FALLBACK("fallback", "fallback ok"),
    ERROR("error", "error or timeout"),
    BLOCKED("blocked", "blocked or refused"),
    CANCELLED("cancelled", "cancelled"),
    ;

    companion object {
        fun of(wire: String?): UsageResult? = entries.firstOrNull { it.wire == wire }
    }
}

/** Keyset cursor: the last row shown (created_at, id); the next page starts strictly after it. */
data class UsageCursor(val at: OffsetDateTime, val id: UUID)

data class UsageFilter(
    val task: AiTask? = null,
    val model: String? = null,
    val result: UsageResult? = null,
    val from: LocalDate? = null,
    val to: LocalDate? = null,
    val before: UsageCursor? = null,
)

data class UsageRow(
    val id: UUID,
    val at: OffsetDateTime,
    val userId: String?,
    val task: String,
    val model: String,
    val attempt: Int,
    val inputTokens: Int,
    val outputTokens: Int,
    val cachedInputTokens: Int,
    val costMicros: Long,
    val latencyMs: Int?,
    val status: String,
    val errorCode: String?,
)

/** Today (UTC). [p50Ms]/[p95Ms] = latency of successful chat attempts; null when there were none. */
data class UsageStats(
    val callsByTask: Map<String, Long>,
    val costMicros: Long,
    val p50Ms: Double?,
    val p95Ms: Double?,
    val firstAttempts: Long,
    val fallbacks: Long,
    val lastFallbackAt: OffsetDateTime?,
) {
    val calls: Long get() = callsByTask.values.sum()
}

class AiUsageService(private val ctx: AdminContext) {

    suspend fun page(filter: UsageFilter, size: Int = PAGE): List<UsageRow> = ctx.db.read {
        AiCalls.selectAll()
            .where { where(filter) }
            .orderBy(AiCalls.createdAt to SortOrder.DESC, AiCalls.id to SortOrder.DESC)
            .limit(size)
            .map {
                UsageRow(
                    id = it[AiCalls.id],
                    at = it[AiCalls.createdAt],
                    userId = it[AiCalls.userId],
                    task = it[AiCalls.task],
                    model = it[AiCalls.model],
                    attempt = it[AiCalls.attempt].toInt(),
                    inputTokens = it[AiCalls.inputTokens],
                    outputTokens = it[AiCalls.outputTokens],
                    cachedInputTokens = it[AiCalls.cachedInputTokens],
                    costMicros = it[AiCalls.costMicros],
                    latencyMs = it[AiCalls.latencyMs],
                    status = it[AiCalls.status],
                    errorCode = it[AiCalls.errorCode],
                )
            }
    }

    suspend fun today(): UsageStats = ctx.db.read {
        val start = LocalDate.ofInstant(ctx.db.clock.instant(), ZoneOffset.UTC).atStartOfDay().atOffset(ZoneOffset.UTC)
        val end = start.plusDays(1)
        val today = (AiCalls.createdAt greaterEq start) and (AiCalls.createdAt less end)
        val calls = AiCalls.id.count()
        val cost = AiCalls.costMicros.sum()
        val byTask = AiCalls.select(AiCalls.task, calls, cost).where { today }.groupBy(AiCalls.task).toList()
        val last = AiCalls.createdAt.max()
        val byAttempt = AiCalls.select(AiCalls.attempt, calls, last).where { today }.groupBy(AiCalls.attempt)
            .associate { it[AiCalls.attempt].toInt() to (it[calls] to it[last]) }
        val (p50, p95) = chatLatency(start, end)
        UsageStats(
            callsByTask = byTask.associate { it[AiCalls.task] to it[calls] },
            costMicros = byTask.sumOf { it[cost] ?: 0L },
            p50Ms = p50,
            p95Ms = p95,
            firstAttempts = byAttempt[1]?.first ?: 0,
            fallbacks = byAttempt[2]?.first ?: 0,
            lastFallbackAt = byAttempt[2]?.second,
        )
    }

    /** The Model filter offers the priced models. */
    suspend fun models(): List<String> = ctx.db.read {
        ModelPrices.select(ModelPrices.model).orderBy(ModelPrices.model to SortOrder.ASC).map { it[ModelPrices.model] }
    }

    private fun where(filter: UsageFilter): Op<Boolean> {
        var op: Op<Boolean> = Op.TRUE
        filter.task?.let { op = op and (AiCalls.task eq it.wire) }
        filter.model?.let { op = op and (AiCalls.model eq it) }
        filter.result?.let { op = op and resultOp(it) }
        filter.from?.let { op = op and (AiCalls.createdAt greaterEq it.atStartOfDay().atOffset(ZoneOffset.UTC)) }
        filter.to?.let { op = op and (AiCalls.createdAt less it.plusDays(1).atStartOfDay().atOffset(ZoneOffset.UTC)) }
        filter.before?.let { c ->
            op = op and ((AiCalls.createdAt less c.at) or ((AiCalls.createdAt eq c.at) and (AiCalls.id less c.id)))
        }
        return op
    }

    private fun resultOp(result: UsageResult): Op<Boolean> = when (result) {
        UsageResult.OK -> (AiCalls.status eq CallStatus.OK.wire) and (AiCalls.attempt eq FIRST)
        UsageResult.FALLBACK -> (AiCalls.status eq CallStatus.OK.wire) and (AiCalls.attempt eq SECOND)
        UsageResult.ERROR -> AiCalls.status inList listOf(CallStatus.ERROR.wire, CallStatus.TIMEOUT.wire)
        UsageResult.BLOCKED -> AiCalls.status eq CallStatus.BLOCKED.wire
        UsageResult.CANCELLED -> AiCalls.status eq CallStatus.CANCELLED.wire
    }

    private fun JdbcTransaction.chatLatency(start: OffsetDateTime, end: OffsetDateTime): Pair<Double?, Double?> {
        val args = listOf(JavaOffsetDateTimeColumnType() to start, JavaOffsetDateTimeColumnType() to end)
        return exec(CHAT_LATENCY, args, StatementType.SELECT) { rs ->
            rs.next()
            rs.getObject(1)?.let { (it as Number).toDouble() } to rs.getObject(2)?.let { (it as Number).toDouble() }
        } ?: (null to null)
    }

    companion object {
        const val PAGE = 50
        private const val FIRST: Short = 1
        private const val SECOND: Short = 2

        // Bound parameters only. Successful chat attempts today: the latency a user actually waited.
        private const val CHAT_LATENCY = """
            SELECT percentile_cont(0.5) WITHIN GROUP (ORDER BY latency_ms),
                   percentile_cont(0.95) WITHIN GROUP (ORDER BY latency_ms)
            FROM ai.ai_calls
            WHERE task = 'chat' AND status = 'ok' AND latency_ms IS NOT NULL AND created_at >= ? AND created_at < ?
        """
    }
}

/** "abcdEFGH12345678" -> "u_abcd…5678"; short ids are hidden completely; no user = a system task. */
fun maskUser(userId: String?): String = when {
    userId == null -> "system"
    userId.length < MASK_MIN_LENGTH -> "u_…"
    else -> "u_${userId.take(MASK_KEEP)}…${userId.takeLast(MASK_KEEP)}"
}

/** Share of the input read from the prompt cache, "75 %"; "—" when the call sent no input. */
fun cachedShare(row: UsageRow): String =
    if (row.inputTokens <= 0) "—" else "${row.cachedInputTokens.toLong() * PERCENT_OF / row.inputTokens} %"

/** What the Result column says for one attempt. */
fun resultLabel(row: UsageRow): String = when (row.status) {
    CallStatus.OK.wire -> if (row.attempt == 2) "fallback" else "ok"

    CallStatus.BLOCKED.wire -> when (row.errorCode) {
        "over_max" -> "refused · over max"
        null -> "blocked"
        else -> "blocked · ${row.errorCode.replace('_', ' ')}"
    }

    CallStatus.CANCELLED.wire -> "cancelled"

    else -> "error · ${row.errorCode ?: row.status}"
}

private const val MASK_MIN_LENGTH = 10
private const val MASK_KEEP = 4
private const val PERCENT_OF = 100L
