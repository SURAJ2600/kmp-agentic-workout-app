// AiRepository and KillSwitches against a REAL Postgres (Testcontainers, migrated by the real SQL), running as
// app_api like in production, so a missing grant or a wrong column name fails here. Config rows (prices, routes,
// switches) are written as the schema owner, standing in for the admin service. ai_calls is append-only:
// every test inserts fresh UUIDs and never deletes. Skipped automatically when Docker isn't running.
package app.yeahbuddy.server.ai

import app.yeahbuddy.server.core.db.Database
import app.yeahbuddy.server.core.db.TestPostgres
import app.yeahbuddy.server.core.db.TestPostgres.api
import app.yeahbuddy.server.core.db.TestPostgres.connectAs
import app.yeahbuddy.server.core.db.TestPostgres.owner
import app.yeahbuddy.server.core.db.TestPostgres.run
import kotlinx.coroutines.runBlocking
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

@Testcontainers(disabledWithoutDocker = true)
class AiRepositoryIT {

    companion object {
        @Container
        @JvmStatic
        val postgres: PostgreSQLContainer = TestPostgres.container()

        private lateinit var apiDb: Database

        @BeforeAll
        @JvmStatic
        fun connect() {
            apiDb = Database.connect(app = postgres.api(), migrate = postgres.owner())
            asOwner(
                """
                INSERT INTO ai.model_prices (model, input_micros_per_mtok, output_micros_per_mtok, image_micros, source)
                VALUES ('google/gemini-3-flash', 500000, 3000000, 0, 'manual'),
                       ('anthropic/claude-haiku-4.5', 1000000, 5000000, 40000, 'openrouter_sync');
                INSERT INTO ai.model_routes (task, primary_model, fallback_model, max_output_tokens, max_cost_micros)
                VALUES ('chat', 'google/gemini-3-flash', 'anthropic/claude-haiku-4.5', 800, 10000);
                INSERT INTO ai.model_routes (task, primary_model, max_output_tokens, max_cost_micros, enabled)
                VALUES ('photo', 'anthropic/claude-haiku-4.5', 300, 20000, false);
                """,
            )
        }

        @AfterAll
        @JvmStatic
        fun close() = apiDb.close()

        private fun asOwner(sql: String) = postgres.connectAs(postgres.username, postgres.password) { it.run(sql) }

        private val GEMINI = ModelPrice("google/gemini-3-flash", 500_000, 3_000_000, 0)
        private val HAIKU = ModelPrice("anthropic/claude-haiku-4.5", 1_000_000, 5_000_000, 40_000)
    }

    private val repository by lazy { AiRepository(apiDb.exposed) }
    private val killSwitches by lazy { KillSwitches(apiDb.exposed) }

    @Test
    fun route_withFallback_comesWithBothPrices() = runBlocking<Unit> {
        assertEquals(
            AiRoute(AiTask.CHAT, GEMINI, HAIKU, maxOutputTokens = 800, maxCostMicros = 10_000, enabled = true),
            repository.route(AiTask.CHAT),
        )
    }

    @Test
    fun route_withoutFallback_andDisabled_isReturnedAsIs() = runBlocking<Unit> {
        assertEquals(
            AiRoute(AiTask.PHOTO, HAIKU, null, maxOutputTokens = 300, maxCostMicros = 20_000, enabled = false),
            repository.route(AiTask.PHOTO),
        )
    }

    @Test
    fun route_notConfigured_isNull() = runBlocking<Unit> {
        assertNull(repository.route(AiTask.PROACTIVE))
    }

