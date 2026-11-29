// M17 S2 end to end inside the API: POST /v1/me/export, GET /v1/me/data-requests and the file download, the
// `deleting` account gate (401 `account_deleting` on /v1/me* and the coach, 403 `consent_required` on memories: plan
// C2), POST /v1/me `created`, the health_ai withdrawal wipe, and the CORS allow-list the web delete page needs.
// Real routing + auth (fake ID tokens) + real Postgres queried as app_api; seed rows are written as the owner.
package app.yeahbuddy.server

import app.yeahbuddy.model.account.DataRequestDto
import app.yeahbuddy.model.account.DataRequestListResponse
import app.yeahbuddy.model.account.HealthAiPolicy
import app.yeahbuddy.model.account.MeResponse
import app.yeahbuddy.model.api.DataRequest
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
import app.yeahbuddy.server.core.db.TestPostgres.queryInt
import app.yeahbuddy.server.core.db.TestPostgres.run
import app.yeahbuddy.server.core.http.ExposedIdempotencyStore
import app.yeahbuddy.server.core.http.IDEMPOTENCY_KEY_HEADER
import app.yeahbuddy.server.identity.IdentityApi
import app.yeahbuddy.server.identity.IdentityRepository
import app.yeahbuddy.server.identity.IdentityService
import app.yeahbuddy.server.memory.MemoryHealthData
import app.yeahbuddy.server.memory.MemoryService
import app.yeahbuddy.server.memory.MemoryStore
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.options
import io.ktor.client.request.post
import io.ktor.client.request.put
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
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer
import java.io.ByteArrayOutputStream
import java.util.HexFormat
import java.util.UUID
import java.util.zip.GZIPOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days

@Testcontainers(disabledWithoutDocker = true)
class PrivacyRoutesIT {

    companion object {
        @Container
        @JvmStatic
        val postgres: PostgreSQLContainer = TestPostgres.container()

        private lateinit var db: Database
        private const val HYPE = "0193a000-0000-7000-8000-000000000002" // persona seeded by V012
        private const val WEB_ORIGIN = "http://localhost:4173"

        @BeforeAll
        @JvmStatic
        fun connect() {
            db = Database.connect(app = postgres.api(), migrate = postgres.owner())
        }

        @AfterAll
        @JvmStatic
        fun close() = db.close()
    }

    /** These tests never chat: every coach call must stop at the consent check, before any model call. */
    private object NoModel : AiGateway {
        override fun stream(ctx: AiCallContext, request: AiRequest): Flow<AiStreamEvent> = error("no model here")

        override suspend fun complete(ctx: AiCallContext, request: AiRequest): AiResult = error("no model here")
    }

    private val run = UUID.randomUUID().toString().take(8)
    private val sam = VerifiedUser("sam-$run", "password", "sam-$run@example.test", emailVerified = true)
    private val eve = VerifiedUser("eve-$run", "password", "eve-$run@example.test", emailVerified = true)
    private val verifier = FakeIdTokenVerifier(mapOf("sam" to sam, "eve" to eve))
    private val strict = Json

    private fun api(block: suspend ApplicationTestBuilder.() -> Unit) = testApplication {
        environment { config = MapApplicationConfig("cors.allowedOrigins" to WEB_ORIGIN) }
        val companion = lazy { CompanionApi(db.exposed, NoModel) }
        val identity = IdentityService(IdentityRepository(db.exposed, MemoryHealthData), SessionRevoker { })
        application {
            configureApi(
                AppConfig("1.0.0", "1.0.0", AppConfig.Links("https://t.invalid", "https://p.invalid", "mailto:s@x")),
                isDbUp = { true },
                auth = ApiAuth(verifier, AppCheckMode.OFF, { false }, requestsPerMinute = 1_000),
                identity = lazyOf(IdentityApi(identity, ExposedIdempotencyStore(db.exposed))),
                companion = companion,
                memory = lazyOf(MemoryService(MemoryStore(db.exposed))),
            )
        }
        block()
    }

    // ---- helpers ----

    private fun owner(sql: String) = postgres.connectAs(postgres.username, postgres.password) { it.run(sql) }

    private fun count(sql: String) =
        postgres.connectAs(postgres.username, postgres.password) { it.queryInt("SELECT count(*) FROM $sql") }

    private fun HttpRequestBuilder.auth(token: String) = bearerAuth(token)

    private suspend fun ApplicationTestBuilder.signUp(token: String = "sam") = client.post("/v1/me") {
        auth(token)
        contentType(ContentType.Application.Json)
        setBody("""{"timezone":"UTC"}""")
    }

