// The gateway end to end: REAL Postgres (Testcontainers, migrated by the real SQL, running as app_api) and the REAL
// OpenRouterProvider talking to a fake OpenRouter (Ktor MockEngine, like OkHttp's MockWebServer). Each test picks
// what each model answers, then checks the reply, the ai_calls rows (found by a per-test request id: the table is
// append-only, so nothing is ever deleted), the spend day and what the access policy saw.
// Every test uses its own spend day, so money from one test never counts against another.
// Skipped automatically when Docker isn't running.
package app.yeahbuddy.server.ai

import app.yeahbuddy.server.core.db.Database
import app.yeahbuddy.server.core.db.TestPostgres
import app.yeahbuddy.server.core.db.TestPostgres.api
import app.yeahbuddy.server.core.db.TestPostgres.connectAs
import app.yeahbuddy.server.core.db.TestPostgres.owner
import app.yeahbuddy.server.core.db.TestPostgres.queryInt
import app.yeahbuddy.server.core.db.TestPostgres.run
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpResponseData
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import io.ktor.utils.io.ByteChannel
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.writeStringUtf8
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer
import java.math.BigDecimal
import java.sql.DriverManager
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicLong
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@Testcontainers(disabledWithoutDocker = true)
class AiGatewayIT {

    companion object {
        @Container
        @JvmStatic
        val postgres: PostgreSQLContainer = TestPostgres.container()

        private lateinit var apiDb: Database
        private val nextDay = AtomicLong()

        const val PRIMARY = "test/primary"
        const val FALLBACK = "test/fallback"
        const val PRICEY = "test/pricey"

        @BeforeAll
        @JvmStatic
        fun connect() {
            apiDb = Database.connect(app = postgres.api(), migrate = postgres.owner())
            // Fallback output is 10× pricier than primary, so a spend limit can fit one attempt and not the other.
            asOwner(
                """
                INSERT INTO ai.model_prices (model, input_micros_per_mtok, output_micros_per_mtok, source) VALUES
                    ('$PRIMARY', 1000000, 2000000, 'manual'),
                    ('$FALLBACK', 1000000, 20000000, 'manual'),
                    ('$PRICEY', 1000000, 1000000, 'manual');
                INSERT INTO ai.model_routes (task, primary_model, fallback_model, max_output_tokens, max_cost_micros)
                VALUES ('chat', '$PRIMARY', '$FALLBACK', 100, 10000);
                INSERT INTO ai.model_routes (task, primary_model, max_output_tokens, max_cost_micros)
                VALUES ('memory_upkeep', '$PRIMARY', 100, 10000),
                       ('report_summary', '$PRICEY', 100, 1);
                INSERT INTO ai.model_routes (task, primary_model, max_output_tokens, max_cost_micros, enabled)
                VALUES ('proactive', '$PRIMARY', 100, 10000, false);
                """,
            )
        }

        @AfterAll
        @JvmStatic
        fun close() = apiDb.close()

        private fun asOwner(sql: String) = postgres.connectAs(postgres.username, postgres.password) { it.run(sql) }
    }

    // ---- fake OpenRouter: each model answers what the test says; unknown models get a 500 ----

    private val answers = ConcurrentHashMap<String, suspend MockRequestHandleScope.() -> HttpResponseData>()
    private val requestedModels = CopyOnWriteArrayList<String>()

    private val provider = OpenRouterProvider(
        client = HttpClient(
            MockEngine { request ->
                val body = Json.parseToJsonElement((request.body as TextContent).text).jsonObject
                val model = body.getValue("model").jsonPrimitive.content
                requestedModels += model
                answers[model]?.invoke(this) ?: respond("", HttpStatusCode.InternalServerError)
            },
        ),
        apiKey = "test-key",
        baseUrl = "https://openrouter.test/api/v1",
        appTitle = "YeahBuddy",
        referer = "https://yeahbuddy.invalid",
    )

    private fun MockRequestHandleScope.sse(vararg lines: String) = respond(
        content = ByteReadChannel(lines.joinToString("\n", postfix = "\n")),
        status = HttpStatusCode.OK,
        headers = headersOf(HttpHeaders.ContentType, ContentType.Text.EventStream.toString()),
    )