    @Test
    fun insertCall_everyColumn_isStoredAsGiven() = runBlocking<Unit> {
        val call = AiCallRow(
            userId = "uid-${UUID.randomUUID()}",
            task = AiTask.CHAT,
            model = "google/gemini-3-flash",
            attempt = 2,
            billedTo = BilledTo.USER,
            status = CallStatus.OK,
            provider = "Google",
            generationId = "gen-123",
            requestId = "req-456",
            messageId = UUID.randomUUID(),
            inputTokens = 1_200,
            outputTokens = 340,
            cachedInputTokens = 900,
            cacheWriteTokens = 250,
            imageCount = 1,
            costMicros = 1_637,
            costSource = CostSource.PROVIDER,
            creditsCharged = 2,
            latencyMs = 2_100,
            firstTokenMs = 450,
            finishReason = FinishReason.TOOL_CALLS,
        )

        repository.insertCall(call)

        assertEquals(7, call.id.version(), "UUIDv7")
        assertEquals(call, readBack(call.id))
    }

    @Test
    fun insertCall_blockedSystemCall_withDefaults() = runBlocking<Unit> {
        val call = AiCallRow(
            userId = null,
            task = AiTask.MEMORY_UPKEEP,
            model = "google/gemini-3-flash",
            attempt = 1,
            billedTo = BilledTo.SYSTEM,
            status = CallStatus.BLOCKED,
            errorCode = "spend_guard",
        )

        repository.insertCall(call)

        assertEquals(call, readBack(call.id))
    }

    @Test
    fun killSwitches_snapshot_listsOnlyTheKeysThatAreOff() = runBlocking<Unit> {
        assertEquals(KillSwitchState(emptySet()), killSwitches.snapshot(), "seed rows are all on")
        asOwner(
            """
            UPDATE ai.kill_switches SET is_off = true WHERE key = 'task:photo';
            INSERT INTO ai.kill_switches (key, is_off) VALUES ('model:google/gemini-3-flash', true),
                ('model:anthropic/claude-haiku-4.5', false);
            """,
        )
        try {
            assertEquals(
                KillSwitchState(setOf("task:photo", "model:google/gemini-3-flash")),
                killSwitches.snapshot(),
            )
        } finally {
            asOwner("UPDATE ai.kill_switches SET is_off = false")
        }
    }

    @Test
    fun exposedTables_matchTheRealColumns() {
        // Selecting every mapped column as app_api fails on a misspelt column or a missing SELECT grant.
        transaction(apiDb.exposed) {
            listOf(ModelPrices, ModelRoutes, AiCalls, KillSwitchRows, SpendSettings, SpendDays)
                .forEach { it.selectAll().limit(1).toList() }
            assertEquals(1, SpendSettings.selectAll().count(), "the settings singleton")
        }
    }

    private fun readBack(id: UUID): AiCallRow = transaction(apiDb.exposed) {
        val row = assertNotNull(AiCalls.selectAll().where { AiCalls.id eq id }.singleOrNull())
        AiCallRow(
            id = row[AiCalls.id],
            userId = row[AiCalls.userId],
            task = AiTask.entries.single { it.wire == row[AiCalls.task] },
            model = row[AiCalls.model],
            attempt = row[AiCalls.attempt].toInt(),
            billedTo = BilledTo.entries.single { it.wire == row[AiCalls.billedTo] },
            status = CallStatus.entries.single { it.wire == row[AiCalls.status] },
            errorCode = row[AiCalls.errorCode],
            provider = row[AiCalls.provider],
            generationId = row[AiCalls.generationId],
            requestId = row[AiCalls.requestId],
            messageId = row[AiCalls.messageId],
            inputTokens = row[AiCalls.inputTokens],
            outputTokens = row[AiCalls.outputTokens],
            cachedInputTokens = row[AiCalls.cachedInputTokens],
            cacheWriteTokens = row[AiCalls.cacheWriteTokens],
            imageCount = row[AiCalls.imageCount].toInt(),
            costMicros = row[AiCalls.costMicros],
            costSource = CostSource.entries.single { it.wire == row[AiCalls.costSource] },
            creditsCharged = row[AiCalls.creditsCharged],
            latencyMs = row[AiCalls.latencyMs],
            firstTokenMs = row[AiCalls.firstTokenMs],
            finishReason = row[AiCalls.finishReason]?.let { w -> FinishReason.entries.single { it.wire == w } },
        )
    }
}
