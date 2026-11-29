// /v1/memories through real routing, auth and error handling, over a REAL Postgres queried as app_api
// (docs/plans/M11-interfaces.md §1). The list, PATCH revisions, two-user IDOR (404, DELETE 204), the "deleted" markers,
// Undo of a save / update / forget (stale, repeated, gone), the consent rules (deletes never need it) and guests.
// Skipped automatically when Docker isn't running.
package app.yeahbuddy.server.memory

import app.yeahbuddy.model.account.HealthAiPolicy
import app.yeahbuddy.model.memory.MemoryDto
import app.yeahbuddy.model.memory.MemoryListResponse
import app.yeahbuddy.model.memory.MemoryUndoResponse
import app.yeahbuddy.server.core.auth.ApiAuth
import app.yeahbuddy.server.core.auth.AppCheckMode
import app.yeahbuddy.server.core.auth.FakeIdTokenVerifier
import app.yeahbuddy.server.core.auth.VerifiedUser
import app.yeahbuddy.server.core.auth.installApiAuth
import app.yeahbuddy.server.core.db.Database
import app.yeahbuddy.server.core.db.TestPostgres
import app.yeahbuddy.server.core.db.TestPostgres.api
import app.yeahbuddy.server.core.db.TestPostgres.connectAs
import app.yeahbuddy.server.core.db.TestPostgres.owner
import app.yeahbuddy.server.core.db.TestPostgres.queryInt
import app.yeahbuddy.server.core.db.TestPostgres.run
import app.yeahbuddy.server.core.installServiceBasics
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.patch
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.config.MapApplicationConfig
import io.ktor.server.routing.routing
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer
import java.sql.Connection
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

@Testcontainers(disabledWithoutDocker = true)
class MemoryRoutesIT {

    companion object {
        @Container
        @JvmStatic
        val postgres: PostgreSQLContainer = TestPostgres.container()

        private lateinit var db: Database

        @BeforeAll
        @JvmStatic
        fun connect() {
            db = Database.connect(app = postgres.api(), migrate = postgres.owner())
        }

        @AfterAll
        @JvmStatic
        fun close() = db.close()
    }

    private val store by lazy { MemoryStore(db.exposed) }
    private val tokens = ConcurrentHashMap<String, VerifiedUser>()

    private fun app(block: suspend ApplicationTestBuilder.() -> Unit) = testApplication {
        environment { config = MapApplicationConfig() }
        application {
            installServiceBasics()
            installApiAuth(ApiAuth(FakeIdTokenVerifier(tokens), AppCheckMode.OFF, { false }, requestsPerMinute = 1_000))
            routing { memoryRoutes(lazyOf(MemoryService(store))) }
        }
        block()
    }

    private fun <T> asOwner(block: (Connection) -> T) = postgres.connectAs(postgres.username, postgres.password, block)

    private fun count(sql: String) = asOwner { it.queryInt("SELECT count(*) FROM $sql") }

    /** A signed-in user whose latest health_ai answer is [granted] at [version] (null = never asked). */
    private fun user(
        granted: Boolean? = true,
        version: String = HealthAiPolicy.VERSION,
        provider: String = "google",
    ): VerifiedUser {
        val uid = "uid-${UUID.randomUUID()}"
        asOwner { it.run("INSERT INTO identity.users (id) VALUES ('$uid')") }
        if (granted != null) consent(uid, granted, version)
        return VerifiedUser(uid, provider, null, false).also { tokens[uid] = it }
    }

    private fun consent(uid: String, granted: Boolean, version: String = HealthAiPolicy.VERSION) = asOwner {
        it.run(
            "INSERT INTO identity.consents (id, user_id, kind, granted, policy_version, source, created_at) " +
                "VALUES (gen_random_uuid(), '$uid', 'health_ai', $granted, '$version', 'ios', clock_timestamp())",
        )
    }

    private fun HttpRequestBuilder.auth(user: VerifiedUser) = bearerAuth(user.uid)

    private fun HttpRequestBuilder.json(body: String) {
        contentType(ContentType.Application.Json)
        setBody(body)
    }