    /** A normal reply in two deltas; OpenRouter reports cost 0.000123 USD = 123 micros (130 with the 5.5 % fee). */
    private fun reply(
        first: String = "Hello ",
        second: String = "there",
        cost: String = "0.000123",
    ): suspend MockRequestHandleScope.() -> HttpResponseData = {
        sse(
            ": OPENROUTER PROCESSING",
            """data: {"id":"gen-1","provider":"TestCo","choices":[{"delta":{"content":"$first"}}]}""",
            """data: {"id":"gen-1","choices":[{"delta":{"content":"$second"},"finish_reason":"stop"}]}""",
            """data: {"id":"gen-1","choices":[],"usage":{"prompt_tokens":20,"completion_tokens":5,"cost":$cost}}""",
            "data: [DONE]",
        )
    }

    private fun status(
        code: Int,
        body: String = """{"error":{"code":$code,"message":"nope"}}""",
    ): suspend MockRequestHandleScope.() -> HttpResponseData = { respond(body, HttpStatusCode.fromValue(code)) }

    // ---- gateway under test ----

    private val day: LocalDate = LocalDate.of(2031, 1, 1).plusDays(nextDay.getAndIncrement())
    private val requestId = "req-${UUID.randomUUID()}"
    private val userId = "uid-${UUID.randomUUID()}"
    private val prompt = AiRequest(listOf(AiMessage.System("Reply briefly."), AiMessage.User("Say hello.")))

    private fun gateway(
        access: AccessPolicy = RecordingPolicy(),
        config: AiGatewayConfig = AiGatewayConfig(),
        provider: AiProvider = this.provider,
    ) = DefaultAiGateway(
        repository = AiRepository(apiDb.exposed),
        killSwitches = KillSwitches(apiDb.exposed),
        spendGuard = SpendGuard(
            apiDb.exposed,
            Clock.fixed(day.atTime(12, 0).toInstant(ZoneOffset.UTC), ZoneOffset.UTC),
        ),
        access = access,
        provider = provider,
        config = config,
    )

    private fun chat() = AiCallContext(AiTask.CHAT, BilledTo.USER, userId, requestId = requestId)

    private fun system(task: AiTask) = AiCallContext(task, BilledTo.SYSTEM, null, requestId = requestId)

    /** Counts what the gateway asked of the policy, and checks the ai_calls row exists before settle. */
    private inner class RecordingPolicy(private val maxCost: Long? = null) : AccessPolicy {
        val events = CopyOnWriteArrayList<String>()

        override suspend fun reserve(request: AccessRequest): AccessDecision {
            assertEquals(userId, request.userId)
            assertTrue(request.estimatedCostMicros > 0, "estimate")
            events += "reserve"
            return AccessDecision.Granted(
                object : AccessTicket {
                    override fun creditsFor(costMicros: Long) = 3

                    override suspend fun settle(costMicros: Long, aiCallId: UUID) {
                        val row = rows().single { it.id == aiCallId }
                        events += "settle:${row.status}:$costMicros"
                    }

                    override suspend fun release() {
                        events += "release"
                    }
                },
                maxCost,
            )
        }
    }

    private data class Row(
        val id: UUID,
        val attempt: Int,
        val model: String,
        val status: String,
        val errorCode: String?,
        val costMicros: Long,
        val costSource: String,
        val credits: Int,
    ) {
        val summary get() = "$attempt $model $status ${errorCode ?: "-"}"
    }

    private fun rows(): List<Row> = transaction(apiDb.exposed) {
        AiCalls.selectAll().where { AiCalls.requestId eq requestId }
            .orderBy(AiCalls.attempt to SortOrder.ASC, AiCalls.createdAt to SortOrder.ASC)
            .map {
                Row(
                    it[AiCalls.id],
                    it[AiCalls.attempt].toInt(),
                    it[AiCalls.model],
                    it[AiCalls.status],
                    it[AiCalls.errorCode],
                    it[AiCalls.costMicros],
                    it[AiCalls.costSource],
                    it[AiCalls.creditsCharged],
                )
            }
    }

    private fun summaries() = rows().map { it.summary }

    private fun spendDay(): Pair<Int, Int> = postgres.connectAs(postgres.username, postgres.password) {
        it.queryInt("SELECT coalesce((SELECT spent_micros FROM ai.spend_days WHERE day = DATE '$day'), -1)") to
            it.queryInt("SELECT coalesce((SELECT reserved_micros FROM ai.spend_days WHERE day = DATE '$day'), -1)")
    }

