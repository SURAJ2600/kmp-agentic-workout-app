// The coach loop end to end (plan M10 §3a: the go/no-go checks 2–8 and the 3 evals the day-1 spike ran; Koog failed
// check 8, see docs/learn/koog-ai-agents.md §12). REAL gateway, REAL Postgres (Testcontainers, migrated, as app_api)
// and the scripted fake model behind it. Each turn gets its own request id, so its ai_calls rows are found without
// deleting anything. Skipped automatically when Docker isn't running.
package app.yeahbuddy.server.companion

import app.yeahbuddy.model.companion.CompanionStreamEvent
import app.yeahbuddy.model.companion.SseEventCodec
import app.yeahbuddy.server.ai.AiCallContext
import app.yeahbuddy.server.ai.AiCalls
import app.yeahbuddy.server.ai.AiMessage
import app.yeahbuddy.server.ai.AiRepository
import app.yeahbuddy.server.ai.AiTask
import app.yeahbuddy.server.ai.BilledTo
import app.yeahbuddy.server.ai.DefaultAiGateway
import app.yeahbuddy.server.ai.FakeAiProvider
import app.yeahbuddy.server.ai.FakeFailure
import app.yeahbuddy.server.ai.KillSwitches
import app.yeahbuddy.server.ai.ProviderError
import app.yeahbuddy.server.ai.SpendGuard
import app.yeahbuddy.server.companion.agent.LoopCoachAgent
import app.yeahbuddy.server.companion.agent.TurnInput
import app.yeahbuddy.server.companion.agent.TurnOutput
import app.yeahbuddy.server.companion.agent.TurnSink
import app.yeahbuddy.server.core.db.Database
import app.yeahbuddy.server.core.db.TestPostgres
import app.yeahbuddy.server.core.db.TestPostgres.api
import app.yeahbuddy.server.core.db.TestPostgres.connectAs
import app.yeahbuddy.server.core.db.TestPostgres.owner
import app.yeahbuddy.server.core.db.TestPostgres.run
import ch.qos.logback.classic.Level
import io.ktor.client.request.preparePost
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.ContentType
import io.ktor.server.response.respondBytesWriter
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import io.ktor.server.testing.testApplication
import io.ktor.utils.io.readUTF8Line
import io.ktor.utils.io.writeStringUtf8
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer
import java.time.Clock
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@Testcontainers(disabledWithoutDocker = true)
class LoopCoachAgentIT {

    companion object {
        @Container
        @JvmStatic
        val postgres: PostgreSQLContainer = TestPostgres.container()

        private lateinit var apiDb: Database

        const val COACH = "local/coach"
        const val BACKUP = "local/coach-backup"
        const val FAILING = "local/fail-primary"
        const val PLAN_REPLY = "Here's your plan. Tap Start when you're ready."

        @BeforeAll
        @JvmStatic
        fun connect() {
            apiDb = Database.connect(app = postgres.api(), migrate = postgres.owner())
            asOwner(
                """
                INSERT INTO ai.model_prices (model, input_micros_per_mtok, output_micros_per_mtok, source) VALUES
                    ('$COACH', 0, 0, 'manual'), ('$BACKUP', 0, 0, 'manual'), ('$FAILING', 0, 0, 'manual');
                INSERT INTO ai.model_routes (task, primary_model, fallback_model, max_output_tokens, max_cost_micros)
                VALUES ('chat', '$COACH', '$BACKUP', 600, 10000);
                """,
            )
        }

        @AfterAll
        @JvmStatic
        fun close() = apiDb.close()

        private fun asOwner(sql: String) = postgres.connectAs(postgres.username, postgres.password) { it.run(sql) }
    }