    private suspend fun ApplicationTestBuilder.export(token: String = "sam", key: UUID = UUID.randomUUID()) =
        client.post("/v1/me/export") {
            auth(token)
            header(IDEMPOTENCY_KEY_HEADER, key.toString())
        }

    private suspend fun ApplicationTestBuilder.requests(token: String = "sam"): List<DataRequestDto> {
        val response = client.get("/v1/me/data-requests") { auth(token) }
        assertEquals(HttpStatusCode.OK, response.status, response.bodyAsText())
        return strict.decodeFromString<DataRequestListResponse>(response.bodyAsText()).items
    }

    private suspend fun ApplicationTestBuilder.file(id: Any, token: String = "sam") =
        client.get("/v1/me/data-requests/$id/file") { auth(token) }

    private suspend fun assertError(response: HttpResponse, status: HttpStatusCode, code: String) {
        assertEquals(status, response.status, response.bodyAsText())
        val error = strict.parseToJsonElement(response.bodyAsText()).jsonObject.getValue("error").jsonObject
        assertEquals(code, error.getValue("code").jsonPrimitive.content)
    }

    /** The 202 body, checked against the contract's `DataRequest` (the M17 field `downloadUntil` is never sent). */
    private suspend fun HttpResponse.dataRequest(): DataRequest {
        assertEquals(HttpStatusCode.Accepted, status, bodyAsText())
        return strict.decodeFromString<DataRequest>(bodyAsText())
    }

    private fun markDone(id: Any, completedAt: String = "now()") =
        owner("UPDATE identity.data_requests SET status = 'done', completed_at = $completedAt WHERE id = '$id'")

    private fun grantHealth(uid: String) = owner(
        "INSERT INTO identity.consents (id, user_id, kind, granted, policy_version, source) VALUES " +
            "('${UUID.randomUUID()}', '$uid', 'health_ai', true, '${HealthAiPolicy.VERSION}', 'android')",
    )

    private fun createCompanion(uid: String) = owner(
        "INSERT INTO companion.companions (user_id, name, emoji, persona_preset_id, tone) " +
            "VALUES ('$uid', 'Bolt', 'B', '$HYPE', 50)",
    )

    private fun setDeleting(uid: String) = owner("UPDATE identity.users SET status = 'deleting' WHERE id = '$uid'")

    /** A done export with its file (gzip JSON, like the worker writes it), made at [madeAt]. */
    private fun doneExport(uid: String, json: String, madeAt: String, expiresAt: String = "now() + interval '7 days'") =
        UUID.randomUUID().also { id ->
            val gzip = ByteArrayOutputStream().also { out ->
                GZIPOutputStream(out).use { it.write(json.toByteArray()) }
            }
            owner(
                """
                INSERT INTO identity.data_requests (id, user_id, kind, status, completed_at, created_at)
                    VALUES ('$id', '$uid', 'export', 'done', '$madeAt', '$madeAt');
                INSERT INTO identity.export_files (request_id, user_id, body, byte_size, expires_at, created_at)
                    VALUES ('$id', '$uid', decode('${HexFormat.of().formatHex(gzip.toByteArray())}', 'hex'),
                            ${gzip.size()}, $expiresAt, '$madeAt');
                """,
            )
        }

    private suspend fun ApplicationTestBuilder.sendChat(token: String = "sam") = client.post("/v1/companion/messages") {
        auth(token)
        contentType(ContentType.Application.Json)
        setBody("""{"id":"${UUID.randomUUID()}","content":"How was my week?"}""")
    }

    // ---- POST /v1/me/export ----

    @Test
    fun given_export_when_requestedAgainWhileOpen_then_sameRequest_andFourthIn24Hours_is429() = api {
        signUp()
        val key = UUID.randomUUID()
        val first = export(key = key).dataRequest()
        assertEquals(DataRequest.Kind.export, first.kind)
        assertEquals(DataRequest.Status.queued, first.status)
        assertNull(first.dueAt)

        assertEquals(first.id, export().dataRequest().id, "a double tap gets the open request back")
        assertEquals(first, export(key = key).dataRequest(), "a retried key replays the stored 202")

        markDone(first.id)
        val second = export().dataRequest()
        assertNotEquals(first.id, second.id)
        markDone(second.id)
        markDone(export().dataRequest().id)

        val limited = export()
        assertError(limited, HttpStatusCode.TooManyRequests, "rate_limited")
        assertNotNull(limited.headers[HttpHeaders.RetryAfter])
        assertEquals(3, count("identity.data_requests WHERE user_id = '${sam.uid}' AND kind = 'export'"))
    }