    private fun <T> withSwitchesOff(vararg keys: String, block: () -> T): T {
        val values = keys.joinToString { "('$it', true, 'test')" }
        asOwner(
            "INSERT INTO ai.kill_switches (key, is_off, reason) VALUES $values " +
                "ON CONFLICT (key) DO UPDATE SET is_off = true, reason = 'test'",
        )
        try {
            return block()
        } finally {
            asOwner("UPDATE ai.kill_switches SET is_off = false, reason = NULL")
        }
    }

    private fun <T> withLimits(soft: Long, hard: Long?, block: () -> T): T {
        asOwner("UPDATE ai.spend_settings SET soft_limit_micros = $soft, hard_limit_micros = $hard")
        try {
            return block()
        } finally {
            asOwner("UPDATE ai.spend_settings SET soft_limit_micros = 2000000, hard_limit_micros = 4000000")
        }
    }

    // ---- happy path ----

    @Test
    fun `happy path streams the reply, writes one ok row with provider cost plus fee and settles spend`() =
        runBlocking<Unit> {
            answers[PRIMARY] = reply()
            val policy = RecordingPolicy()

            val events = gateway(policy).stream(chat(), prompt).toList()

            assertEquals(
                listOf(AiStreamEvent.TextDelta("Hello "), AiStreamEvent.TextDelta("there")),
                events.dropLast(1),
            )
            val result = (events.last() as AiStreamEvent.Finished).result
            assertEquals("Hello there", result.text)
            assertEquals(PRIMARY to 1, result.model to result.attempt)
            assertEquals(AiUsage(20, 5, 130, estimated = false), result.usage)
            assertEquals(3, result.creditsCharged)
            val row = rows().single()
            assertEquals("1 $PRIMARY ok -", row.summary)
            assertEquals(Triple(130L, "provider", 3), Triple(row.costMicros, row.costSource, row.credits))
            assertEquals(result.callId, row.id)
            assertEquals(130 to 0, spendDay(), "spent, nothing left reserved")
            assertEquals(listOf("reserve", "settle:ok:130"), policy.events)
        }

    @Test
    fun `complete returns the same result as one value`() = runBlocking<Unit> {
        answers[PRIMARY] = reply()

        val result = gateway().complete(chat(), prompt)

        assertEquals("Hello there", result.text)
        assertEquals(FinishReason.STOP, result.finishReason)
        assertEquals(listOf("1 $PRIMARY ok -"), summaries())
    }

    // ---- fallback ----

    @Test
    fun `primary 500 falls back - two rows, error then ok`() = runBlocking<Unit> {
        answers[PRIMARY] = status(500)
        answers[FALLBACK] = reply()

        val result = gateway().complete(chat(), prompt)

        assertEquals(FALLBACK to 2, result.model to result.attempt)
        assertEquals(listOf("1 $PRIMARY error provider_5xx", "2 $FALLBACK ok -"), summaries())
        assertEquals(listOf(PRIMARY, FALLBACK), requestedModels)
        assertEquals(0L, rows().first().costMicros, "a refused request costs nothing")
    }

    @Test
    fun `no first token in time falls back`() = runBlocking<Unit> {
        answers[PRIMARY] = {
            delay(10_000)
            respond("", HttpStatusCode.OK)
        }
        answers[FALLBACK] = reply()
        val started = System.nanoTime()

        val result = gateway(config = AiGatewayConfig(firstTokenMs = 300)).complete(chat(), prompt)

        assertEquals(2, result.attempt)
        assertEquals(listOf("1 $PRIMARY timeout timeout", "2 $FALLBACK ok -"), summaries())
        assertTrue((System.nanoTime() - started) / 1_000_000 < 5_000, "gave up on the primary early")
    }

    @Test
    fun `both models fail - model_unavailable, two rows, ticket released`() = runBlocking<Unit> {
        answers[PRIMARY] = status(500)
        answers[FALLBACK] = status(429)
        val policy = RecordingPolicy()

        assertFailsWith<AiModelUnavailable> { gateway(policy).complete(chat(), prompt) }

        assertEquals(listOf("1 $PRIMARY error provider_5xx", "2 $FALLBACK error rate_limited"), summaries())
        assertEquals(listOf("reserve", "release"), policy.events)
        assertEquals(0 to 0, spendDay())
    }

