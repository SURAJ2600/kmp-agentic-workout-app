// DEV SOURCE SET ONLY (server/api/src/dev): never compiled into the container image, like code in an Android `dev`
// flavor. Found at start-up through META-INF/services; AiWiring stops the server if it shows up outside local/dev.
//
//   DevAllowAllAccessPolicy   every signed-in user (guests too) may call the AI, no credits charged (M08 adds them)
//   POST /v1/dev/ai/ping      one fixed prompt through the real gateway: {"task":"chat"|"memory_upkeep"}
//                             -> {"text","model","attempt","inputTokens","outputTokens","costMicros","callId"}
//
// The client chooses nothing else: no prompt, no model, no user id (always the verified token's uid).
package app.repcoach.server.dev

import app.repcoach.server.ai.AccessDecision
import app.repcoach.server.ai.AccessPolicy
import app.repcoach.server.ai.AccessRequest
import app.repcoach.server.ai.AccessTicket
import app.repcoach.server.ai.AiCallContext
import app.repcoach.server.ai.AiGateway
import app.repcoach.server.ai.AiGatewayException
import app.repcoach.server.ai.AiMessage
import app.repcoach.server.ai.AiRequest
import app.repcoach.server.ai.AiTask
import app.repcoach.server.ai.BilledTo
import app.repcoach.server.ai.DevAiExtension
import app.repcoach.server.ai.toApiException
import app.repcoach.server.core.auth.user
import app.repcoach.server.core.http.ApiException
import io.ktor.server.plugins.callid.callId
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.post
import kotlinx.serialization.Serializable
import java.util.UUID

class DevAi : DevAiExtension {
    override fun accessPolicy(): AccessPolicy = DevAllowAllAccessPolicy

    override fun Route.devRoutes(gateway: AiGateway) {
        post("/v1/dev/ai/ping") {
            val task = PING_TASKS[call.receive<PingRequest>().task]
                ?: throw ApiException.badRequest("task must be chat or memory_upkeep")
            val ctx = AiCallContext(
                task = task,
                billedTo = if (task == AiTask.CHAT) BilledTo.USER else BilledTo.SYSTEM,
                userId = call.user.uid,
                requestId = call.callId,
            )
            val result = try {
                gateway.complete(ctx, PING_PROMPT)
            } catch (e: AiGatewayException) {
                throw e.toApiException()
            }
            call.respond(
                PingResponse(
                    text = result.text,
                    model = result.model,
                    attempt = result.attempt,
                    inputTokens = result.usage.inputTokens,
                    outputTokens = result.usage.outputTokens,
                    costMicros = result.usage.costMicros,
                    callId = result.callId.toString(),
                ),
            )
        }
    }

    @Serializable
    data class PingRequest(val task: String = "chat")

    @Serializable
    data class PingResponse(
        val text: String,
        val model: String,
        val attempt: Int,
        val inputTokens: Int,
        val outputTokens: Int,
        val costMicros: Long,
        val callId: String,
    )

    private companion object {
        val PING_TASKS = mapOf("chat" to AiTask.CHAT, "memory_upkeep" to AiTask.MEMORY_UPKEEP)
        val PING_PROMPT = AiRequest(
            listOf(
                AiMessage.System("Reply with one short friendly sentence."),
                AiMessage.User("Say hello to someone at the gym."),
            ),
        )
    }
}

/** Local/dev only: everyone may call the AI and nothing is charged. */
object DevAllowAllAccessPolicy : AccessPolicy {
    override suspend fun reserve(request: AccessRequest): AccessDecision = AccessDecision.Granted(NoChargeTicket)
}

private object NoChargeTicket : AccessTicket {
    override fun creditsFor(costMicros: Long) = 0

    override suspend fun settle(costMicros: Long, aiCallId: UUID) = Unit

    override suspend fun release() = Unit
}
