// A fake M10 companion API (+ M11 memory, docs/plans/M11-interfaces.md §1) on Ktor's MockEngine, answering on the
// caller's thread (Unconfined) so store tests run in virtual time. Sensible defaults (personas, the companion once
// saved, an empty history, no memories); a test queues other answers per route with [on]: JSON with a status, an SSE
// body, a stream that breaks after some frames, or no connection at all.
package app.yeahbuddy.testing

import app.yeahbuddy.model.account.CompanionDto
import app.yeahbuddy.model.companion.CardDto
import app.yeahbuddy.model.companion.ChatMessageDto
import app.yeahbuddy.model.companion.CompanionStreamEvent
import app.yeahbuddy.model.companion.MessagePage
import app.yeahbuddy.model.companion.PersonaListResponse
import app.yeahbuddy.model.companion.PersonaPresetDto
import app.yeahbuddy.model.companion.SseEventCodec
import app.yeahbuddy.model.memory.MemoryDto
import app.yeahbuddy.model.memory.MemoryListResponse
import app.yeahbuddy.network.ApiClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockEngineConfig
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.InternalAPI
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.io.Buffer
import kotlinx.io.IOException
import kotlinx.io.Source
import kotlinx.io.writeString
import kotlinx.serialization.json.Json
import kotlin.time.Instant

class FakeCompanionServer {
    sealed interface Reply {
        data class Json(val status: HttpStatusCode, val body: String, val retryAfter: Long? = null) : Reply

        /** 200 with these SSE events, then the body ends. */
        data class Sse(val events: List<CompanionStreamEvent>, val raw: String = "") : Reply

        /**
         * 200 with these events, then the connection drops: when [drop] completes, or (null) shortly after on real
         * time. Store tests in virtual time pass [drop], so polling doesn't start while they wait.
         */
        data class Broken(val events: List<CompanionStreamEvent>, val drop: CompletableDeferred<Unit>? = null) : Reply

        data object Offline : Reply
    }

    /** "METHOD /path" and the request body, in order. */
    val requests = RequestLog<Pair<String, String>>()

    /** Every Idempotency-Key header sent, in order. */
    val idempotencyKeys = RequestLog<String>()

    var companion: CompanionDto? = null
    var personas: List<PersonaPresetDto> = PERSONAS
    var history: MessagePage = MessagePage(emptyList())

    /** What GET /v1/memories lists; DELETE answers 204 (and doesn't change it). */
    var memories: List<MemoryDto> = emptyList()

    private val queued = mutableMapOf<String, ArrayDeque<Reply>>()

    /** The next calls to [route] ("POST /v1/companion/messages"; a prefix) answer [replies] in order. */
    fun on(route: String, vararg replies: Reply) {
        queued.getOrPut(route) { ArrayDeque() }.addAll(replies)
    }

    fun routes(): List<String> = requests.map { it.first }

    fun bodiesOf(route: String): List<String> = requests.filter { it.first.startsWith(route) }.map { it.second }

    val engine = MockEngine(
        MockEngineConfig().apply {
            dispatcher = Dispatchers.Unconfined
            addHandler { request ->
                val route = "${request.method.value} ${request.url.encodedPath}"
                requests += route to request.body.toByteArray().decodeToString()
                request.headers["Idempotency-Key"]?.let { idempotencyKeys += it }
                val reply = queued.entries.firstOrNull { route.startsWith(it.key) }?.value?.removeFirstOrNull()
                reply?.let { answer(it) } ?: defaultReply(route, requests.last().second)
            }
        },
    )

    fun api() = ApiClient(engine, baseUrl = { BASE_URL }, tokens = { "token" })

    private fun MockRequestHandleScope.answer(reply: Reply) = when (reply) {
        is Reply.Json -> respond(
            reply.body,
            reply.status,
            reply.retryAfter?.let {
                headersOf(HttpHeaders.ContentType to listOf(JSON), HttpHeaders.RetryAfter to listOf("$it"))
            } ?: JSON_HEADERS,
        )

        is Reply.Sse -> respond(frames(reply.events) + reply.raw, HttpStatusCode.OK, SSE_HEADERS)

        is Reply.Broken -> respond(DroppingChannel(frames(reply.events), reply.drop), HttpStatusCode.OK, SSE_HEADERS)

        Reply.Offline -> throw IOException("connection refused")
    }