    @Test
    fun `a route without fallback makes one attempt`() = runBlocking<Unit> {
        answers[PRIMARY] = status(503)

        assertFailsWith<AiModelUnavailable> { gateway().complete(system(AiTask.MEMORY_UPKEEP), prompt) }

        assertEquals(listOf("1 $PRIMARY error provider_5xx"), summaries())
        assertEquals(listOf(PRIMARY), requestedModels)
    }

    @Test
    fun `401 does not fall back - the key is wrong for every model`() = runBlocking<Unit> {
        answers[PRIMARY] = status(401)
        answers[FALLBACK] = reply()

        val (_, logs) = LogCapture.capture {
            runBlocking { assertFailsWith<AiModelUnavailable> { gateway().complete(chat(), prompt) } }
        }

        assertEquals(listOf(PRIMARY), requestedModels, "no second request")
        assertEquals(listOf("1 $PRIMARY error provider_unauthorized"), summaries())
        assertTrue(logs.any { "ai_provider_account_problem code=provider_unauthorized" in it })
        assertFalse(logs.any { "test-key" in it }, "the key is never logged")
    }

    @Test
    fun `a stream that breaks after text has been shown does not fall back, but complete does`() = runBlocking<Unit> {
        answers[PRIMARY] = {
            sse(
                """data: {"choices":[{"delta":{"content":"Hel"}}]}""",
                """data: {"error":{"code":502,"message":"upstream died"}}""",
            )
        }
        answers[FALLBACK] = reply()
        val seen = mutableListOf<AiStreamEvent>()

        assertFailsWith<AiModelUnavailable> { gateway().stream(chat(), prompt).collect { seen += it } }

        assertEquals(listOf<AiStreamEvent>(AiStreamEvent.TextDelta("Hel")), seen)
        assertEquals(listOf("1 $PRIMARY error stream_error"), summaries())
        assertEquals("estimated", rows().single().costSource, "text arrived, so it may be billed")

        val buffered = gateway().complete(chat(), prompt)

        assertEquals("Hello there", buffered.text, "nothing was shown yet, so complete may retry")
    }

    @Test
    fun `a stream that stalls after its first text times out - stream keeps the text, complete falls back`() =
        runBlocking<Unit> {
            answers[PRIMARY] = {
                val body = ByteChannel(autoFlush = true) // never closed: the model goes quiet after one delta
                body.writeStringUtf8("data: {\"choices\":[{\"delta\":{\"content\":\"Hel\"}}]}\n")
                respond(body, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "text/event-stream"))
            }
            answers[FALLBACK] = reply()
            val quick = AiGatewayConfig(attemptMs = 300)
            val seen = mutableListOf<AiStreamEvent>()

            assertFailsWith<AiModelUnavailable> {
                gateway(config = quick).stream(chat(), prompt).collect { seen += it }
            }

            assertEquals(listOf<AiStreamEvent>(AiStreamEvent.TextDelta("Hel")), seen)
            assertEquals(listOf("1 $PRIMARY timeout timeout"), summaries(), "text was shown: no fallback")

            val buffered = gateway(config = quick).complete(chat(), prompt)

