// POST /v1/dev/ai/ping end to end inside the server: real routing (testApplication) -> auth (fake ID-token verifier)
// -> the dev route from server/api/src/dev (found by ServiceLoader, as in a local run) -> the real gateway with the
// local fake model -> real Postgres (Testcontainers, as app_api). Also: the route is absent where the dev extension
// isn't (the image), a kill switch answers 503 + Retry-After, and /v1/config reports it.
// Skipped automatically when Docker isn't running.
package app.yeahbuddy.server

import app.yeahbuddy.model.ConfigResponse
import app.yeahbuddy.server.ai.AiApi
import app.yeahbuddy.server.ai.AiCalls
import app.yeahbuddy.server.ai.AiGatewayConfig
import app.yeahbuddy.server.ai.AiSettings
import app.yeahbuddy.server.ai.AiWiring
import app.yeahbuddy.server.ai.FakeAiProvider
import app.yeahbuddy.server.core.AppConfig
import app.yeahbuddy.server.core.auth.ApiAuth
import app.yeahbuddy.server.core.auth.AppCheckMode
import app.yeahbuddy.server.core.auth.DeployEnv
import app.yeahbuddy.server.core.auth.FakeIdTokenVerifier
import app.yeahbuddy.server.core.auth.VerifiedUser
import app.yeahbuddy.server.core.db.Database
import app.yeahbuddy.server.core.db.TestPostgres
import app.yeahbuddy.server.core.db.TestPostgres.api
import app.yeahbuddy.server.core.db.TestPostgres.connectAs
import app.yeahbuddy.server.core.db.TestPostgres.owner
import app.yeahbuddy.server.core.db.TestPostgres.run
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.config.MapApplicationConfig
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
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

@Testcontainers(disabledWithoutDocker = true)
class DevAiPingIT {

    companion object {
        @Container
        @JvmStatic
        val postgres: PostgreSQLContainer = TestPostgres.container()

        private lateinit var db: Database

        @BeforeAll
        @JvmStatic
        fun connect() {
            db = Database.connect(app = postgres.api(), migrate = postgres.owner())
            // What an admin enters (S7): a price and a route per task. The fake provider answers for any model id.
            asOwner(
                """
                INSERT INTO ai.model_prices (model, input_micros_per_mtok, output_micros_per_mtok, source)
                VALUES ('local/fake', 1000000, 2000000, 'manual');
                INSERT INTO ai.model_routes (task, primary_model, max_output_tokens, max_cost_micros)
                VALUES ('chat', 'local/fake', 100, 10000), ('memory_upkeep', 'local/fake', 100, 10000);
                """,
            )
        }

        @AfterAll
        @JvmStatic
        fun close() = db.close()

        private fun asOwner(sql: String) = postgres.connectAs(postgres.username, postgres.password) { it.run(sql) }
    }

    private val guest = VerifiedUser("guest-${UUID.randomUUID()}", "anonymous", email = null, emailVerified = false)

    private fun settings(provider: String = "fake", key: String = "") =
        AiSettings(provider, key, "https://openrouter.test/api/v1", "YeahBuddy", "https://x.invalid", AiGatewayConfig())

    private fun api(ai: AiApi, block: suspend ApplicationTestBuilder.() -> Unit) = testApplication {
        environment { config = MapApplicationConfig() }
        application {
            configureApi(
                AppConfig(
                    minIosVersion = "1.0.0",
                    minAndroidVersion = "1.0.0",
                    links = AppConfig.Links("https://t.invalid", "https://p.invalid", "mailto:s@x.invalid"),
                ),
                isDbUp = { true },
                auth = ApiAuth(FakeIdTokenVerifier(mapOf("guest" to guest)), AppCheckMode.OFF, { false }, 1_000),
                ai = ai,
            )
        }
        block()
    }

    /** A local run: the dev extension comes from ServiceLoader (the dev source set is on the test classpath). */
    private fun localApi(block: suspend ApplicationTestBuilder.() -> Unit) =
        AiWiring.create(settings(), DeployEnv.LOCAL, { db.exposed }).use { api(it, block) }