    private suspend fun HttpResponse.code() =
        Json.parseToJsonElement(bodyAsText()).jsonObject["error"]!!.jsonObject["code"]!!.jsonPrimitive.content

    private suspend fun saved(user: VerifiedUser, draft: MemoryDraft): SaveOutcome.Saved =
        assertIs<SaveOutcome.Saved>(store.save(user.uid, draft, Actor.COMPANION, null, null))

    private suspend fun ApplicationTestBuilder.list(user: VerifiedUser): MemoryListResponse =
        Json.decodeFromString(client.get("/v1/memories") { auth(user) }.bodyAsText())

    private suspend fun ApplicationTestBuilder.patch(user: VerifiedUser, id: Any, body: String) =
        client.patch("/v1/memories/$id") {
            auth(user)
            json(body)
        }

    private suspend fun ApplicationTestBuilder.undo(user: VerifiedUser, id: Any, eventId: Any) =
        client.post("/v1/memories/$id/undo") {
            auth(user)
            json("""{"eventId":"$eventId"}""")
        }

    private suspend fun HttpResponse.undone(): MemoryUndoResponse = Json.decodeFromString(bodyAsText())

    private val knee = MemoryDraft("injury", "Left knee injured", entities = listOf("knee", "left"), severity = "high")
    private val goal = MemoryDraft("goal", "Run a 5k in May")
    private val diet = MemoryDraft("diet", "Vegetarian")

    // ---- list and edit ----

    @Test
    fun given_memoriesInSeveralCategories_when_get_then_allNewestFirstAsSharedDtos() = app {
        val user = user()
        val first = saved(user, knee).memory
        saved(user, goal)
        val last = saved(user, diet).memory

        val response = client.get("/v1/memories") { auth(user) }

        assertEquals(HttpStatusCode.OK, response.status)
        val body = Json.decodeFromString<MemoryListResponse>(response.bodyAsText())
        assertEquals(3, body.count)
        assertEquals(listOf("diet", "goal", "injury"), body.items.map { it.category })
        assertEquals(last.id.toString(), body.items.first().id)
        val injury = body.items.last()
        assertEquals(first.id.toString(), injury.id)
        assertEquals("Left knee injured", injury.text)
        assertEquals("high", injury.severity)
        assertEquals("chat", injury.source)
        assertEquals(1, injury.revision)
        assertEquals(false, injury.editedByUser)
        assertNull(injury.expiresAt)
    }

    @Test
    fun given_patch_when_revisionCurrentThenStale_then200Edited_then409Conflict() = app {
        val user = user()
        val memory = saved(user, knee).memory

        val ok = patch(user, memory.id, """{"revision":1,"text":"Right knee injured","category":"injury"}""")
        assertEquals(HttpStatusCode.OK, ok.status)
        val edited = Json.decodeFromString<MemoryDto>(ok.bodyAsText())
        assertEquals("Right knee injured", edited.text)
        assertEquals(2, edited.revision)
        assertTrue(edited.editedByUser)

        val stale = patch(user, memory.id, """{"revision":1,"text":"Both knees"}""")
        assertEquals(HttpStatusCode.Conflict, stale.status)
        assertEquals("conflict", stale.code())
        assertEquals(listOf("Right knee injured"), list(user).items.map { it.text })
    }

    @Test
    fun given_badPatch_when_sent_then400ValidationFailed() = app {
        val user = user()
        val memory = saved(user, knee).memory
        for (body in listOf(
            """{"revision":1,"text":""}""",
            """{"revision":1,"text":"   "}""",
            """{"revision":1,"text":"${"a".repeat(301)}"}""",
            """{"revision":1,"category":"secrets"}""",
            """{"text":"No revision"}""",
        )) {
            val response = patch(user, memory.id, body)
            assertEquals(HttpStatusCode.BadRequest, response.status, body)
            assertEquals("validation_failed", response.code(), body)
        }
        assertEquals(listOf("Left knee injured"), list(user).items.map { it.text })
    }