    @Test
    fun given_exportsOlderThan24Hours_when_requested_then_theyDontCount() = api {
        signUp()
        repeat(3) { doneExport(sam.uid, "{}", madeAt = "2026-01-0${it + 1}T10:00:00Z") }

        assertEquals(DataRequest.Status.queued, export().dataRequest().status)
    }

    @Test
    fun given_revokedSession_when_exportingOrDownloading_then_401_andNothingQueued() = api {
        signUp()
        val done = doneExport(sam.uid, "{}", madeAt = "2026-11-27T10:00:00Z")
        verifier.revoked = setOf("sam")

        assertEquals(HttpStatusCode.Unauthorized, export().status)
        assertEquals(HttpStatusCode.Unauthorized, file(done).status)
        assertEquals(1, count("identity.data_requests WHERE user_id = '${sam.uid}'"))
    }

    // ---- GET /v1/me/data-requests ----

    @Test
    fun given_manyRequests_when_listed_then_ownOnly_newestFirst_last10_withDownloadUntilOnDoneExports() = api {
        signUp()
        signUp("eve")
        doneExport(eve.uid, "{}", madeAt = "2026-11-26T09:00:00Z")
        (1..11).forEach { day ->
            owner(
                "INSERT INTO identity.data_requests (id, user_id, kind, status, created_at) VALUES " +
                    "('${UUID.randomUUID()}', '${sam.uid}', 'export', 'failed', '2026-10-${10 + day}T10:00:00Z')",
            )
        }
        val done = doneExport(sam.uid, "{}", madeAt = "2026-11-25T08:00:00Z")
        val deletion = UUID.randomUUID()
        owner(
            "INSERT INTO identity.data_requests (id, user_id, kind, due_at, created_at) VALUES " +
                "('$deletion', '${sam.uid}', 'deletion', '2026-12-27T10:00:00Z', '2026-11-27T10:00:00Z')",
        )

        val items = requests()

        assertEquals(10, items.size)
        assertEquals(listOf(deletion.toString(), done.toString()), items.take(2).map { it.id })
        assertEquals(items.sortedByDescending { it.createdAt }, items)
        val doneItem = items[1]
        assertEquals(doneItem.completedAt!! + 7.days, doneItem.downloadUntil)
        assertNull(items[0].downloadUntil, "deletions have no file")
        assertTrue(items.drop(2).all { it.status == "failed" && it.downloadUntil == null })
    }

    // ---- GET /v1/me/data-requests/{id}/file ----

    @Test
    fun given_doneExport_when_ownerDownloads_then_jsonAttachmentNamedByDate() = api {
        signUp()
        val id = doneExport(sam.uid, """{"schemaVersion":1,"chat":[]}""", madeAt = "2026-11-27T23:30:00Z")

        val response = file(id)

        assertEquals(HttpStatusCode.OK, response.status, response.bodyAsText())
        assertEquals(ContentType.Application.Json, response.contentType()?.withoutParameters())
        assertEquals(
            "attachment; filename=\"yeahbuddy-export-2026-11-27.json\"",
            response.headers[HttpHeaders.ContentDisposition],
        )
        assertEquals("""{"schemaVersion":1,"chat":[]}""", response.bodyAsText())
    }

    @Test
    fun given_fileNotTheCallers_orExpired_orNotBuilt_when_downloaded_then_404Always() = api {
        signUp()
        signUp("eve")
        val evesFile = doneExport(eve.uid, """{"secret":true}""", madeAt = "2026-11-27T10:00:00Z")
        val expired = doneExport(sam.uid, "{}", madeAt = "2026-11-01T10:00:00Z", expiresAt = "now() - interval '1 s'")
        val queued = export().dataRequest().id

        listOf(evesFile, expired, queued, UUID.randomUUID(), "not-a-uuid").forEach { id ->
            assertError(file(id), HttpStatusCode.NotFound, "not_found")
        }
    }

    // ---- the deleting account (plan C2) ----

    @Test
    fun given_deletingAccount_when_callingMe_then_401AccountDeleting_withNoDate() = api {
        signUp()
        val done = doneExport(sam.uid, "{}", madeAt = "2026-11-27T10:00:00Z")
        setDeleting(sam.uid)

        val calls = listOf(
            signUp(),
            client.get("/v1/me") { auth("sam") },
            client.get("/v1/me/data-requests") { auth("sam") },
            export(),
            file(done),
        )
        calls.forEach { response ->
            assertError(response, HttpStatusCode.Unauthorized, "account_deleting")
            assertTrue(!response.bodyAsText().contains("2026"), "the date comes from the 202 the phone stored")
        }
        assertEquals(1, count("identity.data_requests WHERE user_id = '${sam.uid}'"))
    }