    private val fake = FakeAiProvider { model -> FakeFailure(ProviderError.SERVER).takeIf { model == FAILING } }
    private val provider = RecordingProvider(fake)
    private val agent = LoopCoachAgent(
        DefaultAiGateway(
            repository = AiRepository(apiDb.exposed),
            killSwitches = KillSwitches(apiDb.exposed),
            spendGuard = SpendGuard(apiDb.exposed, Clock.systemUTC()),
            access = AllowAll,
            provider = provider,
        ),
    )

    private class Run(val ctx: AiCallContext, val output: TurnOutput, val events: List<CompanionStreamEvent>) {
        val text get() = events.filterIsInstance<CompanionStreamEvent.Delta>().joinToString("") { it.text }
    }

    private fun ctx() =
        AiCallContext(AiTask.CHAT, BilledTo.USER, "uid-1", UUID.randomUUID(), "req-${UUID.randomUUID()}")

    private fun turn(text: String, tools: FixtureTools = FixtureTools()): Run = runBlocking {
        val ctx = ctx()
        val events = CopyOnWriteArrayList<CompanionStreamEvent>()
        val input = TurnInput(ctx, listOf(AiMessage.System("You are a coach."), AiMessage.User(text)), tools.all)
        Run(ctx, agent.run(input) { events += it }, events)
    }

    private data class Row(val attempt: Int, val model: String, val status: String, val messageId: UUID?) {
        override fun toString() = "$attempt $model $status"
    }

    private fun rows(ctx: AiCallContext): List<Row> = transaction(apiDb.exposed) {
        AiCalls.selectAll().where { AiCalls.requestId eq ctx.requestId!! }
            .orderBy(AiCalls.createdAt to SortOrder.ASC)
            .map { Row(it[AiCalls.attempt].toInt(), it[AiCalls.model], it[AiCalls.status], it[AiCalls.messageId]) }
    }

    // ---- the 3 evals; every model call goes through the gateway; tool calls round-trip ----

    @Test
    fun `eval a - what should I train today - searches, proposes, shows a card, one ok row per model call`() {
        val requestsBefore = provider.requests.size

        val run = turn("What should I train today?")

        assertEquals(listOf("search_exercises", "propose_workout"), run.output.toolCalls.map { it.name })
        assertEquals(1, run.events.filterIsInstance<CompanionStreamEvent.Card>().size)
        assertEquals(PLAN_REPLY, run.text)
        assertEquals(run.text, run.output.text)
        assertEquals(3, run.output.modelCalls)
        assertEquals(3, provider.requests.size - requestsBefore, "model rounds")
        assertEquals(List(3) { Row(1, COACH, "ok", run.ctx.messageId) }, rows(run.ctx))

        // Round 2 got the exact call (id, name, JSON) back, and its result under the same id.
        val second = provider.requests[requestsBefore + 1].messages
        val call = run.output.toolCalls[0]
        assertTrue(second.contains(AiMessage.Assistant(null, listOf(call))), "call sent back: $second")
        val result = second.filterIsInstance<AiMessage.ToolResult>().single()
        assertEquals(call.id, result.toolCallId)
        assertTrue(result.text.contains("ex-squat"), "the tool result reaches the model")
    }

    @Test
    fun `eval b - what did I do last week - calls get_history and counts`() {
        val run = turn("What did I do last week?")

        assertEquals(listOf("get_history"), run.output.toolCalls.map { it.name })
        assertEquals("You trained 3 times in the last 7 days.", run.text)
    }

    @Test
    fun `eval c - hi - no tool calls, one model call`() {
        val run = turn("hi")

        assertEquals(emptyList(), run.output.toolCalls)
        assertEquals("Got it. Ask me for today's workout any time.", run.text)
        assertEquals(1, rows(run.ctx).size)
    }

    // ---- no hidden retries ----