    @Test
    fun given_someoneElsesMemory_when_anyRoute_then404OrSilent204_andNothingChanged() = app {
        val owner = user()
        val other = user()
        val saved = saved(owner, knee)
        val id = saved.memory.id

        assertEquals(0, list(other).count)
        assertEquals(HttpStatusCode.NotFound, patch(other, id, """{"revision":1,"text":"Mine now"}""").status)
        assertEquals(HttpStatusCode.NotFound, undo(other, id, saved.eventId).status)
        assertEquals(HttpStatusCode.NotFound, patch(other, "not-a-uuid", """{"revision":1}""").status)
        assertEquals(HttpStatusCode.NoContent, client.delete("/v1/memories/$id") { auth(other) }.status)
        assertEquals(
            HttpStatusCode.NoContent,
            client.delete("/v1/memories/${UUID.randomUUID()}") {
                auth(other)
            }.status,
        )
        assertEquals(HttpStatusCode.NoContent, client.delete("/v1/memories/not-a-uuid") { auth(other) }.status)

        assertEquals(listOf("Left knee injured"), list(owner).items.map { it.text })
        assertEquals(0, count("memory.forgotten WHERE user_id IN ('${owner.uid}', '${other.uid}')"))
    }

    // ---- delete ----

    @Test
    fun given_delete_when_ownMemory_then204_rowGone_andTextFreeMarkerWritten() = app {
        val user = user()
        val id = saved(user, knee).memory.id

        assertEquals(HttpStatusCode.NoContent, client.delete("/v1/memories/$id") { auth(user) }.status)

        assertEquals(0, list(user).count)
        assertEquals(0, count("memory.memories WHERE id = '$id'"))
        assertEquals(1, count("memory.forgotten WHERE user_id = '${user.uid}' AND reason = 'deleted'"))
    }

    @Test
    fun given_deleteAll_when_sent_then204_markerPerMemory_andNightlyMarkMoved() = app {
        val user = user()
        listOf(knee, goal, diet).forEach { saved(user, it) }

        assertEquals(HttpStatusCode.NoContent, client.delete("/v1/memories") { auth(user) }.status)

        assertEquals(0, count("memory.memories WHERE user_id = '${user.uid}'"))
        assertEquals(3, count("memory.forgotten WHERE user_id = '${user.uid}' AND reason = 'cleared'"))
        assertEquals(
            1,
            count(
                "memory.consolidation_state WHERE user_id = '${user.uid}' " +
                    "AND consolidated_until > now() - interval '1 minute'",
            ),
        )
    }

    // ---- undo ----

    @Test
    fun given_undoOfASave_when_sent_then200NullMemory_deletedWithUndoneMarker_andAgain404() = app {
        val user = user()
        val saved = saved(user, knee)

        val response = undo(user, saved.memory.id, saved.eventId)

        assertEquals(HttpStatusCode.OK, response.status)
        assertEquals(MemoryUndoResponse(undone = true, memory = null), response.undone())
        assertEquals(0, count("memory.memories WHERE id = '${saved.memory.id}'"))
        assertEquals(1, count("memory.forgotten WHERE user_id = '${user.uid}' AND reason = 'undone'"))
        // Q26: the memory is gone, so a repeat can't be told apart from "deleted elsewhere": 404, the phone's "done".
        assertEquals(HttpStatusCode.NotFound, undo(user, saved.memory.id, saved.eventId).status)
    }

    @Test
    fun given_undoOfAnUpdate_when_sentTwice_then200OldVersionBothTimes() = app {
        val user = user()
        val memory = saved(user, knee).memory
        val update = assertIs<UpdateOutcome.Updated>(
            store.update(user.uid, memory.id, MemoryChange(text = "Right knee injured"), Actor.COMPANION, null),
        )

        val first = undo(user, memory.id, update.eventId)
        val second = undo(user, memory.id, update.eventId)

        assertEquals(HttpStatusCode.OK, first.status)
        val restored = assertIs<MemoryDto>(first.undone().memory)
        assertEquals("Left knee injured", restored.text)
        assertEquals(3, restored.revision)
        assertEquals(HttpStatusCode.OK, second.status)
        assertEquals(first.undone(), second.undone())
        assertEquals(listOf("Left knee injured"), list(user).items.map { it.text })
        assertEquals(
            1,
            count("memory.memory_events WHERE memory_id = '${memory.id}' AND undoes = '${update.eventId}'"),
        )
    }

