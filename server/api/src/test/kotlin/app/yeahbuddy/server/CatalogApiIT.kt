// GET /v1/catalog and /v1/config's catalogVersion end to end inside the server: real HTTP routing (testApplication)
// -> auth (fake ID-token verifier) -> CatalogRepository -> real Postgres (Testcontainers, migrated by the real SQL,
// read as app_api). Rows are written as app_admin and shipped with the real CatalogPublisher, like the admin panel.
// Every test makes its own rows and works relative to the version before it, so test order doesn't matter.
package app.yeahbuddy.server

import app.yeahbuddy.model.ConfigResponse
import app.yeahbuddy.model.api.CatalogDelta
import app.yeahbuddy.model.api.Error
import app.yeahbuddy.model.api.ErrorCode
import app.yeahbuddy.model.catalog.CatalogDeltaDto
import app.yeahbuddy.model.catalog.CatalogStatus
import app.yeahbuddy.server.catalog.CatalogPublisher
import app.yeahbuddy.server.catalog.CatalogRepository
import app.yeahbuddy.server.core.AppConfig
import app.yeahbuddy.server.core.auth.ApiAuth
import app.yeahbuddy.server.core.auth.AppCheckMode
import app.yeahbuddy.server.core.auth.FakeIdTokenVerifier
import app.yeahbuddy.server.core.auth.VerifiedUser
import app.yeahbuddy.server.core.db.Database
import app.yeahbuddy.server.core.db.DbConfig
import app.yeahbuddy.server.core.db.TestPostgres
import app.yeahbuddy.server.core.db.TestPostgres.api
import app.yeahbuddy.server.core.db.TestPostgres.connectAs
import app.yeahbuddy.server.core.db.TestPostgres.owner
import app.yeahbuddy.server.core.db.TestPostgres.run
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsBytes
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.config.MapApplicationConfig
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer
import java.io.ByteArrayInputStream
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID
import java.util.zip.GZIPInputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@Testcontainers(disabledWithoutDocker = true)
class CatalogApiIT {

    companion object {
        @Container
        @JvmStatic
        val postgres: PostgreSQLContainer = TestPostgres.container()

        private lateinit var apiDb: Database
        private lateinit var adminDb: Database

        @BeforeAll
        @JvmStatic
        fun connect() {
            apiDb = Database.connect(app = postgres.api(), migrate = postgres.owner()) // the API reads as app_api
            val admin = DbConfig(postgres.jdbcUrl, "app_admin", TestPostgres.ROLE_PASSWORD)
            adminDb = Database.connect(app = admin, migrate = postgres.owner()) // already migrated: no-op
        }

        @AfterAll
        @JvmStatic
        fun close() {
            apiDb.close()
            adminDb.close()
        }

        private const val MEDIA_BASE = "http://localhost:8080/media/"
    }

    // Strict, like the apps' contract tests: an unknown or missing field fails decoding.
    private val strict = Json
    private val verifier = FakeIdTokenVerifier(
        mapOf("user" to VerifiedUser("u-${UUID.randomUUID()}", "anonymous", email = null, emailVerified = false)),
    )
    private val repository = CatalogRepository(apiDb.exposed, MEDIA_BASE)
    private val publisher = CatalogPublisher(adminDb.exposed)

    private fun api(block: suspend ApplicationTestBuilder.() -> Unit) = testApplication {
        environment { config = MapApplicationConfig() }
        application {
            configureApi(
                AppConfig("1.0.0", "1.0.0", AppConfig.Links("https://t.invalid", "https://p.invalid", "mailto:s@x")),
                isDbUp = { true },
                auth = ApiAuth(verifier, AppCheckMode.OFF, { false }, requestsPerMinute = 1_000),
                catalog = lazyOf(repository),
            )
        }
        block()
    }

    // ---- Rows, as the admin panel writes them ----

