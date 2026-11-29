// Runs one chat turn in the application's scope, NOT the request's: a phone that drops the connection doesn't stop
// the turn, the reply is still saved, and GET /v1/companion/messages/{id} returns it (plan M10 §3b). Steps:
//   moderation (self-harm -> notice, no model call) -> context (no current consent -> consent_required, nothing read)
//   -> coach loop with the tools
//   -> moderation of the reply end (content filter -> notice) -> save both rows -> Done.
// Any failure ends the turn with an Error event and marks the user message `failed` (the same id may be retried).
// The final save runs in `finally` under NonCancellable, so even a cancelled or timed-out turn leaves its rows in a
// final state. Database work is short transactions only; nothing is held open while the model streams.
// Logs carry ids, codes and lengths only: never message text, memories or prompts.
package app.yeahbuddy.server.companion.turn

import app.yeahbuddy.model.companion.CompanionStreamEvent
import app.yeahbuddy.model.companion.MessageStatus
import app.yeahbuddy.model.companion.StreamErrorCode
import app.yeahbuddy.server.ai.AiAccessDenied
import app.yeahbuddy.server.ai.AiBlocked
import app.yeahbuddy.server.ai.AiCallContext
import app.yeahbuddy.server.ai.AiGatewayException
import app.yeahbuddy.server.ai.AiModelUnavailable
import app.yeahbuddy.server.ai.AiTask
import app.yeahbuddy.server.ai.BilledTo
import app.yeahbuddy.server.ai.toApiException
import app.yeahbuddy.server.companion.CompanionSettings
import app.yeahbuddy.server.companion.agent.CoachAgent
import app.yeahbuddy.server.companion.agent.TurnInput
import app.yeahbuddy.server.companion.context.ConsentRequired
import app.yeahbuddy.server.companion.context.ContextBuilder
import app.yeahbuddy.server.companion.safety.Moderation
import app.yeahbuddy.server.companion.safety.Verdict
import app.yeahbuddy.server.companion.tools.CoachToolset
import app.yeahbuddy.server.companion.tools.MemoryRefs
import app.yeahbuddy.server.companion.tools.ToolTurn
import app.yeahbuddy.server.core.http.ApiException
import app.yeahbuddy.server.identity.HealthAiConsent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.slf4j.LoggerFactory
import java.util.UUID

/** What a turn needs besides storage: building the prompt, the tools, the loop and the safety rules. */
class CoachPipeline(
    val context: ContextBuilder,
    val tools: CoachToolset,
    val agent: CoachAgent,
    val moderation: Moderation,
)

