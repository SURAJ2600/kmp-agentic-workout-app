// POST /v1/companion/reset end to end (plan M17 S4, interfaces §1): real routing, auth and errors -> turn cancel ->
// one transaction under the profile lock -> Postgres as app_api. Name, style, chat, cards, reports and the summary go;
// memories stay (their link to a deleted message becomes NULL) unless deleteMemory; the nightly mark moves to now.
// Another user's rows are never touched. Seed rows are written as the owner. A message claimed while a reset runs
// waits for it and then finds no companion (409); a deleting account is refused on every chat route (401).
package app.yeahbuddy.server.companion

import app.yeahbuddy.model.companion.CompanionStreamEvent
import app.yeahbuddy.model.companion.MessagePage
import app.yeahbuddy.model.companion.SseEventCodec
import app.yeahbuddy.server.companion.CompanionDb.owner
import app.yeahbuddy.server.companion.CompanionDb.ownerInt
import app.yeahbuddy.server.core.auth.VerifiedUser
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.ApplicationTestBuilder
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.testcontainers.junit.jupiter.Testcontainers
import java.sql.DriverManager
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

@Testcontainers(disabledWithoutDocker = true)
class CompanionResetIT {
    private val provider = ChatProvider()
    private val api = CompanionApi(CompanionDb.db.exposed, CompanionDb.gateway(provider))

    /** What a user with a full coach history has: the ids the checks look at. */
    private class Seeded(val user: VerifiedUser, val message: UUID, val memory: UUID)

    /** Companion, a user message + reply with a card and a report, a summary, and a memory saved from the message. */
    private fun seeded(): Seeded {
        val user = CompanionDb.newUser().also { CompanionDb.createCompanion(it.uid) }
        val uid = user.uid
        val message = UUID.randomUUID()
        val reply = UUID.randomUUID()
        val memory = UUID.randomUUID()
        owner(
            """
            INSERT INTO companion.chat_messages (id, user_id, role, content, status, created_at)
                VALUES ('$message', '$uid', 'user', 'My knee hurts', 'complete', now() - interval '1 hour');
            INSERT INTO companion.chat_messages (id, user_id, role, content, reply_to_id, status, created_at)
                VALUES ('$reply', '$uid', 'assistant', 'Easy on the legs', '$message', 'complete',
                        now() - interval '59 minutes');
            INSERT INTO companion.cards (id, user_id, message_id, type, payload)
                VALUES ('${UUID.randomUUID()}', '$uid', '$reply', 'plan', '{}');
            INSERT INTO companion.message_reports (id, message_id, user_id, reason)
                VALUES ('${UUID.randomUUID()}', '$reply', '$uid', 'wrong');
            INSERT INTO companion.conversation_summaries (user_id, summary, covers_until_id)
                VALUES ('$uid', 'Talked about knees', '$reply');
            INSERT INTO memory.memories (id, user_id, category, text, entities, source, source_message_id)
                VALUES ('$memory', '$uid', 'injury', 'Sore left knee', '{knee}', 'chat', '$message');
            INSERT INTO memory.memory_events (id, user_id, memory_id, action, actor, source_message_id)
                VALUES ('${UUID.randomUUID()}', '$uid', '$memory', 'created', 'companion', '$message');
            INSERT INTO memory.consolidation_state (user_id, consolidated_until)
                VALUES ('$uid', now() - interval '2 days');
            """,
        )
        return Seeded(user, message, memory)
    }

    /** Row counts per table for [uid], in a fixed order (companion, chat, cards, reports, summary, memories). */
    private fun rows(uid: String) = listOf(
        "companion.companions",
        "companion.chat_messages",
        "companion.cards",
        "companion.message_reports",
        "companion.conversation_summaries",
        "memory.memories",
    ).map { ownerInt("SELECT count(*) FROM $it WHERE user_id = '$uid'") }

    private suspend fun ApplicationTestBuilder.reset(user: VerifiedUser, deleteMemory: Boolean? = false) =
        client.post("/v1/companion/reset") {
            auth(user)
            json(deleteMemory?.let { """{"deleteMemory":$it}""" } ?: "{}")
        }

    private suspend fun HttpResponse.code() =
        Json.parseToJsonElement(bodyAsText()).jsonObject["error"]!!.jsonObject["code"]!!.jsonPrimitive.content

    private suspend fun waitFor(condition: () -> Boolean) = withTimeout(5_000) {
        while (!condition()) delay(10)
    }

