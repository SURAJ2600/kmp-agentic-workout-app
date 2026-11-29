// A local stand-in for OpenRouter (local/dev with no key, and tests). With no tools in the request it replies "Hi from
// the local fake model." in three deltas, as in M09. With tools (the M10 coach) it follows a fixed script, so the coach
// loop can be driven end to end without a real model (docs/plans/M10-interfaces.md §10); a JSON-schema request (the
// M11 nightly memory upkeep) gets FakeMemoryScript's ops. Usage is fixed, cost is none.
// Failures are configurable per model, before or after some text, so the gateway's fallback rules ("retry only before
// the first word") can be exercised without a network.
package app.yeahbuddy.server.ai

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import java.util.concurrent.CopyOnWriteArrayList

/** Fail with [error] after [afterDeltas] text deltas (0 = before any text, like a refused request). */
data class FakeFailure(val error: ProviderError, val afterDeltas: Int = 0)

class FakeAiProvider(private val failureFor: (model: String) -> FakeFailure? = { null }) : AiProvider {

    private val calledModels = CopyOnWriteArrayList<String>()

    /** Models asked for, in call order (a stream counts once it is collected). */
    val calls: List<String> get() = calledModels.toList()

    override fun stream(model: String, request: AiRequest, maxOutputTokens: Int): Flow<ProviderEvent> = flow {
        calledModels += model
        val failure = failureFor(model)
        val reply = when {
            request.jsonSchema != null -> FakeReply.Text(listOf(FakeMemoryScript.reply(request.messages)))
            request.tools.isEmpty() -> FakeReply.Text(DELTAS)
            else -> FakeCoachScript.reply(request.messages)
        }
        val deltas = (reply as? FakeReply.Text)?.deltas.orEmpty()
        deltas.forEachIndexed { index, delta ->
            if (failure != null && index == failure.afterDeltas) throw ProviderException(failure.error)
            emit(ProviderEvent.Text(delta))
        }
        if (failure != null) throw ProviderException(failure.error)
        val finish = if (reply is FakeReply.Tools) {
            emit(ProviderEvent.ToolCalls(reply.calls))
            FinishReason.TOOL_CALLS
        } else {
            FinishReason.STOP
        }
        emit(ProviderEvent.Done(finish, INPUT_TOKENS, OUTPUT_TOKENS, null, PROVIDER, null))
    }

    companion object {
        const val REPLY = "Hi from the local fake model."
        const val INPUT_TOKENS = 12
        const val OUTPUT_TOKENS = 8
        const val PROVIDER = "fake"
        private val DELTAS = listOf("Hi from ", "the local ", "fake model.")
    }
}
