// One model attempt: model switch and size check, spend reservation, the provider call with its timeouts, then
// (always, even when the caller went away) spend settlement, the ai_calls row and, on success, the access ticket.
//
//   first token   no event within firstTokenMs -> timeout (the user is staring at "typing…")
//   attempt       the whole attempt within attemptMs, never past the call's total deadline -> timeout
//   cancelled     the caller stopped collecting (client disconnect) -> cancelled row, estimated cost
//
// Money never stays reserved: the reserve itself can't be cut off by a cancel (NonCancellable), the cancel is noticed
// first thing inside the try, and the finally settles spend BEFORE anything else that could throw.
//
// No DB transaction is open while the provider streams (pool of 5): every DB step is its own short transaction.
package app.yeahbuddy.server.ai

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.slf4j.LoggerFactory
import kotlin.time.TimeSource

/** One gateway call in progress, shared by its attempts. */
internal class CallRun(
    val ctx: AiCallContext,
    val request: AiRequest,
    val budget: CallBudget,
    val ticket: AccessTicket?,
    val out: FlowCollector<AiStreamEvent>?, // null = buffered (complete): nothing reaches the caller before the end
    val deadline: TimeSource.Monotonic.ValueTimeMark,
) {
    var ticketSettled = false
}

internal sealed interface AttemptOutcome {
    data class Delivered(val result: AiResult) : AttemptOutcome

    data class Failed(val error: ProviderError, val emitted: Boolean) : AttemptOutcome

    data class Blocked(val why: String) : AttemptOutcome
}

/** How the provider part of an attempt ended; [error] null = a full reply. */
private data class AttemptEnd(val status: CallStatus, val errorCode: String?, val error: ProviderError?) {
    companion object {
        val CANCELLED = AttemptEnd(CallStatus.CANCELLED, "cancelled", null)

        fun of(error: ProviderError?) = when (error) {
            null -> AttemptEnd(CallStatus.OK, null, null)
            ProviderError.TIMEOUT -> AttemptEnd(CallStatus.TIMEOUT, error.wire, error)
            else -> AttemptEnd(CallStatus.ERROR, error.wire, error)
        }
    }
}

/** What arrived from the provider so far. */
private class StreamState {
    val started = TimeSource.Monotonic.markNow()
    val text = StringBuilder()
    var toolCalls: List<AiToolCall> = emptyList()
    var done: ProviderEvent.Done? = null
    var firstTokenMs: Int? = null
    var emitted = false
    var end = AttemptEnd.CANCELLED // stays so if the caller cancels before the provider part ends

    fun elapsedMs(): Int = started.elapsedNow().inWholeMilliseconds.toInt()
}

private class FirstTokenTimeout : Exception("first_token_timeout")

