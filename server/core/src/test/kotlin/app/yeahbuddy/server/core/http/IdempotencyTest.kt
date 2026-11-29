// call.idempotent(): replay, 409 on a changed body or a still-running duplicate, 400 on a bad key, retry after
// a failure, per-user keys. The Postgres store itself: IdempotencyStoreIT.
package app.yeahbuddy.server.core.http

import app.yeahbuddy.server.core.auth.ApiAuth
import app.yeahbuddy.server.core.auth.AppCheckMode
import app.yeahbuddy.server.core.auth.FakeIdTokenVerifier
import app.yeahbuddy.server.core.auth.VerifiedUser
import app.yeahbuddy.server.core.auth.authenticatedUser
import app.yeahbuddy.server.core.auth.installApiAuth
import app.yeahbuddy.server.core.auth.user
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.config.MapApplicationConfig
import io.ktor.server.request.receiveText
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals

class IdempotencyTest {

    private val store = InMemoryIdempotencyStore()
    private val runs = AtomicInteger()
    private val key = UUID.randomUUID().toString()

    private val users = mapOf(
        "t1" to VerifiedUser("u1", "google", null, false),
        "t2" to VerifiedUser("u2", "google", null, false),
    )

    private fun app(block: suspend ApplicationTestBuilder.() -> Unit) = testApplication {
        environment { config = MapApplicationConfig() }
        application {
            installPlugins()
            installApiAuth(ApiAuth(FakeIdTokenVerifier(users), AppCheckMode.OFF, { true }))
            routing {
                authenticatedUser {
                    post("/act") {
                        val body = call.receiveText()
                        call.idempotent(store, "POST /act", body) {
                            val n = runs.incrementAndGet()
                            when (body) {
                                "boom" -> error("handler failed")

                                "invalid" -> StoredResponse(HttpStatusCode.BadRequest, null)

                                else -> StoredResponse(
                                    HttpStatusCode.Created,
                                    buildJsonObject {
                                        put("run", JsonPrimitive(n))
                                        put("uid", JsonPrimitive(call.user.uid))
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
        block()
    }

    private suspend fun ApplicationTestBuilder.act(
        body: String = "{}",
        idempotencyKey: String? = key,
        token: String = "t1",
    ) = client.post("/act") {
        header(HttpHeaders.Authorization, "Bearer $token")
        idempotencyKey?.let { header(IDEMPOTENCY_KEY_HEADER, it) }
        setBody(body)
    }

    private suspend fun HttpResponse.errorCode() =
        kotlinx.serialization.json.Json.parseToJsonElement(bodyAsText()).jsonObject.getValue("error")
            .jsonObject.getValue("code").jsonPrimitive.content

    @Test
    fun sameKeySameBody_runsOnce_andReplaysTheStoredResponse() = app {
        val first = act()
        val second = act()

        assertEquals(HttpStatusCode.Created, first.status)
        assertEquals(HttpStatusCode.Created, second.status)
        assertEquals(first.bodyAsText(), second.bodyAsText())
        assertEquals(1, runs.get())
    }

    @Test
    fun sameKeyDifferentBody_is409Conflict() = app {
        act("""{"a":1}""")
        val changed = act("""{"a":2}""")

        assertEquals(HttpStatusCode.Conflict, changed.status)
        assertEquals("conflict", changed.errorCode())
        assertEquals(1, runs.get())
    }

    @Test
    fun keyStillRunning_is409Conflict_andDoesNotRunAgain() = app {
        store.claim("u1", UUID.fromString(key), "POST /act", requestHash("POST /act", "{}"))

        val duplicate = act()

        assertEquals(HttpStatusCode.Conflict, duplicate.status)
        assertEquals(0, runs.get())
    }

    @Test
    fun notAUuid_is400ValidationFailed() = app {
        listOf("abc", "1-2-3-4-5", "").forEach { bad ->
            val response = act(idempotencyKey = bad)
            assertEquals(HttpStatusCode.BadRequest, response.status, bad)
            assertEquals("validation_failed", response.errorCode())
        }
        assertEquals(0, runs.get())
    }

    @Test
    fun noKey_runsEveryTime() = app {
        act(idempotencyKey = null)
        act(idempotencyKey = null)

        assertEquals(2, runs.get())
    }

    @Test
    fun failedRun_releasesTheKey_soTheRetryRuns() = app {
        assertEquals(HttpStatusCode.InternalServerError, act("boom").status)
        assertEquals(HttpStatusCode.InternalServerError, act("boom").status)
        assertEquals(2, runs.get())

        assertEquals(HttpStatusCode.BadRequest, act("invalid", idempotencyKey = UUID.randomUUID().toString()).status)
    }

    @Test
    fun errorResponses_areNotStored() = app {
        val retryKey = UUID.randomUUID().toString()
        act("invalid", idempotencyKey = retryKey)
        act("invalid", idempotencyKey = retryKey)

        assertEquals(2, runs.get())
    }

    @Test
    fun sameKey_fromAnotherUser_doesNotCollide() = app {
        val mine = act(token = "t1")
        val theirs = act(token = "t2")

        assertEquals(HttpStatusCode.Created, theirs.status)
        assertEquals(2, runs.get())
        assertEquals(
            "u2",
            kotlinx.serialization.json.Json.parseToJsonElement(
                theirs.bodyAsText(),
            ).jsonObject["uid"]?.jsonPrimitive?.content,
        )
        assertEquals(HttpStatusCode.Created, mine.status)
    }
}