    @Test
    fun given_deletingAccountWithCurrentConsent_when_usingTheCoachOrMemories_then_401Deleting_or403Consent() = api {
        signUp()
        grantHealth(sam.uid)
        createCompanion(sam.uid)
        assertEquals(HttpStatusCode.OK, client.get("/v1/memories") { auth("sam") }.status) // allowed while active

        setDeleting(sam.uid)

        assertError(sendChat(), HttpStatusCode.Unauthorized, "account_deleting")
        assertError(client.get("/v1/memories") { auth("sam") }, HttpStatusCode.Forbidden, "consent_required")
        assertEquals(0, count("companion.chat_messages WHERE user_id = '${sam.uid}'"))
    }

    // ---- POST /v1/me created ----

    @Test
    fun given_newAccount_when_upserted_then_createdTrueOnce() = api {
        val first = signUp()
        assertEquals(HttpStatusCode.Created, first.status)
        assertTrue(strict.decodeFromString<MeResponse>(first.bodyAsText()).created)

        val again = signUp()
        assertEquals(HttpStatusCode.OK, again.status)
        assertEquals(
            false,
            strict.parseToJsonElement(again.bodyAsText()).jsonObject["created"]?.jsonPrimitive?.content?.toBoolean(),
        )
    }

    // ---- withdrawal regression (M04 + M11, proven again in M17) ----

    @Test
    fun given_healthConsentWithdrawn_then_bodyStatsAndEveryMemoryGone_andTheCoachLocked() = api {
        signUp()
        grantHealth(sam.uid)
        createCompanion(sam.uid)
        val memory = UUID.randomUUID()
        owner(
            """
            UPDATE identity.user_profiles SET height_cm = 180, weight_kg = 80, birth_year = 1990, sex = 'male'
                WHERE user_id = '${sam.uid}';
            INSERT INTO memory.memories (id, user_id, category, text, source)
                VALUES ('$memory', '${sam.uid}', 'injury', 'Left knee hurts', 'chat');
            INSERT INTO memory.memory_events (id, user_id, memory_id, action, actor)
                VALUES (gen_random_uuid(), '${sam.uid}', '$memory', 'created', 'companion');
            INSERT INTO memory.forgotten (id, user_id, fingerprint, topic, reason)
                VALUES (gen_random_uuid(), '${sam.uid}', '${"a".repeat(64)}', 'injury:knee', 'deleted');
            """,
        )

        val withdrawn = client.put("/v1/me/consents") {
            auth("sam")
            header("X-Platform", "android")
            contentType(ContentType.Application.Json)
            setBody("""{"items":[{"kind":"health_ai","granted":false,"policyVersion":"${HealthAiPolicy.VERSION}"}]}""")
        }

        assertEquals(HttpStatusCode.OK, withdrawn.status, withdrawn.bodyAsText())
        val profile = strict.decodeFromString<MeResponse>(client.get("/v1/me") { auth("sam") }.bodyAsText()).profile
        assertEquals(
            listOf(null, null, null, null),
            listOf(profile.heightCm, profile.weightKg, profile.birthYear, profile.sex),
        )
        assertEquals(
            1,
            count(
                "identity.user_profiles WHERE user_id = '${sam.uid}' AND height_cm IS NULL AND weight_kg IS NULL " +
                    "AND birth_year IS NULL AND sex IS NULL",
            ),
        )
        listOf("memories", "memory_events", "forgotten").forEach { table ->
            assertEquals(0, count("memory.$table WHERE user_id = '${sam.uid}'"), table)
        }
        assertError(sendChat(), HttpStatusCode.Forbidden, "consent_required")
    }

    // ---- CORS for the web delete page (S8) ----

    @Test
    fun given_localWebOrigin_when_preflightingDelete_then_allowed_andOtherOriginsNot() = api {
        suspend fun preflight(origin: String) = client.options("/v1/me") {
            header(HttpHeaders.Origin, origin)
            header(HttpHeaders.AccessControlRequestMethod, "DELETE")
            header(HttpHeaders.AccessControlRequestHeaders, "authorization,idempotency-key")
        }

        val allowed = preflight(WEB_ORIGIN)
        assertEquals(HttpStatusCode.OK, allowed.status)
        assertEquals(WEB_ORIGIN, allowed.headers[HttpHeaders.AccessControlAllowOrigin])
        assertNull(preflight("https://evil.example").headers[HttpHeaders.AccessControlAllowOrigin])
    }
}