    @Test
    fun given_fullHistory_when_resetKeepingMemory_then_coachGone_memoryKeptUnlinked_markMoved_otherUserUntouched() =
        companionApp(api) {
            val me = seeded()
            val other = seeded()
            val otherBefore = rows(other.user.uid)

            val response = reset(me.user)

            assertEquals(HttpStatusCode.NoContent, response.status, response.bodyAsText())
            assertEquals(listOf(0, 0, 0, 0, 0, 1), rows(me.user.uid))
            assertNull(
                CompanionDb.asOwner { c ->
                    c.createStatement().use { st ->
                        st.executeQuery("SELECT source_message_id FROM memory.memories WHERE id = '${me.memory}'")
                            .use {
                                it.next()
                                it.getString(1)
                            }
                    }
                },
                "the memory no longer points at the deleted message",
            )
            assertEquals(1, ownerInt("SELECT count(*) FROM memory.memory_events WHERE memory_id = '${me.memory}'"))
            assertEquals(
                1,
                ownerInt(
                    "SELECT count(*) FROM memory.consolidation_state WHERE user_id = '${me.user.uid}' " +
                        "AND consolidated_until > now() - interval '1 minute'",
                ),
                "the nightly job won't read anything from before the reset",
            )
            assertEquals(otherBefore, rows(other.user.uid))
            assertEquals(listOf(1, 2, 1, 1, 1, 1), otherBefore)
            assertEquals(
                1,
                ownerInt("SELECT count(*) FROM memory.memories WHERE source_message_id = '${other.message}'"),
            )

            // What the apps read next: setup again, an empty history, and no chat until a new companion exists.
            assertEquals(HttpStatusCode.NotFound, client.get("/v1/companion") { auth(me.user) }.status)
            val history = client.get("/v1/companion/messages") { auth(me.user) }
            assertEquals(emptyList(), Json.decodeFromString<MessagePage>(history.bodyAsText()).items)
            val send = client.post("/v1/companion/messages") {
                auth(me.user)
                json("""{"id":"${UUID.randomUUID()}","content":"hi"}""")
            }
            assertEquals(HttpStatusCode.Conflict, send.status)
            assertEquals("companion_required", send.code())
        }

    @Test
    fun given_fullHistory_when_resetDeletingMemory_then_memoriesClearedWithMarkers_otherUserKeepsTheirs() =
        companionApp(api) {
            val me = seeded()
            val other = seeded()

            val response = reset(me.user, deleteMemory = true)

            assertEquals(HttpStatusCode.NoContent, response.status, response.bodyAsText())
            assertEquals(listOf(0, 0, 0, 0, 0, 0), rows(me.user.uid))
            assertEquals(
                1,
                ownerInt(
                    "SELECT count(*) FROM memory.forgotten WHERE user_id = '${me.user.uid}' AND reason = 'cleared'",
                ),
                "a marker per memory, so the nightly job can't bring it back",
            )
            assertEquals(listOf(1, 2, 1, 1, 1, 1), rows(other.user.uid))
        }

    @Test
    fun given_noCompanionOrNoConsent_when_reset_then_204_andAgain204() = companionApp(api) {
        val never = CompanionDb.newUser()
        val withdrawn = seeded().user.also { CompanionDb.grantConsent(it.uid, granted = false) }

        for (user in listOf(never, withdrawn)) {
            assertEquals(HttpStatusCode.NoContent, reset(user).status)
            assertEquals(HttpStatusCode.NoContent, reset(user, deleteMemory = null).status) // idempotent; body default
            assertEquals(0, rows(user.uid).take(5).sum())
        }
    }

    @Test
    fun given_guestOrDeletingAccount_when_reset_then_refused_andNothingDeleted() = companionApp(api) {
        val guest = reset(CompanionDb.guest())
        assertEquals(HttpStatusCode.Forbidden, guest.status)
        assertEquals("account_required", guest.code())

        val deleting = seeded()
        owner("UPDATE identity.users SET status = 'deleting' WHERE id = '${deleting.user.uid}'")
        val response = reset(deleting.user, deleteMemory = true)
        assertEquals(HttpStatusCode.Unauthorized, response.status)
        assertEquals("account_deleting", response.code())
        assertEquals(listOf(1, 2, 1, 1, 1, 1), rows(deleting.user.uid))
    }