            assertEquals("Hello there", buffered.text)
            assertEquals(
                listOf("1 $PRIMARY timeout timeout", "1 $PRIMARY timeout timeout", "2 $FALLBACK ok -"),
                summaries(),
            )
        }

    // ---- kill switches ----

    @Test
    fun `all switches off every task before any request`() = runBlocking<Unit> {
        withSwitchesOff("all") {
            runBlocking {
                val error = assertFailsWith<AiBlocked> { gateway().complete(system(AiTask.MEMORY_UPKEEP), prompt) }
                assertEquals("kill_switch", error.why)
            }
        }

        assertEquals(emptyList(), requestedModels)
        assertEquals(listOf("1 $PRIMARY blocked kill_switch"), summaries())
    }

    @Test
    fun `companion off blocks chat but not memory upkeep`() = runBlocking<Unit> {
        answers[PRIMARY] = reply()
        withSwitchesOff("companion") {
            runBlocking {
                assertFailsWith<AiBlocked> { gateway().complete(chat(), prompt) }
                gateway().complete(system(AiTask.MEMORY_UPKEEP), prompt)
            }
        }

        assertEquals(listOf("1 $PRIMARY blocked kill_switch", "1 $PRIMARY ok -"), summaries())
        assertEquals(listOf(PRIMARY), requestedModels)
    }

    @Test
    fun `task chat off blocks chat`() = runBlocking<Unit> {
        withSwitchesOff("task:chat") {
            runBlocking { assertFailsWith<AiBlocked> { gateway().stream(chat(), prompt).toList() } }
        }

        assertEquals(emptyList(), requestedModels)
        assertEquals(listOf("1 $PRIMARY blocked kill_switch"), summaries())
    }

    @Test
    fun `primary model off goes straight to the fallback`() = runBlocking<Unit> {
        answers[FALLBACK] = reply()

        val result = withSwitchesOff("model:$PRIMARY") { runBlocking { gateway().complete(chat(), prompt) } }

        assertEquals(2, result.attempt)
        assertEquals(listOf(FALLBACK), requestedModels)
        assertEquals(listOf("1 $PRIMARY blocked kill_switch", "2 $FALLBACK ok -"), summaries())
    }

    @Test
    fun `both models off is companion_paused`() = runBlocking<Unit> {
        val policy = RecordingPolicy()
        withSwitchesOff("model:$PRIMARY", "model:$FALLBACK") {
            runBlocking {
                val error = assertFailsWith<AiBlocked> { gateway(policy).complete(chat(), prompt) }
                assertEquals("companion_paused" to "kill_switch", error.code to error.why)
            }
        }

        assertEquals(emptyList(), requestedModels)
        assertEquals(listOf("1 $PRIMARY blocked kill_switch", "2 $FALLBACK blocked kill_switch"), summaries())
        assertEquals(listOf("reserve", "release"), policy.events)
    }

    // ---- spend guard ----

    @Test
    fun `the spend guard blocks before any request`() = runBlocking<Unit> {
        withLimits(soft = 1, hard = 1) {
            runBlocking {
                val error = assertFailsWith<AiBlocked> { gateway().complete(chat(), prompt) }
                assertEquals("spend_guard", error.why)
            }
        }

        assertEquals(emptyList(), requestedModels)
        assertEquals(listOf("1 $PRIMARY blocked spend_guard", "2 $FALLBACK blocked spend_guard"), summaries())
    }

    @Test
    fun `the spend guard can allow the primary and block the pricier fallback`() = runBlocking<Unit> {
        // Worst cases (fee incl.): primary ≈ 220 micros, fallback ≈ 2,120 micros. A 1,000 limit fits only the first.
        answers[PRIMARY] = status(500)
        answers[FALLBACK] = reply()

        withLimits(soft = 1_000, hard = 1_000) {
            runBlocking {
                val error = assertFailsWith<AiBlocked> { gateway().complete(chat(), prompt) }
                assertEquals("spend_guard", error.why)
            }
        }

        assertEquals(listOf(PRIMARY), requestedModels)
        assertEquals(listOf("1 $PRIMARY error provider_5xx", "2 $FALLBACK blocked spend_guard"), summaries())
        assertEquals(0 to 0, spendDay())
    }

    // ---- cancel ----

    @Test
    fun `a caller that stops mid-stream leaves a cancelled row with estimated cost, settled spend, released ticket`() =
        runBlocking<Unit> {
            answers[PRIMARY] = reply()
            val policy = RecordingPolicy()

            val firstOnly = gateway(policy).stream(chat(), prompt).take(1).toList()

            assertEquals(listOf<AiStreamEvent>(AiStreamEvent.TextDelta("Hello ")), firstOnly)
            val row = rows().single()
            assertEquals("1 $PRIMARY cancelled cancelled", row.summary)
            assertEquals("estimated", row.costSource)
            assertTrue(row.costMicros > 0, "the input was sent, so it is counted")
            assertEquals(row.costMicros.toInt() to 0, spendDay(), "settled with the estimate, nothing reserved")
            assertEquals(listOf("reserve", "release"), policy.events)
        }

    @Test
    fun `a caller cancelled while the reserve commits still gets its spend settled`() = runBlocking<Unit> {
        answers[PRIMARY] = reply()
        val policy = RecordingPolicy()
        asOwner("INSERT INTO ai.spend_days (day) VALUES (DATE '$day')")
        // Another transaction holds the day row, so the gateway's reserve UPDATE waits. The caller is cancelled while
        // it waits; then the row is let go and the reserve commits into a coroutine that is already cancelled.
        DriverManager.getConnection(postgres.jdbcUrl, postgres.username, postgres.password).use { holder ->
            holder.autoCommit = false
            holder.run("UPDATE ai.spend_days SET updated_at = now() WHERE day = DATE '$day'")
            val call = async(Dispatchers.IO) { gateway(policy).complete(chat(), prompt) }
            withTimeout(10_000) {
                while (reservesWaiting() == 0) delay(20)
            }
            call.cancel()
            holder.commit()
            runCatching { call.await() }
        }

        val row = rows().single()
        assertEquals("1 $PRIMARY cancelled cancelled", row.summary)
        assertEquals(emptyList(), requestedModels, "cancelled before the request")
        assertEquals(row.costMicros.toInt() to 0, spendDay(), "settled, nothing left reserved")
        assertEquals(listOf("reserve", "release"), policy.events)
    }

    /** Statements waiting on a row lock of ai.spend_days right now (the gateway's reserve). */
    private fun reservesWaiting(): Int = postgres.connectAs(postgres.username, postgres.password) {
        it.queryInt(
            "SELECT count(*) FROM pg_stat_activity WHERE wait_event_type = 'Lock' AND query LIKE '%ai.spend_days%'",
        )
    }

    // ---- bad usage numbers ----

    @Test
    fun `a negative provider cost counts as unreported - priced from the tokens, spend settled`() = runBlocking<Unit> {
        answers[PRIMARY] = reply(cost = "-1")

        val result = gateway().complete(chat(), prompt)

        // 20 in × $1/M + 5 out × $2/M = 30 micros, 32 with the 5.5 % fee.
        assertEquals(AiUsage(20, 5, 32, estimated = true), result.usage)
        assertEquals(listOf("1 $PRIMARY ok -"), summaries())
        assertEquals(32 to 0, spendDay())
    }

    @Test
    fun `prompt-cache counts reach the result and the ai_calls row`() = runBlocking<Unit> {
        answers[PRIMARY] = {
            sse(
                """data: {"choices":[{"delta":{"content":"Hi"},"finish_reason":"stop"}]}""",
                """data: {"choices":[],"usage":{"prompt_tokens":2000,"completion_tokens":5,"cost":0.000123,""" +
                    """"prompt_tokens_details":{"cached_tokens":1500,"cache_write_tokens":300}}}""",
                "data: [DONE]",
            )
        }

        val result = gateway().complete(chat(), prompt)

        assertEquals(1500 to 300, result.usage.cachedInputTokens to result.usage.cacheWriteTokens)
        val cached = transaction(apiDb.exposed) {
            AiCalls.selectAll().where { AiCalls.requestId eq requestId }.single()
                .let { it[AiCalls.cachedInputTokens] to it[AiCalls.cacheWriteTokens] }
        }
        assertEquals(1500 to 300, cached)
    }

    @Test
    fun `a cost that can't be priced still settles spend first, at the reservation`() = runBlocking<Unit> {
        val broken = object : AiProvider {
            override fun stream(model: String, request: AiRequest, maxOutputTokens: Int) = flow {
                emit(ProviderEvent.Text("hi"))
                emit(ProviderEvent.Done(FinishReason.STOP, 20, 5, BigDecimal("-1"), "TestCo", null))
            }
        }

        val (result, logs) = LogCapture.capture { runBlocking { gateway(provider = broken).complete(chat(), prompt) } }

        val row = rows().single()
        assertEquals("1 $PRIMARY ok -" to "estimated", row.summary to row.costSource)
        assertEquals(result.usage.costMicros, row.costMicros)
        assertTrue(row.costMicros > 32, "the whole reservation is spent, not a guess from the tokens")
        assertEquals(row.costMicros.toInt() to 0, spendDay(), "nothing left reserved")
        assertTrue(logs.any { "ai_cost_unpriced task=chat model=$PRIMARY" in it })
    }

    @Test
    fun `a provider cost above the reservation is spent in full and logged with numbers only`() = runBlocking<Unit> {
        answers[PRIMARY] = reply(cost = "0.01") // 10,000 micros, far above the ~230 reserved

        val (_, logs) = LogCapture.capture { runBlocking { gateway().complete(chat(), prompt) } }

        assertEquals(10_550 to 0, spendDay(), "the real cost (fee included) is what counts")
        val warning = logs.single { "ai_cost_over_reservation" in it }
        assertTrue("task=chat model=$PRIMARY reserved_micros=" in warning && "actual_micros=10550" in warning, warning)
    }

    // ---- route, size and access ----

    @Test
    fun `a disabled or missing route is task_disabled`() = runBlocking<Unit> {
        val disabled = assertFailsWith<AiBlocked> { gateway().complete(system(AiTask.PROACTIVE), prompt) }
        val missing = assertFailsWith<AiBlocked> { gateway().complete(system(AiTask.PHOTO), prompt) }

        assertEquals("task_disabled" to "task_disabled", disabled.why to missing.why)
        assertEquals(listOf("1 $PRIMARY blocked task_disabled", "1 none blocked task_disabled"), summaries())
        assertEquals(emptyList(), requestedModels)
    }

    @Test
    fun `a call that can't fit one output token under the max cost is over_max`() = runBlocking<Unit> {
        val error = assertFailsWith<AiBlocked> { gateway().complete(system(AiTask.REPORT_SUMMARY), prompt) }

        assertEquals("over_max", error.why)
        assertEquals(listOf("1 $PRICEY blocked over_max"), summaries())
        assertEquals(emptyList(), requestedModels)
    }

    @Test
    fun `an access cap below the cheapest worst case blocks every attempt as over_max`() = runBlocking<Unit> {
        val policy = RecordingPolicy(maxCost = 5)

        val error = assertFailsWith<AiBlocked> { gateway(policy).complete(chat(), prompt) }

        assertEquals("over_max", error.why)
        assertEquals(listOf("1 $PRIMARY blocked over_max", "2 $FALLBACK blocked over_max"), summaries())
        assertEquals(listOf("reserve", "release"), policy.events)
    }

    @Test
    fun `deny-all access refuses user calls before any model or row`() = runBlocking<Unit> {
        answers[PRIMARY] = reply()

        val error = assertFailsWith<AiAccessDenied> { gateway(DenyAllAccessPolicy).complete(chat(), prompt) }

        assertEquals("subscription_required", error.code)
        assertEquals(emptyList(), requestedModels)
        assertEquals(emptyList(), rows())
    }

    @Test
    fun `system-billed calls never ask the access policy`() = runBlocking<Unit> {
        answers[PRIMARY] = reply()

        val result = gateway(DenyAllAccessPolicy).complete(system(AiTask.MEMORY_UPKEEP), prompt)

        assertEquals(0, result.creditsCharged)
        assertEquals(0, rows().single().credits)
    }

    // ---- privacy ----

    @Test
    fun `no prompt, reply or provider error text reaches the logs or ai_calls`() = runBlocking<Unit> {
        val marker = "ZEBRA${UUID.randomUUID().toString().take(8)}"
        val secretPrompt = AiRequest(listOf(AiMessage.User("My secret is $marker")))
        answers[PRIMARY] = reply(first = "You said $marker ", second = "ok")

        val (outcome, logs) = LogCapture.capture {
            runBlocking {
                val reply = gateway().complete(chat(), secretPrompt)
                // Moderation refusals echo the prompt in their body; 403 = no fallback.
                answers[PRIMARY] = status(403, """{"error":{"code":403,"message":"flagged: My secret is $marker"}}""")
                val refused = runCatching { gateway().complete(chat(), secretPrompt) }
                reply to refused.exceptionOrNull()
            }
        }

        val (reply, refused) = outcome
        assertTrue(marker in reply.text, "the caller does get the reply")
        assertTrue(refused is AiModelUnavailable, "403 = moderation, no fallback")
        assertFalse(marker in refused.message.orEmpty())
        assertEquals(listOf("1 $PRIMARY ok -", "1 $PRIMARY error moderation"), summaries())
        assertTrue(logs.any { "ai_call task=chat" in it }, "the capture works")
        assertEquals(emptyList(), logs.filter { marker in it }, "no log line carries the text")
        val tableJson = postgres.connectAs(postgres.username, postgres.password) { connection ->
            connection.createStatement().use { statement ->
                statement.executeQuery("SELECT to_jsonb(c)::text FROM ai.ai_calls c").use { rs ->
                    generateSequence { if (rs.next()) rs.getString(1) else null }.toList()
                }
            }
        }
        assertTrue(tableJson.size >= 2)
        assertEquals(emptyList(), tableJson.filter { marker in it }, "no ai_calls column carries the text")
    }
}