    private fun MockRequestHandleScope.defaultReply(route: String, body: String) = when (route) {
        "GET /v1/companion/personas" -> ok(json.encodeToString(PersonaListResponse(personas)))

        "GET /v1/companion" ->
            companion?.let { ok(json.encodeToString(it)) } ?: error(HttpStatusCode.NotFound, "not_found")

        "PUT /v1/companion" -> {
            companion = json.decodeFromString(body)
            ok(body)
        }

        "GET /v1/companion/messages" -> ok(json.encodeToString(history))

        "POST /v1/companion/reset" -> {
            companion = null
            history = MessagePage(emptyList())
            respond("", HttpStatusCode.NoContent)
        }

        "GET /v1/memories" -> ok(json.encodeToString(MemoryListResponse(memories, memories.size)))

        else -> if (route.startsWith("POST /v1/companion/cards/") || route.endsWith("/report") ||
            route.startsWith("DELETE /v1/memories")
        ) {
            respond("", HttpStatusCode.NoContent)
        } else {
            error(HttpStatusCode.NotFound, "not_found")
        }
    }

    private fun MockRequestHandleScope.ok(body: String) = respond(body, HttpStatusCode.OK, JSON_HEADERS)

    private fun MockRequestHandleScope.error(status: HttpStatusCode, code: String) =
        respond(errorJson(code), status, JSON_HEADERS)

    companion object {
        const val BASE_URL = "http://localhost:8080/"
        private const val JSON = "application/json"
        private val JSON_HEADERS = headersOf(HttpHeaders.ContentType, JSON)
        private val SSE_HEADERS = headersOf(HttpHeaders.ContentType, "text/event-stream")
        val json = Json { encodeDefaults = true }

        /** The five coach styles in list order, as the server sends them (M10 builds still get 3 sample lines). */
        val PERSONAS = listOf(
            style("p-friend", "friend", "Friend", "Warm and fun.", "Look at you go!"),
            style("p-motivator", "motivator", "Motivator", "High energy.", "One more!"),
            style("p-coach", "coach", "Real coach", "Honest and demanding.", "Go."),
            style("p-drill", "drill_sergeant", "Drill sergeant", "Short orders.", "Move."),
            style("p-teacher", "teacher", "Teacher", "Patient.", "Slow down."),
        )

        private fun style(id: String, key: String, name: String, description: String, line: String) =
            PersonaPresetDto(id, key, name, description, line, List(3) { line })

        fun errorJson(code: String) = """{"error":{"code":"$code","message":"$code","requestId":"req-1"}}"""

        fun json(status: HttpStatusCode, code: String, retryAfter: Long? = null) =
            Reply.Json(status, errorJson(code), retryAfter)

        fun sse(vararg events: CompanionStreamEvent) = Reply.Sse(events.toList())

        fun frames(events: List<CompanionStreamEvent>) = events.joinToString("") { SseEventCodec.encode(it) }

        private val CREATED = Instant.parse("2026-11-25T10:00:00Z")

        fun message(id: String, role: String, content: String, status: String, vararg cards: CardDto) =
            ChatMessageDto(id, role, "chat", content, cards.toList(), status = status, createdAt = CREATED)
    }
}

/** A body that serves [text], then fails like a reset connection when the reader asks for more. */
private const val DROP_AFTER_MS = 100L

@OptIn(InternalAPI::class)
private class DroppingChannel(text: String, private val drop: CompletableDeferred<Unit>?) : ByteReadChannel {
    private val buffer = Buffer().apply { writeString(text) }
    private var dropped: Throwable? = null

    override val closedCause: Throwable? get() = dropped
    override val isClosedForRead: Boolean get() = dropped != null && buffer.exhausted()
    override val readBuffer: Source get() = buffer

    override suspend fun awaitContent(min: Int): Boolean {
        if (buffer.size >= min) return true
        // Ktor copies the body through its own channel, and a copy that fails drops what the reader hasn't taken yet:
        // let the reader take the text first (real time: the copy runs off the test scheduler).
        drop?.await() ?: withContext(Dispatchers.Default) { delay(DROP_AFTER_MS) }
        throw IOException("connection reset").also { dropped = it }
    }

    override fun cancel(cause: Throwable?) {
        if (dropped == null) dropped = cause ?: IOException("cancelled")
    }
}