internal class AttemptRunner(
    private val provider: AiProvider,
    private val spendGuard: SpendGuard,
    private val recorder: CallRecorder,
    private val config: AiGatewayConfig,
) {

    private val log = LoggerFactory.getLogger(AiGateway::class.java)

    suspend fun run(call: CallRun, attempt: Int, price: ModelPrice, switches: KillSwitchState): AttemptOutcome {
        val tokens = call.budget.maxOutputTokens(price)
        val refusal = when {
            switches.blocksModel(price.model) -> BLOCKED_KILL_SWITCH
            tokens < 1 -> BLOCKED_OVER_MAX
            else -> null
        }
        val reservation = if (refusal == null) {
            // A cancel landing while the reserve commits must not drop the reservation: callModel sees it instead.
            withContext(NonCancellable) {
                spendGuard.reserve(call.budget.reserveMicros(price, tokens), call.ctx.task.essential)
            }
        } else {
            null
        }
        return if (reservation != null) {
            callModel(call, attempt, price, tokens, reservation)
        } else {
            block(call.ctx, attempt, price.model, refusal ?: BLOCKED_SPEND_GUARD)
        }
    }

    suspend fun block(ctx: AiCallContext, attempt: Int, model: String, why: String): AttemptOutcome.Blocked {
        recorder.record(blockedRow(ctx, attempt, model, why))
        return AttemptOutcome.Blocked(why)
    }

    private suspend fun callModel(
        call: CallRun,
        attempt: Int,
        price: ModelPrice,
        tokens: Int,
        reservation: SpendReservation,
    ): AttemptOutcome {
        val state = StreamState()
        val row: AiCallRow
        try {
            currentCoroutineContext().ensureActive() // cancelled during the reserve -> settled below, no request
            state.end = AttemptEnd.of(streamInto(call, price.model, tokens, state))
        } finally {
            row = withContext(NonCancellable) { settle(call, attempt, price, state, reservation) }
        }
        val error = state.end.error
        return if (error == null) {
            AttemptOutcome.Delivered(resultOf(row, state))
        } else {
            AttemptOutcome.Failed(error, state.emitted)
        }
    }

    /** Runs the provider stream into [state]; returns the error, or null for a full reply. */
    private suspend fun streamInto(call: CallRun, model: String, tokens: Int, state: StreamState): ProviderError? {
        val budgetMs = minOf(config.attemptMs, (-call.deadline.elapsedNow()).inWholeMilliseconds)
        return try {
            // withTimeoutOrNull answers null only for ITS timer; a caller's cancel still propagates as a cancel.
            val completed = withTimeoutOrNull(budgetMs) { collectFirstTokenGuarded(call, model, tokens, state) }
            when {
                completed == null -> ProviderError.TIMEOUT
                state.done == null -> ProviderError.INVALID_RESPONSE
                else -> null
            }
        } catch (e: ProviderException) {
            e.code
        } catch (_: FirstTokenTimeout) {
            ProviderError.TIMEOUT
        }
    }

    private suspend fun collectFirstTokenGuarded(call: CallRun, model: String, tokens: Int, state: StreamState) =
        coroutineScope {
            val watchdog = launch {
                delay(config.firstTokenMs)
                throw FirstTokenTimeout()
            }
            provider.stream(model, call.request, tokens).collect { event ->
                if (state.firstTokenMs == null) {
                    state.firstTokenMs = state.elapsedMs()
                    watchdog.cancel()
                }
                accept(call, event, state)
            }
            watchdog.cancel()
            true
        }

    private suspend fun accept(call: CallRun, event: ProviderEvent, state: StreamState) {
        val out = call.out
        when (event) {
            is ProviderEvent.Text -> state.text.append(event.text)
            is ProviderEvent.ToolCalls -> state.toolCalls = event.calls
            is ProviderEvent.Done -> state.done = event
        }
        if (out != null && event !is ProviderEvent.Done) {
            state.emitted = true // set first: once anything may have reached the caller there is no fallback
            when (event) {
                is ProviderEvent.Text -> out.emit(AiStreamEvent.TextDelta(event.text))
                is ProviderEvent.ToolCalls -> event.calls.forEach { out.emit(AiStreamEvent.ToolCall(it)) }
                is ProviderEvent.Done -> Unit
            }
        }
    }

    /**
     * Spend first (money must never stay reserved), then the row, then the ticket that points at the row. The cost
     * can't throw here: if pricing fails (a bug, or provider numbers we can't use) the reservation is what is spent.
     */
    private suspend fun settle(
        call: CallRun,
        attempt: Int,
        price: ModelPrice,
        state: StreamState,
        reservation: SpendReservation,
    ): AiCallRow {
        val cost = runCatching { costOf(call.budget, price, state) }.getOrElse {
            log.warn("ai_cost_unpriced task={} model={}", call.ctx.task.wire, price.model)
            AttemptCost(reservation.estMicros, CostSource.ESTIMATED, call.budget.inputTokens, 0)
        }
        spendGuard.settle(reservation, cost.micros)
        if (cost.micros > reservation.estMicros) {
            log.warn(
                "ai_cost_over_reservation task={} model={} reserved_micros={} actual_micros={}",
                call.ctx.task.wire,
                price.model,
                reservation.estMicros,
                cost.micros,
            )
        }
        val row = rowFor(call, attempt, price, state, cost)
        recorder.record(row)
        val ticket = call.ticket
        if (row.status == CallStatus.OK && ticket != null) {
            call.ticketSettled = true // set first: even if settle throws, release() must not run as well
            ticket.settle(row.costMicros, row.id)
        }
        return row
    }

    private fun rowFor(
        call: CallRun,
        attempt: Int,
        price: ModelPrice,
        state: StreamState,
        cost: AttemptCost,
    ): AiCallRow {
        val end = state.end
        val done = state.done
        return AiCallRow(
            userId = call.ctx.userId,
            task = call.ctx.task,
            model = price.model,
            attempt = attempt,
            billedTo = call.ctx.billedTo,
            status = end.status,
            errorCode = end.errorCode,
            provider = done?.provider?.take(MAX_ID_LENGTH),
            generationId = done?.generationId?.take(MAX_ID_LENGTH),
            requestId = call.ctx.requestId?.take(MAX_ID_LENGTH),
            messageId = call.ctx.messageId,
            inputTokens = cost.inputTokens,
            outputTokens = cost.outputTokens,
            cachedInputTokens = done?.cachedInputTokens ?: 0,
            cacheWriteTokens = done?.cacheWriteTokens ?: 0,
            costMicros = cost.micros,
            costSource = cost.source,
            creditsCharged = if (end.status == CallStatus.OK) call.ticket?.creditsFor(cost.micros) ?: 0 else 0,
            latencyMs = state.elapsedMs(),
            firstTokenMs = state.firstTokenMs,
            finishReason = done?.finish,
        )
    }

    private fun resultOf(row: AiCallRow, state: StreamState) = AiResult(
        text = state.text.toString(),
        toolCalls = state.toolCalls,
        finishReason = checkNotNull(row.finishReason),
        model = row.model,
        attempt = row.attempt,
        usage = AiUsage(
            inputTokens = row.inputTokens,
            outputTokens = row.outputTokens,
            costMicros = row.costMicros,
            estimated = row.costSource != CostSource.PROVIDER,
            cachedInputTokens = row.cachedInputTokens,
            cacheWriteTokens = row.cacheWriteTokens,
        ),
        callId = row.id,
        creditsCharged = row.creditsCharged,
    )

    private data class AttemptCost(
        val micros: Long,
        val source: CostSource,
        val inputTokens: Int,
        val outputTokens: Int,
    )

    /**
     * Provider-reported cost when the stream finished; otherwise priced from what we know (cancelled or timed-out
     * calls may still be billed). A plain error before any text costs nothing.
     */
    private fun costOf(budget: CallBudget, price: ModelPrice, state: StreamState): AttemptCost {
        val done = state.done
        val reported = done?.costUsd
        val input = done?.inputTokens ?: budget.inputTokens
        val output = done?.outputTokens ?: CostMath.tokenEstimate(listOf(state.text))
        return when {
            reported != null -> AttemptCost(
                CostMath.withFee(CostMath.usdToMicros(reported), budget.feeBasisPoints),
                CostSource.PROVIDER,
                input,
                output,
            )

            done == null && state.end.status == CallStatus.ERROR && state.text.isEmpty() ->
                AttemptCost(0, CostSource.NONE, 0, 0)

            else -> AttemptCost(budget.costMicros(price, input, output), CostSource.ESTIMATED, input, output)
        }
    }

    companion object {
        const val BLOCKED_KILL_SWITCH = "kill_switch"
        const val BLOCKED_SPEND_GUARD = "spend_guard"
        const val BLOCKED_TASK_DISABLED = "task_disabled"
        const val BLOCKED_OVER_MAX = "over_max"
        private const val MAX_ID_LENGTH = 100 // ai_calls CHECK on provider / generation_id / request_id

        private fun blockedRow(ctx: AiCallContext, attempt: Int, model: String, why: String) = AiCallRow(
            userId = ctx.userId,
            task = ctx.task,
            model = model,
            attempt = attempt,
            billedTo = ctx.billedTo,
            status = CallStatus.BLOCKED,
            errorCode = why,
            requestId = ctx.requestId?.take(MAX_ID_LENGTH),
            messageId = ctx.messageId,
        )
    }
}
