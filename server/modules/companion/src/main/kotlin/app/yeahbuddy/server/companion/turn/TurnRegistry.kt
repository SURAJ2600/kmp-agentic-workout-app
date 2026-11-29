// The turns running on THIS server instance, by user message id (in memory). A LiveTurn keeps every event it sent,
// so a phone that reconnects with the same message id gets the events so far and then the live ones ("attach"), and
// GET /v1/companion/messages/{id} can show the partial reply. A turn on another instance isn't here: the routes
// answer 409 turn_in_progress for it instead.
package app.yeahbuddy.server.companion.turn

import app.yeahbuddy.model.companion.CompanionStreamEvent
import app.yeahbuddy.server.core.http.ApiException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.transformWhile
import kotlinx.coroutines.flow.update
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

class TurnRegistry {
    private val live = ConcurrentHashMap<UUID, LiveTurn>()

    /** Registers a new turn for [messageId]; null when one is already running here (the caller attaches instead). */
    fun open(uid: String, messageId: UUID): LiveTurn? {
        val turn = LiveTurn(uid, messageId)
        return if (live.putIfAbsent(messageId, turn) == null) turn else null
    }

    operator fun get(messageId: UUID): LiveTurn? = live[messageId]

    /** [uid]'s turns running here (a companion reset cancels them). */
    fun of(uid: String): List<LiveTurn> = live.values.filter { it.uid == uid }

    fun close(turn: LiveTurn) {
        live.remove(turn.messageId, turn)
    }
}

class LiveTurn(val uid: String, val messageId: UUID) {
    private val events = MutableStateFlow<List<CompanionStreamEvent>>(emptyList())

    /** The coroutine running the turn (set right after it starts). */
    @Volatile
    var job: Job? = null

    /**
     * The error when the turn failed BEFORE anything was sent (gateway 402/503, or 403 consent_required): the route
     * then answers with a plain HTTP error instead of a stream (plan M10 §3b "lazy commit").
     */
    @Volatile
    var failedBeforeStart: ApiException? = null
        private set

    fun emit(event: CompanionStreamEvent) = events.update { it + event }

    /** Ends the turn with [event] (Done or Error); [early] is set when nothing was sent before it. */
    fun end(event: CompanionStreamEvent, early: ApiException? = null) {
        if (events.value.isEmpty()) failedBeforeStart = early
        emit(event)
    }

    /** Every event from the first, then the live ones, up to and including Done or Error. */
    fun stream(): Flow<CompanionStreamEvent> = flow {
        var sent = 0
        emitAll(
            events.transformWhile { all ->
                var open = true
                while (open && sent < all.size) {
                    val event = all[sent++]
                    emit(event)
                    open = !event.isTerminal()
                }
                open
            },
        )
    }

    /** Waits for the first event (lazy commit: nothing is answered before it). */
    suspend fun first(): CompanionStreamEvent = events.first { it.isNotEmpty() }.first()

    /** The reply text so far. */
    fun text(): String = events.value.filterIsInstance<CompanionStreamEvent.Delta>().joinToString("") { it.text }
}

fun CompanionStreamEvent.isTerminal() = this is CompanionStreamEvent.Done || this is CompanionStreamEvent.Error
