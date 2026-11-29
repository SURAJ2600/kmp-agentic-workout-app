// The ONE door every server-side cloud AI call goes through (like a Repository every ViewModel must use instead of
// calling Retrofit itself). It checks kill switches, the task's route, the caller's access and the daily spend
// guard, tries the primary model and then (once) the fallback, and writes one ai.ai_calls row per attempt with
// numbers only, never prompt or reply text.
package app.yeahbuddy.server.ai

import kotlinx.coroutines.flow.Flow

interface AiGateway {
    /**
     * Streams the reply as it arrives: text deltas, tool calls, then exactly one [AiStreamEvent.Finished].
     * Falls back to the second model only while nothing has been emitted yet. Fails with an [AiGatewayException].
     *
     * Callers putting HEALTH data in a prompt must check HealthAiConsent.isCurrent first (M10/M11).
     * On-device calls (PRD addendum §3) never come here.
     */
    fun stream(ctx: AiCallContext, request: AiRequest): Flow<AiStreamEvent>

    /** The whole reply at once; may fall back even after the primary sent some text (nothing was shown yet). */
    suspend fun complete(ctx: AiCallContext, request: AiRequest): AiResult
}

/**
 * Gateway limits. [totalMs] (100 s) stays below the idempotency lease (2 min), so a retried request can never run
 * twice in parallel. [feeBasisPoints] is OpenRouter's fee on top of model prices (550 = 5.5 %).
 */
data class AiGatewayConfig(
    val feeBasisPoints: Int = 550,
    val firstTokenMs: Long = 15_000,
    val attemptMs: Long = 45_000,
    val totalMs: Long = 100_000,
)