    private suspend fun ApplicationTestBuilder.ping(task: String, token: String? = "guest"): HttpResponse =
        client.post("/v1/dev/ai/ping") {
            token?.let { header(HttpHeaders.Authorization, "Bearer $it") }
            json("""{"task":"$task"}""")
        }

    private fun HttpRequestBuilder.json(body: String) {
        contentType(ContentType.Application.Json)
        setBody(body)
    }

    private suspend fun HttpResponse.json(): JsonObject = Json.parseToJsonElement(bodyAsText()).jsonObject

    private fun JsonObject.text(key: String) = getValue(key).jsonPrimitive.content

    private fun JsonObject.number(key: String) = getValue(key).jsonPrimitive.long

    private fun row(id: UUID) = transaction(db.exposed) {
        assertNotNull(AiCalls.selectAll().where { AiCalls.id eq id }.singleOrNull())
    }

    @Test
    fun `chat ping answers with the fake model and writes one ok row billed to the caller`() = localApi {
        val response = ping("chat")
        val body = response.json()

        assertEquals(HttpStatusCode.OK, response.status)
        assertEquals(FakeAiProvider.REPLY, body.text("text"))
        assertEquals("local/fake", body.text("model"))
        assertEquals(1, body.number("attempt"))
        assertEquals(12L to 8L, body.number("inputTokens") to body.number("outputTokens"))
        // 12 × $1/M + 8 × $2/M = 28 micros, + 5.5 % fee = 30 (rounded up); the fake reports no cost: estimated.
        assertEquals(30, body.number("costMicros"))
        val row = row(UUID.fromString(body.text("callId")))
        assertEquals(
            listOf("chat", "user", "ok", guest.uid, "estimated"),
            listOf(AiCalls.task, AiCalls.billedTo, AiCalls.status, AiCalls.userId, AiCalls.costSource).map { row[it] },
        )
        assertEquals(response.headers["X-Request-Id"], row[AiCalls.requestId])
        assertEquals(0, row[AiCalls.creditsCharged], "the dev policy charges nothing")
    }

    @Test
    fun `memory upkeep ping is billed to the system`() = localApi {
        val response = ping("memory_upkeep")

        assertEquals(HttpStatusCode.OK, response.status)
        val row = row(UUID.fromString(response.json().text("callId")))
        assertEquals("memory_upkeep" to "system", row[AiCalls.task] to row[AiCalls.billedTo])
    }

    @Test
    fun `ping needs a signed-in user`() = localApi {
        assertEquals(HttpStatusCode.Unauthorized, ping("chat", token = null).status)
    }

    @Test
    fun `any other task is a validation error`() = localApi {
        val response = ping("proactive")

        assertEquals(HttpStatusCode.BadRequest, response.status)
        assertEquals("validation_failed", response.json().getValue("error").jsonObject.text("code"))
    }

    @Test
    fun `companion off - 503 companion_paused with Retry-After, and config says so`() {
        asOwner("UPDATE ai.kill_switches SET is_off = true, reason = 'test' WHERE key = 'companion'")
        try {
            localApi {
                val response = ping("chat")
                val error = response.json().getValue("error").jsonObject

                assertEquals(HttpStatusCode.ServiceUnavailable, response.status)
                assertEquals("companion_paused", error.text("code"))
                assertEquals("60", response.headers[HttpHeaders.RetryAfter])

                val config = Json.decodeFromString<ConfigResponse>(client.get("/v1/config").bodyAsText())
                assertEquals(ConfigResponse.KillSwitches(companion = true, photo = true), config.killSwitches)
            }
        } finally {
            asOwner("UPDATE ai.kill_switches SET is_off = false, reason = NULL")
        }
    }

    @Test
    fun `without the dev extension (the image, here as prod) there is no ping route`() {
        AiWiring.create(settings("auto", "sk-or-test"), DeployEnv.PROD, { db.exposed }, emptyList()).use { ai ->
            api(ai) {
                assertEquals(HttpStatusCode.NotFound, ping("chat").status)
                val config = Json.decodeFromString<ConfigResponse>(client.get("/v1/config").bodyAsText())
                assertEquals(ConfigResponse.KillSwitches(), config.killSwitches)
            }
        }
    }
}