    /** A draft exercise marked for publishing, with one image. */
    private fun draft(name: String = "Row"): UUID {
        val id = UUID.randomUUID()
        postgres.connectAs("app_admin", TestPostgres.ROLE_PASSWORD) {
            it.run(
                "INSERT INTO catalog.exercises (id, slug, name, body_part, equipment, level, category, " +
                    "primary_muscles, instructions, pending) VALUES ('$id', 'ex-$id', '$name', 'back', 'barbell', " +
                    "'beginner', 'strength', '{lats}', '[\"Hinge.\"]', '{\"status\": \"published\", \"media\": " +
                    "[{\"path\": \"exercises/ex-$id/0.jpg\", \"position\": 0}]}')",
            )
        }
        return id
    }

    private fun edit(id: UUID, json: String) = postgres.connectAs("app_admin", TestPostgres.ROLE_PASSWORD) {
        it.run("UPDATE catalog.exercises SET pending = coalesce(pending, '{}') || '$json'::jsonb WHERE id = '$id'")
    }

    private fun publish(): Long =
        runBlocking { publisher.publish(adminId = null, note = null, now = OffsetDateTime.now(ZoneOffset.UTC)).version }

    // ---- HTTP helpers ----

    private fun HttpRequestBuilder.signedIn() = header(HttpHeaders.Authorization, "Bearer user")

    private suspend fun ApplicationTestBuilder.catalog(since: String, etag: String? = null) =
        client.get("/v1/catalog?since=$since") {
            signedIn()
            etag?.let { header(HttpHeaders.IfNoneMatch, it) }
        }

    private suspend fun HttpResponse.delta(): CatalogDeltaDto = strict.decodeFromString(bodyAsText())

    private suspend fun assertError(response: HttpResponse, status: HttpStatusCode, code: ErrorCode) {
        assertEquals(status, response.status, response.bodyAsText())
        assertEquals(code, strict.decodeFromString<Error>(response.bodyAsText()).error.code)
    }

    // ---- Tests ----

    @Test
    fun given_noToken_when_catalogRequested_then_401_andNoRowsLeak() = api {
        draft()
        publish()

        val noToken = client.get("/v1/catalog?since=0")
        val badToken = client.get("/v1/catalog?since=0") { header(HttpHeaders.Authorization, "Bearer nope") }

        assertError(noToken, HttpStatusCode.Unauthorized, ErrorCode.unauthenticated)
        assertError(badToken, HttpStatusCode.Unauthorized, ErrorCode.unauthenticated)
    }

    @Test
    fun given_since0_when_requested_then_200_fullCatalog_withETagAndCacheControl() = api {
        val id = draft(name = "Pendlay row")
        val latest = publish()

        val response = catalog("0")

        assertEquals(HttpStatusCode.OK, response.status)
        assertEquals("\"catalog-$latest-0\"", response.headers[HttpHeaders.ETag])
        assertEquals("private, no-cache", response.headers[HttpHeaders.CacheControl])
        val delta = response.delta()
        assertEquals(latest, delta.version)
        val row = delta.exercises.single { it.id == id.toString() }
        assertEquals("Pendlay row", row.name)
        assertEquals("${MEDIA_BASE}exercises/ex-$id/0.jpg", row.media.single().url)
        assertEquals("exercises/ex-$id/0.jpg", row.media.single().path)
    }

    @Test
    fun given_sinceIsLatest_or_matchingETag_when_requested_then_304_withEmptyBody() = api {
        draft()
        val latest = publish()

        val upToDate = catalog("$latest")
        assertEquals(HttpStatusCode.NotModified, upToDate.status)
        assertEquals("\"catalog-$latest-$latest\"", upToDate.headers[HttpHeaders.ETag])
        assertEquals("", upToDate.bodyAsText())

        val etag = catalog("0").headers[HttpHeaders.ETag]!!
        val sameAgain = catalog("0", etag = etag)
        assertEquals(HttpStatusCode.NotModified, sameAgain.status)
        assertEquals("", sameAgain.bodyAsText())
        // A weak copy in a list (what a gzipping proxy sends back) matches too.
        assertEquals(HttpStatusCode.NotModified, catalog("0", etag = "\"other\", W/$etag").status)
        // A stale ETag (an older version) gets the data.
        assertEquals(HttpStatusCode.OK, catalog("0", etag = "\"catalog-0-0\"").status)
    }