    @Test
    fun given_undoOfAForget_when_sent_then200_memoryActiveAgain() = app {
        val user = user()
        val memory = saved(user, knee).memory
        val forget = assertIs<UpdateOutcome.Updated>(store.forget(user.uid, memory.id, Actor.COMPANION, null))
        assertEquals(0, list(user).count)

        val response = undo(user, memory.id, forget.eventId)

        assertEquals(HttpStatusCode.OK, response.status)
        assertEquals(memory.id.toString(), response.undone().memory?.id)
        assertEquals(listOf(memory.id.toString()), list(user).items.map { it.id })
        assertEquals(0, count("memory.memories WHERE id = '${memory.id}' AND archived_at IS NOT NULL"))
    }

    @Test
    fun given_changeNoLongerLatest_when_undo_then409UndoStale_andNothingChanged() = app {
        val user = user()
        val saved = saved(user, knee)
        assertEquals(HttpStatusCode.OK, patch(user, saved.memory.id, """{"revision":1,"text":"Both knees"}""").status)

        val response = undo(user, saved.memory.id, saved.eventId)

        assertEquals(HttpStatusCode.Conflict, response.status)
        assertEquals("undo_stale", response.code())
        assertEquals(listOf("Both knees"), list(user).items.map { it.text })
    }

    @Test
    fun given_eventOfAnotherMemoryOrUnknown_when_undo_then404() = app {
        val user = user()
        val a = saved(user, knee)
        val b = saved(user, goal)

        assertEquals(HttpStatusCode.NotFound, undo(user, a.memory.id, b.eventId).status)
        assertEquals(HttpStatusCode.NotFound, undo(user, a.memory.id, UUID.randomUUID()).status)
        assertEquals(HttpStatusCode.BadRequest, undo(user, a.memory.id, "not-a-uuid").status)
        assertEquals(2, list(user).count)
    }

    // ---- consent ----

    @Test
    fun given_consentNotCurrent_when_readEditOrRestore_then403_butDeletesWork() = app {
        val user = user()
        val kept = saved(user, knee).memory
        val forgotten = saved(user, goal).memory
        val forget = assertIs<UpdateOutcome.Updated>(store.forget(user.uid, forgotten.id, Actor.COMPANION, null))
        saved(user, diet)
        consent(user.uid, granted = true, version = "health-ai-2025-01") // an older text: kept, hidden, read-only

        for (response in listOf(
            client.get("/v1/memories") { auth(user) },
            patch(user, kept.id, """{"revision":1,"text":"Right knee"}"""),
            undo(user, forgotten.id, forget.eventId),
        )) {
            assertEquals(HttpStatusCode.Forbidden, response.status)
            assertEquals("consent_required", response.code())
        }
        assertEquals(1, count("memory.memories WHERE id = '${forgotten.id}' AND status = 'archived'"))

        assertEquals(HttpStatusCode.NoContent, client.delete("/v1/memories/${kept.id}") { auth(user) }.status)
        assertEquals(0, count("memory.memories WHERE id = '${kept.id}'"))
        assertEquals(HttpStatusCode.NoContent, client.delete("/v1/memories") { auth(user) }.status)
        assertEquals(0, count("memory.memories WHERE user_id = '${user.uid}'"))
    }

    @Test
    fun given_noConsent_when_undoOfASave_then200_becauseItIsADelete() = app {
        val user = user()
        val saved = saved(user, knee)
        consent(user.uid, granted = false)

        val response = undo(user, saved.memory.id, saved.eventId)

        assertEquals(HttpStatusCode.OK, response.status)
        assertEquals(0, count("memory.memories WHERE user_id = '${user.uid}'"))
    }

    // ---- guests ----

    @Test
    fun given_guestWithConsent_when_get_then200WithTheirMemories() = app {
        val guest = user(provider = "anonymous")
        saved(guest, knee.copy(source = "onboarding"))

        val response = client.get("/v1/memories") { auth(guest) }

        assertEquals(HttpStatusCode.OK, response.status)
        assertEquals(
            listOf("onboarding"),
            Json.decodeFromString<MemoryListResponse>(response.bodyAsText()).items.map {
                it.source
            },
        )
    }
}