class TurnRunner(
    private val scope: CoroutineScope,
    private val chat: ChatRepository,
    private val pipeline: CoachPipeline,
    private val registry: TurnRegistry,
    private val deadlineMs: Long,
) {
    /** Starts the turn for the claimed [message]; null when one is already running here for it (attach instead). */
    fun start(uid: String, message: StoredMessage, settings: CompanionSettings, requestId: String?): LiveTurn? {
        val live = registry.open(uid, message.id) ?: return null
        // Started only after the job is on the turn, so a reset that finds the turn can always cancel it.
        val job = scope.launch(start = CoroutineStart.LAZY) { run(uid, message, settings, requestId, live) }
        live.job = job
        job.start()
        return live
    }

    /**
     * Cancels [uid]'s turns running here and waits (up to [CANCEL_WAIT_MS]) for their `finally`: spend settled, rows
     * `failed`, an Error event sent. A turn on another instance can't be reached; once its rows are deleted its final
     * save updates nothing, and a reply it hasn't started can't be inserted (its message is gone: foreign key).
     */
    suspend fun cancelFor(uid: String) {
        val jobs = registry.of(uid).mapNotNull { it.job }
        jobs.forEach { it.cancel() }
        withTimeoutOrNull(CANCEL_WAIT_MS) { jobs.joinAll() }
    }

    private suspend fun run(
        uid: String,
        message: StoredMessage,
        settings: CompanionSettings,
        requestId: String?,
        live: LiveTurn,
    ) {
        val turn = Turn(uid, message, live)
        try {
            withTimeout(deadlineMs) { answer(turn, settings, requestId) }
        } catch (e: TimeoutCancellationException) {
            turn.fail(StreamErrorCode.TURN_TIMEOUT, e)
        } catch (e: AiGatewayException) {
            turn.fail(errorCode(e), e, e.toApiException(), (e as? AiAccessDenied)?.resetsAt)
        } catch (e: ConsentRequired) {
            turn.fail(CONSENT_REQUIRED, e, HealthAiConsent.consentRequired())
        } catch (e: CancellationException) {
            turn.fail(StreamErrorCode.INTERNAL, e) // the server is stopping, or a companion reset
            throw e
        } catch (@Suppress("TooGenericExceptionCaught") e: Exception) {
            turn.fail(StreamErrorCode.INTERNAL, e)
        } finally {
            withContext(NonCancellable) { turn.save() }
        }
    }

    private suspend fun answer(turn: Turn, settings: CompanionSettings, requestId: String?) {
        val uid = turn.uid
        val message = turn.message
        turn.replyId = chat.startReply(uid, message.id)
        val input = pipeline.moderation.screenInput(message.content)
        if (input is Verdict.Blocked) {
            turn.block(input)
            return
        }
        val context = pipeline.context.build(uid, message.id, message.content, settings.historyMessages)
        turn.personaVersion = context.personaVersion
        val tools = pipeline.tools.forTurn(
            ToolTurn(
                uid = uid,
                replyId = checkNotNull(turn.replyId),
                zone = context.zone,
                units = context.units,
                consented = context.consented,
                memoryRefs = MemoryRefs(context.memoryRefs),
                sourceMessageId = message.id,
                sourceMessageAt = message.createdAt,
            ),
        )
        val ai = AiCallContext(AiTask.CHAT, BilledTo.USER, uid, message.id, requestId)
        val output = pipeline.agent.run(TurnInput(ai, context.messages, tools, settings.maxModelCalls)) {
            turn.live.emit(it)
        }
        turn.credits = output.creditsCharged
        when (val reply = pipeline.moderation.screenReply(output.contentFiltered)) {
            is Verdict.Blocked -> turn.block(reply)
            Verdict.Allowed -> turn.end = TurnEnd(MessageStatus.COMPLETE, turn.live.text())
        }
    }

    /** One turn's state while it runs; [save] writes it and sends the last event. */
    private inner class Turn(val uid: String, val message: StoredMessage, val live: LiveTurn) {
        var replyId: UUID? = null
        var personaVersion: Int? = null
        var credits = 0
        var end: TurnEnd? = null
        private var error: CompanionStreamEvent.Error? = null
        private var early: ApiException? = null

        fun block(verdict: Verdict.Blocked) {
            live.emit(CompanionStreamEvent.Delta(verdict.notice))
            end = TurnEnd(MessageStatus.BLOCKED, verdict.notice, verdict.reason)
        }

        /** [plainError] = the HTTP error the route answers when nothing was streamed yet (else the Error event). */
        fun fail(
            code: String,
            cause: Throwable,
            plainError: ApiException? = null,
            resetsAt: java.time.Instant? = null,
        ) {
            log.warn("companion_turn_failed message={} code={} error={}", message.id, code, cause::class.simpleName)
            end = TurnEnd(MessageStatus.FAILED, live.text(), code)
            early = plainError
            error = CompanionStreamEvent.Error(code, MESSAGES.getValue(code), resetsAt?.toKotlin())
        }

        suspend fun save() {
            val final = (end ?: TurnEnd(MessageStatus.FAILED, live.text(), StreamErrorCode.INTERNAL))
                .copy(creditsCharged = credits, personaVersion = personaVersion)
            try {
                chat.finish(uid, message.id, replyId, final)
            } catch (@Suppress("TooGenericExceptionCaught") e: Exception) {
                // The rows stay `streaming` and become `failed` once stale (read repair); the phone still gets an end.
                log.error("companion_turn_save_failed message={} error={}", message.id, e::class.simpleName)
            } finally {
                val last = error ?: CompanionStreamEvent.Done(replyId.toString(), credits, final.status)
                live.end(last, early)
                registry.close(live)
                log.info(
                    "companion_turn message={} status={} chars={}",
                    message.id,
                    final.status,
                    final.content.length,
                )
            }
        }
    }

    private fun errorCode(e: AiGatewayException): String = when (e) {
        is AiBlocked -> StreamErrorCode.COMPANION_PAUSED
        is AiAccessDenied -> e.reason.apiCode
        is AiModelUnavailable -> StreamErrorCode.MODEL_UNAVAILABLE
    }

    private companion object {
        val log = LoggerFactory.getLogger(TurnRunner::class.java)

        /** How long a reset waits for a cancelled turn's final save (it is a few short transactions). */
        const val CANCEL_WAIT_MS = 10_000L

        val MESSAGES = mapOf(
            StreamErrorCode.COMPANION_PAUSED to "The companion is taking a short break",
            StreamErrorCode.SUBSCRIPTION_REQUIRED to "No companion access",
            StreamErrorCode.CREDITS_EXHAUSTED to "Out of AI credits for today",
            StreamErrorCode.MODEL_UNAVAILABLE to "The AI model is unavailable",
            StreamErrorCode.TURN_TIMEOUT to "The answer took too long",
            StreamErrorCode.INTERNAL to "Something went wrong",
            CONSENT_REQUIRED to "Health data needs the current health_ai consent",
        )

        /** The route guard's code (HealthAiConsent): only ever answered as plain HTTP 403, never mid-stream. */
        const val CONSENT_REQUIRED = "consent_required"

        fun java.time.Instant.toKotlin() = kotlin.time.Instant.fromEpochSeconds(epochSecond, nano)
    }
}