    @Test
    fun given_publishAfterSince_when_requested_then_onlyChangedRowsArrive_andHiddenIsMarked() = api {
        val unchanged = draft(name = "Unchanged")
        val renamed = draft(name = "Old name")
        val hidden = draft(name = "Going away")
        val v1 = publish()
        edit(renamed, """{"name": "New name"}""")
        edit(hidden, """{"status": "hidden"}""")
        val v2 = publish()

        val response = catalog("$v1")

        assertEquals(HttpStatusCode.OK, response.status)
        assertEquals("\"catalog-$v2-$v1\"", response.headers[HttpHeaders.ETag])
        val delta = response.delta()
        assertEquals(v2, delta.version)
        assertNull(delta.exercises.find { it.id == unchanged.toString() })
        assertEquals("New name", delta.exercises.single { it.id == renamed.toString() }.name)
        assertEquals(CatalogStatus.HIDDEN, delta.exercises.single { it.id == hidden.toString() }.status)
        assertEquals(2, delta.exercises.size)
    }

    @Test
    fun given_acceptEncodingGzip_when_catalogIsBig_then_bodyIsGzipped() = api {
        repeat(5) { draft(name = "Gzip row $it") }
        publish()

        val response = client.get("/v1/catalog?since=0") {
            signedIn()
            header(HttpHeaders.AcceptEncoding, "gzip")
        }

        assertEquals(HttpStatusCode.OK, response.status)
        assertEquals("gzip", response.headers[HttpHeaders.ContentEncoding])
        val json = GZIPInputStream(ByteArrayInputStream(response.bodyAsBytes())).readBytes().decodeToString()
        assertTrue(strict.decodeFromString<CatalogDeltaDto>(json).exercises.size >= 5)
    }

    @Test
    fun given_badSince_when_requested_then_400_validationFailed() = api {
        for (since in listOf("-1", "abc", "1.5", "")) {
            assertError(catalog(since), HttpStatusCode.BadRequest, ErrorCode.validation_failed)
        }
        assertError(
            client.get("/v1/catalog") { signedIn() },
            HttpStatusCode.BadRequest,
            ErrorCode.validation_failed,
        )
    }

    @Test
    fun given_fullCatalog_when_decodedAsOpenApiCatalogDelta_then_matchesTheContract() = api {
        val id = draft()
        edit(id, """{"force": "pull", "mechanic": "compound", "met": 5.0, "featured": true}""")
        publish()

        val body = strict.parseToJsonElement(catalog("0").bodyAsText())

        // `media[].path` is the one known additive field (not in docs/6-openapi.yaml yet): drop it, then decode
        // strictly into the generated contract model.
        val contract = strict.decodeFromJsonElement(CatalogDelta.serializer(), body.withoutMediaPath())
        assertNotNull(contract.exercises.singleOrNull { it.id.toString() == id.toString() })
    }

    @Test
    fun given_publish_when_configRequested_then_catalogVersionIsTheLatest() = api {
        draft()
        val latest = publish()

        val config = strict.decodeFromString<ConfigResponse>(client.get("/v1/config").bodyAsText())

        assertEquals(latest, config.catalogVersion)
    }

    private fun JsonElement.withoutMediaPath(): JsonObject {
        val exercises = jsonObject.getValue("exercises").jsonArray.map { exercise ->
            val media = exercise.jsonObject.getValue("media").jsonArray.map { JsonObject(it.jsonObject - "path") }
            JsonObject(exercise.jsonObject + ("media" to JsonArray(media)))
        }
        return JsonObject(jsonObject + ("exercises" to JsonArray(exercises)))
    }
}
