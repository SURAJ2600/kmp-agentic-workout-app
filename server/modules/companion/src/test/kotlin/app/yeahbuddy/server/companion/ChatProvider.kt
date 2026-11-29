// The model behind the chat route tests: the scripted fake (docs/plans/M10-interfaces.md §10) plus switches a test
// flips to make one situation happen. Requests are recorded.
package app.yeahbuddy.server.companion

import app.yeahbuddy.server.ai.AiMessage
import app.yeahbuddy.server.ai.AiProvider
import app.yeahbuddy.server.ai.AiRequest
import app.yeahbuddy.server.ai.AiToolCall
import app.yeahbuddy.server.ai.FakeAiProvider
import app.yeahbuddy.server.ai.FinishReason
import app.yeahbuddy.server.ai.ProviderError
import app.yeahbuddy.server.ai.ProviderEvent
import app.yeahbuddy.server.ai.ProviderException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import java.util.concurrent.CopyOnWriteArrayList

class ChatProvider : AiProvider {
    private val fake = FakeAiProvider()
    val requests = CopyOnWriteArrayList<AiRequest>()

    /** Waits after the first text of every reply until completed. */
    @Volatile var hold: CompletableDeferred<Unit>? = null

    /** Sends "Partial " and then fails (after text: no fallback, the turn ends with an error event). */
    @Volatile var failAfterText = false

    /** Answers with the user's own words (to send hostile text through the stream). */
    @Volatile var echo = false

    /** The provider's content filter stops the reply after some text. */
    @Volatile var contentFilter = false

    /** The first round asks for search_exercises after some text and runs this before it ends. */
    @Volatile var afterFirstRound: (() -> Unit)? = null

    override fun stream(model: String, request: AiRequest, maxOutputTokens: Int): Flow<ProviderEvent> = flow {
        requests += request
        val last = request.messages.last()
        val hook = afterFirstRound
        when {
            failAfterText -> {
                emit(ProviderEvent.Text("Partial "))
                throw ProviderException(ProviderError.SERVER)
            }

            echo -> {
                emit(ProviderEvent.Text((last as AiMessage.User).text))
                emit(done(FinishReason.STOP))
            }

            contentFilter -> {
                emit(ProviderEvent.Text("Something the filter "))
                emit(done(FinishReason.CONTENT_FILTER))
            }

            hook != null && last is AiMessage.User -> {
                emit(ProviderEvent.Text("Let me look. "))
                emit(ProviderEvent.ToolCalls(listOf(AiToolCall("call_1", "search_exercises", "{}"))))
                hook()
                emit(done(FinishReason.TOOL_CALLS))
            }

            else -> {
                var first = true
                fake.stream(model, request, maxOutputTokens).collect {
                    emit(it)
                    if (first && it is ProviderEvent.Text) {
                        first = false
                        hold?.await()
                    }
                }
            }
        }
    }

    private fun done(finish: FinishReason) = ProviderEvent.Done(finish, 10, 5, null, "test", null)
}
