// Writes one ai.ai_calls row per attempt and the matching log line. Numbers and codes only: no prompt, no reply,
// no provider error body, no user id in the log.
package app.yeahbuddy.server.ai

import org.slf4j.LoggerFactory

internal class CallRecorder(private val repository: AiRepository) {

    private val log = LoggerFactory.getLogger(AiGateway::class.java)

    suspend fun record(row: AiCallRow) {
        log.info(
            "ai_call task={} model={} attempt={} status={} error={} in={} cached={} out={} cost_micros={} " +
                "latency_ms={} request_id={}",
            row.task.wire, row.model, row.attempt, row.status.wire, row.errorCode, row.inputTokens,
            row.cachedInputTokens, row.outputTokens, row.costMicros, row.latencyMs, row.requestId,
        )
        if (row.errorCode in ACCOUNT_PROBLEMS) {
            // The key is wrong or out of credit: every call will fail until someone fixes the OpenRouter account.
            log.error("ai_provider_account_problem code={} model={}", row.errorCode, row.model)
        }
        repository.insertCall(row)
    }

    private companion object {
        val ACCOUNT_PROBLEMS = setOf(ProviderError.UNAUTHORIZED.wire, ProviderError.NO_CREDITS.wire)
    }
}