    @Test
    fun given_deletingAccount_when_anyChatRoute_then_401AccountDeleting() = companionApp(api) {
        val deleting = seeded()
        CompanionDb.grantConsent(deleting.user.uid)
        owner("UPDATE identity.users SET status = 'deleting' WHERE id = '${deleting.user.uid}'")
        val id = deleting.message
        val responses = listOf(
            client.get("/v1/companion") { auth(deleting.user) },
            client.put("/v1/companion") {
                auth(deleting.user)
                json("""{"name":"Max","personaPresetId":"${CompanionDb.COACH}"}""")
            },
            client.post("/v1/companion/messages") {
                auth(deleting.user)
                json("""{"id":"${UUID.randomUUID()}","content":"hi"}""")
            },
            client.get("/v1/companion/messages") { auth(deleting.user) },
            client.get("/v1/companion/messages/$id") { auth(deleting.user) },
            client.post("/v1/companion/messages/$id/report") {
                auth(deleting.user)
                json("""{"reason":"wrong"}""")
            },
            client.post("/v1/companion/cards/${UUID.randomUUID()}/confirm") {
                auth(deleting.user)
                json("""{"workoutId":"${UUID.randomUUID()}"}""")
            },
            client.post("/v1/companion/cards/${UUID.randomUUID()}/dismiss") { auth(deleting.user) },
        )
        responses.forEach { response ->
            val route = "${response.call.request.method.value} ${response.call.request.url.encodedPath}"
            assertEquals(HttpStatusCode.Unauthorized, response.status, route)
            assertEquals("account_deleting", response.code(), route)
        }
        assertEquals(listOf(1, 2, 1, 1, 1, 1), rows(deleting.user.uid)) // nothing written (the seeded report only)
    }

    @Test
    fun given_resetRunning_when_aMessageIsClaimed_then_itWaits_thenNoCompanion409_andNoRow() = companionApp(api) {
        val user = CompanionDb.newUser().also { CompanionDb.createCompanion(it.uid) }
        val waiting = {
            ownerInt("SELECT count(*) FROM pg_stat_activity WHERE wait_event_type = 'Lock' AND usename = 'app_api'")
        }
        // Holds the companion row: the reset gets as far as deleting it, inside its transaction, and waits there.
        val pg = CompanionDb.postgres
        DriverManager.getConnection(pg.jdbcUrl, pg.username, pg.password).use { holder ->
            holder.autoCommit = false
            holder.createStatement()
                .execute("SELECT 1 FROM companion.companions WHERE user_id = '${user.uid}' FOR UPDATE")
            coroutineScope {
                val reset = async { reset(user) }
                waitFor { waiting() == 1 }
                val send = async {
                    client.post("/v1/companion/messages") {
                        auth(user)
                        json("""{"id":"${UUID.randomUUID()}","content":"hi"}""")
                    }
                }
                waitFor { waiting() == 2 || send.isCompleted } // the claim waits for the reset (fixed code)
                holder.commit()
                assertEquals(HttpStatusCode.NoContent, reset.await().status)
                val response = send.await()
                assertEquals(HttpStatusCode.Conflict, response.status)
                assertEquals("companion_required", response.code())
            }
        }
        assertEquals(0, ownerInt("SELECT count(*) FROM companion.chat_messages WHERE user_id = '${user.uid}'"))
    }

    @Test
    fun given_replyStreaming_when_reset_then_turnCancelledFirst_noLateReply_spendSettled() = companionApp(api) {
        val reserved = { ownerInt("SELECT coalesce(sum(reserved_micros), 0) FROM ai.spend_days") }
        val before = reserved()
        provider.hold = CompletableDeferred() // the model never finishes on its own
        val user = CompanionDb.newUser().also { CompanionDb.createCompanion(it.uid) }
        val id = UUID.randomUUID()
        priced {
            coroutineScope {
                val stream = async {
                    client.post("/v1/companion/messages") {
                        auth(user)
                        json("""{"id":"$id","content":"hi"}""")
                    }.bodyAsText()
                }
                waitFor { api.registry[id]?.text()?.isNotEmpty() == true }
                assertTrue(reserved() > before, "the running call holds money")

                assertEquals(HttpStatusCode.NoContent, reset(user).status)

                assertEquals(before, reserved(), "settled before the reset answered")
                assertNull(api.registry[id], "the turn is over")
                assertEquals(0, ownerInt("SELECT count(*) FROM companion.chat_messages WHERE user_id = '${user.uid}'"))
                val last = stream.await().split("\n\n").last { it.startsWith("event:") }.lines()
                assertIs<CompanionStreamEvent.Error>(
                    SseEventCodec.decode(last[0].removePrefix("event: "), last[1].removePrefix("data: ")),
                )
            }
        }
        provider.hold!!.complete(Unit) // nothing is waiting any more: no row may come back
        delay(200)
        assertEquals(0, ownerInt("SELECT count(*) FROM companion.chat_messages WHERE user_id = '${user.uid}'"))
    }

    /** The coach model costs 1 micro-dollar per token while [block] runs (it is free otherwise: nothing reserved). */
    private inline fun <T> priced(block: () -> T): T {
        val price =
            "UPDATE ai.model_prices SET input_micros_per_mtok = %d, output_micros_per_mtok = %d WHERE model = " +
                "'${CompanionDb.COACH_MODEL}'"
        owner(price.format(1_000_000, 1_000_000))
        try {
            return block()
        } finally {
            owner(price.format(0, 0))
        }
    }
}
