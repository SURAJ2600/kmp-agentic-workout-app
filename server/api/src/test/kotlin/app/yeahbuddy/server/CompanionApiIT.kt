// The companion module wired into the API the way Application.module() does it: /v1/companion* is mounted by
// configureApi, and GET /v1/me carries the user's companion (null until they create one). Real Postgres as app_api.
package app.yeahbuddy.server

import app.yeahbuddy.model.account.CompanionDto
import app.yeahbuddy.model.account.HealthAiPolicy
import app.yeahbuddy.model.account.MeResponse
import app.yeahbuddy.server.ai.AiCallContext
import app.yeahbuddy.server.ai.AiGateway
import app.yeahbuddy.server.ai.AiRequest
import app.yeahbuddy.server.ai.AiResult
import app.yeahbuddy.server.ai.AiStreamEvent
import app.yeahbuddy.server.companion.CompanionApi
import app.yeahbuddy.server.core.AppConfig
import app.yeahbuddy.server.core.auth.ApiAuth
import app.yeahbuddy.server.core.auth.AppCheckMode
import app.yeahbuddy.server.core.auth.FakeIdTokenVerifier
import app.yeahbuddy.server.core.auth.SessionRevoker
import app.yeahbuddy.server.core.auth.VerifiedUser
import app.yeahbuddy.server.core.db.Database
import app.yeahbuddy.server.core.db.TestPostgres
import app.yeahbuddy.server.core.db.TestPostgres.api
import app.yeahbuddy.server.core.db.TestPostgres.connectAs
import app.yeahbuddy.server.core.db.TestPostgres.owner
import app.yeahbuddy.server.core.db.TestPostgres.run
import app.yeahbuddy.server.core.http.ExposedIdempotencyStore
import app.yeahbuddy.server.identity.IdentityApi
import app.yeahbuddy.server.identity.IdentityRepository
import app.yeahbuddy.server.identity.IdentityService
import app.yeahbuddy.server.memory.MemoryHealthData
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.get
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.config.MapApplicationConfig
import io.ktor.server.testing.testApplication
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** This test never chats: any model call would be a bug. */
private object NoModel : AiGateway {
    override fun stream(ctx: AiCallContext, request: AiRequest): Flow<AiStreamEvent> = error("no model in this test")

    override suspend fun complete(ctx: AiCallContext, request: AiRequest): AiResult = error("no model in this test")
}

@Testcontainers(disabledWithoutDocker = true)
class CompanionApiIT {

    companion object {
        @Container
        @JvmStatic
        val postgres: PostgreSQLContainer = TestPostgres.container()

        private lateinit var db: Database
        private const val FRIEND = "0193a000-0000-7000-8000-000000000002" // seeded by V012, renamed by V015

        @BeforeAll
        @JvmStatic
        fun connect() {
            db = Database.connect(app = postgres.api(), migrate = postgres.owner())
        }

        @AfterAll
        @JvmStatic
        fun close() = db.close()
    }

    private val user = VerifiedUser("comp-${UUID.randomUUID().toString().take(8)}", "password", null, false)

    @Test
    fun given_companionSaved_when_getMe_then_meCarriesIt() {
        postgres.connectAs(postgres.username, postgres.password) {
            it.run("INSERT INTO identity.users (id, auth_provider) VALUES ('${user.uid}', 'password')")
            it.run(
                "INSERT INTO identity.consents (id, user_id, kind, granted, policy_version, source) VALUES " +
                    "('${UUID.randomUUID()}', '${user.uid}', 'health_ai', true, '${HealthAiPolicy.VERSION}', 'ios')",
            )
        }
        val companion = lazy { CompanionApi(db.exposed, NoModel) }
        val identity = IdentityService(
            IdentityRepository(db.exposed, MemoryHealthData),
            SessionRevoker { },
            companionOf = { companion.value.companions.find(it) },
        )
        testApplication {
            environment { config = MapApplicationConfig() }
            application {
                configureApi(
                    AppConfig(
                        "1.0.0",
                        "1.0.0",
                        AppConfig.Links("https://t.invalid", "https://p.invalid", "mailto:s@x"),
                    ),
                    isDbUp = { true },
                    auth = ApiAuth(FakeIdTokenVerifier(mapOf("t" to user)), AppCheckMode.OFF, { false }, 1_000),
                    identity = lazyOf(IdentityApi(identity, ExposedIdempotencyStore(db.exposed))),
                    companion = companion,
                )
            }
            suspend fun meJson() = client.get("/v1/me") { bearerAuth("t") }.bodyAsText()
            suspend fun me() = Json.decodeFromString<MeResponse>(meJson())

            assertNull(me().companion)
            val put = client.put("/v1/companion") {
                bearerAuth("t")
                contentType(ContentType.Application.Json)
                setBody("""{"name":"Bolt","emoji":"🦅","personaPresetId":"$FRIEND","tone":20}""")
            }
            assertEquals(HttpStatusCode.OK, put.status)
            // An M10 build's tone is ignored: /v1/me answers the legacy 50.
            assertEquals(CompanionDto("Bolt", "🦅", FRIEND, 50), me().companion)
            assertTrue("\"tone\":50" in meJson(), "M10 builds require tone in /v1/me")
        }
    }
}