    @Test
    fun `a failing primary gives exactly primary + fallback rows per round, never more`() {
        asOwner("UPDATE ai.model_routes SET primary_model = '$FAILING' WHERE task = 'chat'")
        try {
            val run = turn("What should I train today?")

            assertEquals(List(3) { listOf("1 $FAILING error", "2 $BACKUP ok") }.flatten(), rows(run.ctx).map { "$it" })
            assertEquals(PLAN_REPLY, run.text)
        } finally {
            asOwner("UPDATE ai.model_routes SET primary_model = '$COACH' WHERE task = 'chat'")
        }
    }

    // ---- text reaches an SSE client before the turn ends ----

    @Test
    fun `text reaches an SSE client while the turn is still running, then card order and done`() {
        val gate = CompletableDeferred<Unit>()
        provider.holdAfterFirstText = gate
        try {
            assertEquals(listOf("card", "delta", "delta", "delta", "done"), sseEventNames(gate))
        } finally {
            provider.holdAfterFirstText = null
        }
    }

    /** A test SSE route; the model holds after its first word until the CLIENT has read a delta (else: timeout). */
    private fun sseEventNames(gate: CompletableDeferred<Unit>): List<String> {
        val names = mutableListOf<String>()
        testApplication {
            routing {
                post("/turn") {
                    call.respondBytesWriter(ContentType.Text.EventStream) {
                        val sink = TurnSink { event ->
                            writeStringUtf8(SseEventCodec.encode(event))
                            flush()
                        }
                        agent.run(TurnInput(ctx(), listOf(AiMessage.User("Plan a workout")), FixtureTools().all), sink)
                        sink.emit(CompanionStreamEvent.Done("m-1", 0, "complete"))
                    }
                }
            }
            withTimeout(10_000) {
                client.preparePost("/turn").execute { response ->
                    val channel = response.bodyAsChannel()
                    var line = channel.readUTF8Line()
                    while (line != null) {
                        if (line.startsWith("event: ")) names += line.removePrefix("event: ")
                        if (line == "event: delta") gate.complete(Unit)
                        line = channel.readUTF8Line()
                    }
                }
            }
        }
        return names
    }

    // ---- cancelling the turn cancels the in-flight call ----

    @Test
    fun `cancelling the turn cancels the gateway call and nothing retries`() {
        provider.hang = true
        try {
            val before = provider.requests.size
            val ctx = ctx()
            val started = CompletableDeferred<Unit>()
            runBlocking {
                val job = launch(Dispatchers.Default) {
                    agent.run(TurnInput(ctx, listOf(AiMessage.User("hi")), FixtureTools().all)) {
                        started.complete(Unit)
                    }
                }
                withTimeout(10_000) { started.await() }
                job.cancel()
                job.join()
            }
            assertEquals(listOf("1 $COACH cancelled"), rows(ctx).map { "$it" })
            assertEquals(1, provider.requests.size - before, "one request, no retry")
        } finally {
            provider.hang = false
        }
    }

    // ---- the user's words never reach the logs ----

    @Test
    fun `with every logger at DEBUG a canary in the user message never reaches the logs`() {
        val canary = "canary-${UUID.randomUUID()}"

        val (_, lines) = LogCapture.capture(Level.DEBUG) { turn("What should I train today? $canary") }

        assertTrue(lines.isNotEmpty(), "the capture works (the gateway logs every call)")
        assertEquals(emptyList(), lines.filter { canary in it })
    }

    @Test
    fun `a failing tool never logs the arguments the model copied from the user`() {
        val canary = "canary-${UUID.randomUUID()}"
        provider.echoQuery = canary
        try {
            val (run, lines) = LogCapture.capture(Level.DEBUG) {
                turn("Find me $canary", FixtureTools(failing = setOf("search_exercises")))
            }

            assertTrue(lines.any { "coach_tool_failed tool=search_exercises" in it }, "the failure is logged")
            assertEquals(emptyList(), lines.filter { canary in it })
            assertEquals("I couldn't find exercises for that.", run.text, "the model got an error result, not a crash")
        } finally {
            provider.echoQuery = null
        }
    }
}
