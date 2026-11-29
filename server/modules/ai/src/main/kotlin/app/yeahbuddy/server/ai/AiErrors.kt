// What the gateway throws when it can't give a reply, and the API error each one becomes. Messages are fixed codes:
// never provider text (provider error bodies can echo the prompt).
package app.yeahbuddy.server.ai

import app.yeahbuddy.server.core.http.ApiException
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.Instant

sealed class AiGatewayException(val code: String) : Exception(code)

/** Stopped on purpose; [why] is the ai_calls error code: kill_switch | spend_guard | task_disabled | over_max. */
class AiBlocked(val why: String) : AiGatewayException("companion_paused")

/** The access policy said no (no subscription, or out of credits until [resetsAt]). */
class AiAccessDenied(val reason: DenyReason, val resetsAt: Instant?) : AiGatewayException(reason.apiCode)

/** Every model attempt failed. */
class AiModelUnavailable : AiGatewayException("model_unavailable")

/** Seconds the apps wait before asking again after a pause (kill switch or spend guard). */
const val AI_PAUSE_RETRY_AFTER_SECONDS = 60

fun AiGatewayException.toApiException(): ApiException = when (this) {
    is AiBlocked -> ApiException(
        HttpStatusCode.ServiceUnavailable,
        code,
        "The companion is taking a short break",
        headers = mapOf(HttpHeaders.RetryAfter to AI_PAUSE_RETRY_AFTER_SECONDS.toString()),
    )

    is AiAccessDenied -> ApiException(
        HttpStatusCode.PaymentRequired,
        code,
        if (reason == DenyReason.CREDITS_EXHAUSTED) "Out of AI credits for today" else "No companion access",
        details = resetsAt?.let { buildJsonObject { put("resetsAt", it.toString()) } },
    )

    is AiModelUnavailable -> ApiException(HttpStatusCode.ServiceUnavailable, code, "The AI model is unavailable")
}
