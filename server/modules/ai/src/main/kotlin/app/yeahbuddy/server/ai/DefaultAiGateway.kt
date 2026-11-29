// The gateway's order of checks (plan M09 S5), cheapest and most absolute first:
//
//   1 kill switch for the task     -> blocked row, 503 companion_paused
//   2 route missing or disabled    -> blocked row "task_disabled"
//   3 not even one output token fits the max cost -> blocked row "over_max"
//   4 access policy (user-billed)  -> 402 subscription_required / credits_exhausted (no row: no model was asked)
//   5 primary, then fallback once  (AttemptRunner): model switch, spend guard, provider call, row per attempt
//   6 success -> ticket settled with the row id; otherwise -> ticket released
//   7 the whole call within totalMs
package app.yeahbuddy.server.ai

import app.yeahbuddy.server.ai.AttemptRunner.Companion.BLOCKED_KILL_SWITCH
import app.yeahbuddy.server.ai.AttemptRunner.Companion.BLOCKED_OVER_MAX
import app.yeahbuddy.server.ai.AttemptRunner.Companion.BLOCKED_TASK_DISABLED
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource

class DefaultAiGateway(
    private val repository: AiRepository,
    private val killSwitches: KillSwitches,
    spendGuard: SpendGuard,
    private val access: AccessPolicy,
    provider: AiProvider,
    private val config: AiGatewayConfig = AiGatewayConfig(),
) : AiGateway {

    private val attempts = AttemptRunner(provider, spendGuard, CallRecorder(repository), config)

    override fun stream(ctx: AiCallContext, request: AiRequest): Flow<AiStreamEvent> = run(ctx, request, live = true)

    override suspend fun complete(ctx: AiCallContext, request: AiRequest): AiResult =
        (run(ctx, request, live = false).last() as AiStreamEvent.Finished).result

    private fun run(ctx: AiCallContext, request: AiRequest, live: Boolean): Flow<AiStreamEvent> = flow {
        val deadline = TimeSource.Monotonic.markNow() + config.totalMs.milliseconds
        val out = if (live) this else null
        val result = withTimeoutOrNull(config.totalMs) { serve(ctx, request, out, deadline) }
            ?: throw AiModelUnavailable()
        emit(AiStreamEvent.Finished(result))
    }

    private suspend fun serve(
        ctx: AiCallContext,
        request: AiRequest,
        out: FlowCollector<AiStreamEvent>?,
        deadline: TimeSource.Monotonic.ValueTimeMark,
    ): AiResult {
        val switches = killSwitches.snapshot()
        val (usable, budget) = plan(ctx, request, switches)
        val grant = reserveAccess(ctx, usable, budget)
        val call = CallRun(ctx, request, budget.cappedAt(grant?.maxCostMicros), grant?.ticket, out, deadline)
        try {
            return attemptAll(call, usable, switches)
        } finally {
            if (!call.ticketSettled) withContext(NonCancellable) { call.ticket?.release() }
        }
    }

    /** The route and budget to serve with, or the refusal (recorded as a blocked attempt, then thrown). */
    private suspend fun plan(ctx: AiCallContext, request: AiRequest, switches: KillSwitchState): Planned {
        val route = repository.route(ctx.task)
        val planned = route?.takeIf {
            it.enabled
        }?.let { Planned(it, CallBudget.of(request, it, config.feeBasisPoints)) }
        val refusal = when {
            switches.blocksTask(ctx.task) -> BLOCKED_KILL_SWITCH
            planned == null -> BLOCKED_TASK_DISABLED
            planned.route.models().none { planned.budget.maxOutputTokens(it) >= 1 } -> BLOCKED_OVER_MAX
            else -> return planned
        }
        attempts.block(ctx, 1, modelOf(route), refusal)
        throw AiBlocked(refusal)
    }

    /** null = billed to the system: no policy involved. */
    private suspend fun reserveAccess(ctx: AiCallContext, route: AiRoute, budget: CallBudget): AccessDecision.Granted? {
        val userId = ctx.userId
        if (ctx.billedTo == BilledTo.SYSTEM || userId == null) return null
        val estimate = route.models().map { budget.reserveMicros(it, budget.maxOutputTokens(it)) }.max()
        return when (val decision = access.reserve(AccessRequest(userId, ctx.task, estimate, ctx.messageId))) {
            is AccessDecision.Granted -> decision
            is AccessDecision.Denied -> throw AiAccessDenied(decision.reason, decision.resetsAt)
        }
    }

    private suspend fun attemptAll(call: CallRun, route: AiRoute, switches: KillSwitchState): AiResult {
        var last: AttemptOutcome? = null
        for ((index, price) in route.models().withIndex()) {
            if (last != null && !last.allowsFallback()) break
            val outcome = attempts.run(call, index + 1, price, switches)
            if (outcome is AttemptOutcome.Delivered) return outcome.result
            last = outcome
        }
        throw (last as? AttemptOutcome.Blocked)?.let { AiBlocked(it.why) } ?: AiModelUnavailable()
    }

    /** A blocked attempt never reached the model; a failed one may retry only if nothing reached the caller. */
    private fun AttemptOutcome.allowsFallback(): Boolean = when (this) {
        is AttemptOutcome.Blocked -> true
        is AttemptOutcome.Failed -> error.fallback && !emitted
        is AttemptOutcome.Delivered -> false
    }

    private fun AiRoute.models(): List<ModelPrice> = listOfNotNull(primary, fallback)

    private fun modelOf(route: AiRoute?): String = route?.primary?.model ?: NO_MODEL

    private companion object {
        const val NO_MODEL = "none" // ai_calls.model is NOT NULL; a task with no route has no model yet
    }
}

private data class Planned(val route: AiRoute, val budget: CallBudget)
