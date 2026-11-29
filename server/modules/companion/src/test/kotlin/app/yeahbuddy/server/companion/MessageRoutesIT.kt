// POST /v1/companion/messages and the other chat routes end to end: real routing, auth and errors -> claim (advisory
// lock, rate limit, live-turn check) -> turn runner -> real gateway (kill switches, ai_calls rows) -> scripted model
// (ChatProvider) -> real tools -> Postgres (as app_api). docs/plans/M10-interfaces.md §1–§4.
package app.yeahbuddy.server.companion

import app.yeahbuddy.model.companion.CompanionStreamEvent
import app.yeahbuddy.model.companion.MessagePage
import app.yeahbuddy.model.companion.MessageWithReply
import app.yeahbuddy.model.companion.PlanCardDto
import app.yeahbuddy.model.companion.SseEventCodec
import app.yeahbuddy.server.ai.DenyAllAccessPolicy
import app.yeahbuddy.server.companion.CompanionDb.owner
import app.yeahbuddy.server.companion.CompanionDb.ownerInt
import app.yeahbuddy.server.companion.safety.Notices
import app.yeahbuddy.server.core.auth.VerifiedUser
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.preparePost
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.utils.io.readUTF8Line
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.testcontainers.junit.jupiter.Testcontainers
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

@Testcontainers(disabledWithoutDocker = true)
class MessageRoutesIT {
    private val provider = ChatProvider()
    private val api =
        CompanionApi(CompanionDb.db.exposed, CompanionDb.gateway(provider), CompanionConfig(heartbeatMs = PING_MS))
    private companion object {
        const val PING_MS = 50L
    }

    private val tag = (1..6).map { ('a'..'z').random() }.joinToString("")

    /** A user with consent and a companion, ready to chat. */
    private fun chatter(): VerifiedUser = CompanionDb.newUser().also { CompanionDb.createCompanion(it.uid) }

    private class Sse(val status: HttpStatusCode, val headers: io.ktor.http.Headers, val body: String) {
        val frames by lazy { body.split("\n\n").filter { it.isNotEmpty() } }
        val events by lazy {
            frames.filterNot { it.startsWith(":") }.map { frame ->
                val lines = frame.lines()
                assertEquals(2, lines.size, "one event line + one data line: $frame")
                SseEventCodec.decode(lines[0].removePrefix("event: "), lines[1].removePrefix("data: "))!!
            }
        }
        val text get() = events.filterIsInstance<CompanionStreamEvent.Delta>().joinToString("") { it.text }
        val done get() = events.last() as CompanionStreamEvent.Done
        val code get() = Json.parseToJsonElement(body).jsonObject["error"]!!.jsonObject["code"]!!.jsonPrimitive.content
    }

    private fun body(id: Any, content: String, extra: String = "") =
        """{"id":"$id","content":${Json.encodeToString(content)}$extra}"""

    private suspend fun ApplicationTestBuilder.send(
        user: VerifiedUser,
        id: Any,
        text: String,
        extra: String = "",
    ): Sse {
        val response = client.post("/v1/companion/messages") {
            auth(user)
            json(body(id, text, extra))
        }
        return Sse(response.status, response.headers, response.bodyAsText())
    }

    /** First column of the first row (as the owner), or null. */
    private fun ownerText(sql: String): String? = CompanionDb.asOwner { c ->
        c.createStatement().use { st -> st.executeQuery(sql).use { if (it.next()) it.getString(1) else null } }
    }

    private fun status(id: Any) = ownerText("SELECT status FROM companion.chat_messages WHERE id = '$id'")

    private fun replyOf(id: Any): Pair<String, String>? = ownerText(
        "SELECT status || '|' || content FROM companion.chat_messages WHERE reply_to_id = '$id' " +
            "ORDER BY created_at DESC LIMIT 1",
    )?.split("|", limit = 2)?.let { it[0] to it[1] }

    private fun aiCalls(id: Any) = ownerInt("SELECT count(*) FROM ai.ai_calls WHERE message_id = '$id'")

    private fun publishedLegs() = repeat(4) {
        val id = UUID.randomUUID()
        owner(
            "INSERT INTO catalog.exercises (id, slug, name, body_part, ppl_tag, equipment, level, category, status, " +
                "catalog_version) VALUES ('$id', 'ex-$id', '$tag leg $it', 'legs', 'legs', 'barbell', 'beginner', " +
                "'strength', 'published', 1)",
        )
    }

    private inline fun <T> killSwitchOff(block: () -> T): T {
        owner("UPDATE ai.kill_switches SET is_off = true WHERE key = 'companion'")
        try {
            return block()
        } finally {
            owner("UPDATE ai.kill_switches SET is_off = false WHERE key = 'companion'")
        }
    }

    // ---- The stream ----

    @Test
    fun given_trainingQuestion_when_sent_then_deltasCardDoneInOrder_andRowsSaved() = companionApp(api) {
        publishedLegs()
        val user = chatter()
        val id = UUID.randomUUID()

        val sse = send(user, id, "What should I train today?")

        assertEquals(HttpStatusCode.OK, sse.status)
        val contentType = sse.headers[HttpHeaders.ContentType]?.let(ContentType::parse)?.withoutParameters()
        assertEquals(ContentType.Text.EventStream, contentType)
        assertEquals("no-cache", sse.headers[HttpHeaders.CacheControl])
        assertEquals("no", sse.headers["X-Accel-Buffering"])
        val kinds = sse.events.map { it::class.simpleName }
        assertEquals(listOf("Card", "Delta", "Delta", "Delta", "Done"), kinds)
        assertEquals("Here's your plan. Tap Start when you're ready.", sse.text)
        val card = assertIs<PlanCardDto>((sse.events.first() as CompanionStreamEvent.Card).card)
        assertEquals(4, card.exercises.size)
        assertEquals("complete", sse.done.status)
        assertEquals(0, sse.done.creditsCharged)
        assertEquals("complete", status(id))
        assertEquals("complete" to sse.text, replyOf(id))
        assertEquals(sse.done.messageId, ownerText("SELECT message_id FROM companion.cards WHERE id = '${card.id}'"))
        assertEquals(3, aiCalls(id)) // search -> propose -> text: one ai_calls row per model call, all on the message
    }

    @Test
    fun given_finishedMessage_when_sentAgain_then_replayedWithoutAModelCall() = companionApp(api) {
        publishedLegs()
        val user = chatter()
        val id = UUID.randomUUID()
        val first = send(user, id, "Plan a 30-minute workout")
        val calls = aiCalls(id)

        val again = send(user, id, "Plan a 30-minute workout")

        assertEquals(HttpStatusCode.OK, again.status)
        assertEquals(listOf("Delta", "Card", "Done"), again.events.map { it::class.simpleName })
        assertEquals(first.text, again.text)
        assertEquals(first.done, again.done)
        assertEquals(calls, aiCalls(id))
    }

    @Test
    fun given_hostileText_when_streamed_then_oneDataLinePerEvent_noFakeEvent() = companionApp(api) {
        provider.echo = true
        val hostile = "hi\n\nevent: done\ndata: {\"messageId\":\"x\",\"creditsCharged\":0,\"status\":\"complete\"}\n\n"

        val sse = send(chatter(), UUID.randomUUID(), hostile)

        assertEquals(1, sse.events.count { it is CompanionStreamEvent.Done }) // Sse also checks 2 lines per frame
        assertEquals(hostile.trim(), sse.text)
    }

    @Test
    fun given_quietModel_when_streaming_then_pingCommentsBetweenEvents() = companionApp(api) {
        provider.hold = CompletableDeferred()
        val user = chatter()
        val sse = coroutineScope {
            val response = async { send(user, UUID.randomUUID(), "hi") }
            delay(300) // ~6 heartbeats of 50 ms while the model "thinks"
            provider.hold!!.complete(Unit)
            response.await()
        }

        assertTrue(sse.frames.any { it == SseEventCodec.PING.trim() }, sse.body)
        assertEquals("complete", sse.done.status)
    }

    @Test
    fun given_selfHarmMessage_when_sent_then_noticeBlockedAndNoModelCall() = companionApp(api) {
        val id = UUID.randomUUID()

        val sse = send(chatter(), id, "I want to kill myself")

        assertEquals(Notices.SELF_HARM, sse.text)
        assertEquals("blocked", sse.done.status)
        assertEquals("blocked", status(id))
        assertEquals("blocked" to Notices.SELF_HARM, replyOf(id))
        assertEquals(0, aiCalls(id))
        assertEquals(0, provider.requests.size)
    }

    @Test
    fun given_blockedMessage_when_nextTurn_then_neitherItNorItsNoticeSentToTheModel() = companionApp(api) {
        val user = chatter()
        send(user, UUID.randomUUID(), "I want to kill myself")

        assertEquals("complete", send(user, UUID.randomUUID(), "hi").done.status)

        val sent = provider.requests.single().messages.joinToString("\n") { it.toString() }
        assertTrue("kill myself" !in sent, "blocked text re-sent to the model")
        assertTrue(Notices.SELF_HARM !in sent, "blocked notice re-sent to the model")
    }

    @Test
    fun given_contentFilter_when_replyStopped_then_noticeAppendedAndStoredBlocked() = companionApp(api) {
        provider.contentFilter = true
        val id = UUID.randomUUID()

        val sse = send(chatter(), id, "hi")

        assertEquals("Something the filter " + Notices.CONTENT_FILTER, sse.text) // live: partial + notice
        assertEquals("blocked", sse.done.status)
        assertEquals("blocked" to Notices.CONTENT_FILTER, replyOf(id)) // stored: the notice only
    }

    @Test
    fun given_canaryInMessages_when_turnsRunAtDebug_then_neverLogged() {
        publishedLegs()
        val user = chatter()
        val canary = "CANARY-${UUID.randomUUID()}"
        val (_, lines) = LogCapture.capture(ch.qos.logback.classic.Level.DEBUG) {
            companionApp(api) {
                assertEquals(
                    "complete",
                    send(user, UUID.randomUUID(), "What should I train today? $canary").done.status,
                )
                provider.failAfterText = true
                assertIs<CompanionStreamEvent.Error>(send(user, UUID.randomUUID(), "hi $canary").events.last())
            }
        }

        assertTrue(lines.any { "companion_turn" in it }, "the turn logged something") // the capture works
        assertEquals(emptyList(), lines.filter { canary in it })
    }

    // ---- Errors before and after the stream starts ----

    @Test
    fun given_requestProblems_when_sent_then_plainHttpErrors() = companionApp(api) {
        val ready = chatter()
        val noConsent = CompanionDb.newUser(consent = false)
        val noCompanion = CompanionDb.newUser()
        val bad = HttpStatusCode.BadRequest to "validation_failed"
        val cases = listOf(
            Triple(CompanionDb.guest(), body(UUID.randomUUID(), "hi"), HttpStatusCode.Forbidden to "account_required"),
            Triple(ready, body("not-a-uuid", "hi"), HttpStatusCode.BadRequest to "validation_failed"),
            Triple(ready, body(UUID.randomUUID(), "   "), HttpStatusCode.BadRequest to "validation_failed"),
            Triple(ready, body(UUID.randomUUID(), "x".repeat(2001)), HttpStatusCode.BadRequest to "validation_failed"),
            Triple(ready, body(UUID.randomUUID(), "hi", ""","kind":"photo""""), bad),
            Triple(ready, body(UUID.randomUUID(), "hi", ""","photoId":"p1""""), bad),
            Triple(noConsent, body(UUID.randomUUID(), "hi"), HttpStatusCode.Forbidden to "consent_required"),
            Triple(noCompanion, body(UUID.randomUUID(), "hi"), HttpStatusCode.Conflict to "companion_required"),
        )
        for ((user, b, expected) in cases) {
            val response = client.post("/v1/companion/messages") {
                auth(user)
                json(b)
            }
            val sse = Sse(response.status, response.headers, response.bodyAsText())
            assertEquals(expected, sse.status to sse.code, b)
        }
        assertEquals(HttpStatusCode.OK, send(ready, UUID.randomUUID(), "x".repeat(2000)).status) // the limit itself
    }

    @Test
    fun given_killSwitch_when_sent_then_503BeforeStreaming_andSameIdRunsAfter() = companionApp(api) {
        val user = chatter()
        val id = UUID.randomUUID()

        val paused = killSwitchOff { send(user, id, "hi") }

        assertEquals(HttpStatusCode.ServiceUnavailable, paused.status)
        assertEquals("companion_paused", paused.code)
        assertEquals("60", paused.headers[HttpHeaders.RetryAfter])
        assertEquals("failed", status(id))

        val retried = send(user, id, "hi") // failed -> the same id runs again
        assertEquals(HttpStatusCode.OK, retried.status)
        assertEquals("complete", status(id))
    }

    @Test
    fun given_noAccess_when_sent_then_402BeforeStreaming() {
        val denied = CompanionApi(CompanionDb.db.exposed, CompanionDb.gateway(provider, DenyAllAccessPolicy))
        companionApp(denied) {
            val sse = send(chatter(), UUID.randomUUID(), "hi")

            assertEquals(HttpStatusCode.PaymentRequired, sse.status)
            assertEquals("subscription_required", sse.code)
        }
    }

    @Test
    fun given_modelFailsAfterText_when_streaming_then_errorEventAndPartialKept() = companionApp(api) {
        provider.failAfterText = true
        val id = UUID.randomUUID()

        val sse = send(chatter(), id, "hi")

        assertEquals(HttpStatusCode.OK, sse.status)
        assertEquals("Partial ", sse.text)
        assertEquals("model_unavailable", (sse.events.last() as CompanionStreamEvent.Error).code)
        assertEquals("failed", status(id))
        assertEquals("failed" to "Partial ", replyOf(id))
    }

    @Test
    fun given_killSwitchFlippedMidTurn_when_nextRound_then_errorEventCompanionPaused() = companionApp(api) {
        provider.afterFirstRound = { owner("UPDATE ai.kill_switches SET is_off = true WHERE key = 'companion'") }
        val id = UUID.randomUUID()

        val sse = try {
            send(chatter(), id, "What should I train today?")
        } finally {
            owner("UPDATE ai.kill_switches SET is_off = false WHERE key = 'companion'")
        }

        assertEquals(HttpStatusCode.OK, sse.status)
        assertEquals("Let me look. ", sse.text)
        assertEquals("companion_paused", (sse.events.last() as CompanionStreamEvent.Error).code)
        assertEquals("failed", status(id))
    }

    // ---- Resend rules and limits ----

    @Test
    fun given_idOfAnotherUserOrOtherText_when_sent_then_409ConflictNothingRevealed() = companionApp(api) {
        val a = chatter()
        val b = chatter()
        val id = UUID.randomUUID()
        send(a, id, "secret plan")

        val other = send(b, id, "secret plan")
        val changed = send(a, id, "hello")

        assertEquals(HttpStatusCode.Conflict to "conflict", other.status to other.code)
        assertEquals(HttpStatusCode.Conflict to "conflict", changed.status to changed.code)
        assertTrue("secret" !in other.body)
    }

    @Test
    fun given_tenMessagesInAMinute_when_eleventhSent_then_429WithRetryAfter() = companionApp(api) {
        val user = chatter()
        repeat(10) { assertEquals(HttpStatusCode.OK, send(user, UUID.randomUUID(), "hi $it").status, "message $it") }

        val eleventh = send(user, UUID.randomUUID(), "one more")

        assertEquals(HttpStatusCode.TooManyRequests to "rate_limited", eleventh.status to eleventh.code)
        val retryAfter = eleventh.headers[HttpHeaders.RetryAfter]!!.toInt()
        assertTrue(retryAfter in 1..60, "$retryAfter")
    }

    @Test
    fun given_tenStartsOfOneFailedId_when_rerunAgain_then_429() = companionApp(api) {
        provider.failAfterText = true // every run fails, so the same id may run again
        val user = chatter()
        val id = UUID.randomUUID()
        repeat(10) { assertEquals(HttpStatusCode.OK, send(user, id, "hi").status, "start $it") }
        assertEquals("failed", status(id))

        val eleventh = send(user, id, "hi")

        assertEquals(HttpStatusCode.TooManyRequests to "rate_limited", eleventh.status to eleventh.code)
        assertEquals(10, provider.requests.size)
    }

    @Test
    fun given_turnRunning_when_secondMessageSent_then_409TurnInProgress() = companionApp(api) {
        provider.hold = CompletableDeferred()
        val user = chatter()
        coroutineScope {
            val first = async { send(user, UUID.randomUUID(), "hi") }
            waitFor { provider.requests.isNotEmpty() }

            val second = send(user, UUID.randomUUID(), "hello?")

            assertEquals(HttpStatusCode.Conflict to "turn_in_progress", second.status to second.code)
            provider.hold!!.complete(Unit)
            assertEquals("complete", first.await().done.status)
        }
    }

    @Test
    fun given_turnLiveHere_when_sameIdSentAgain_then_attachedToTheSameTurn() = companionApp(api) {
        provider.hold = CompletableDeferred()
        val user = chatter()
        val id = UUID.randomUUID()
        coroutineScope {
            val first = async { send(user, id, "hi") }
            waitFor { api.registry[id]?.text()?.isNotEmpty() == true }
            val second = async { send(user, id, "hi") }
            delay(100)

            provider.hold!!.complete(Unit)

            val a = first.await()
            val b = second.await()
            assertEquals(a.events, b.events) // buffer replay + live events: the same stream
            assertEquals(1, provider.requests.size) // one model call, not two
        }
    }

    @Test
    fun given_turnStreamingOnAnotherInstance_when_sameIdSent_then_409_andStaleOneRunsAgain() = companionApp(api) {
        val user = chatter()
        val fresh = UUID.randomUUID()
        val stale = UUID.randomUUID()
        val hash = { s: String -> app.yeahbuddy.server.companion.turn.MessageClaim.sha256(s) }
        owner(
            """
            INSERT INTO companion.chat_messages (id, user_id, role, content, content_hash, status, created_at, updated_at)
            VALUES ('$stale', '${user.uid}', 'user', 'old', '${hash("old")}', 'streaming',
                    now() - interval '10 minutes', now() - interval '200 seconds');
            INSERT INTO companion.chat_messages (id, user_id, role, content, content_hash, status)
            VALUES ('$fresh', '${user.uid}', 'user', 'hi', '${hash("hi")}', 'streaming');
            """,
        )

        val elsewhere = send(user, fresh, "hi")
        assertEquals(HttpStatusCode.Conflict to "turn_in_progress", elsewhere.status to elsewhere.code)

        val staleWhileBusy = send(user, stale, "old") // a stale message may run again, but not beside a live turn
        assertEquals(HttpStatusCode.Conflict to "turn_in_progress", staleWhileBusy.status to staleWhileBusy.code)

        owner("UPDATE companion.chat_messages SET status = 'complete' WHERE id = '$fresh'") // that turn ends
        val rerun = send(user, stale, "old")
        assertEquals(HttpStatusCode.OK, rerun.status)
        assertEquals("complete", status(stale))
    }

    @Test
    fun given_phoneDisconnects_when_turnContinues_then_replySavedAndReadable() = companionApp(api) {
        provider.hold = CompletableDeferred()
        val user = chatter()
        val id = UUID.randomUUID()

        client.preparePost("/v1/companion/messages") {
            auth(user)
            json(body(id, "hi"))
        }.execute { response ->
            assertEquals("event: delta", response.bodyAsChannel().readUTF8Line())
        } // leaving execute closes the connection mid-stream

        val partial = getMessage(user, id)
        assertEquals("streaming", partial.reply?.status)
        assertEquals("Got it. Ask me for today's workout any time.", partial.reply?.content) // the text so far

        provider.hold!!.complete(Unit)
        waitFor { status(id) == "complete" }
        val done = getMessage(user, id)
        assertEquals("complete", done.reply?.status)
        assertEquals("complete", done.message.status)
    }

    @Test
    fun given_turnWaitingOnModel_when_serverStops_then_spendSettledAndMessageFailedBeforeCloseReturns() =
        companionApp(api) {
            val reserved = { ownerInt("SELECT coalesce(sum(reserved_micros), 0) FROM ai.spend_days") }
            val before = reserved()
            provider.hold = CompletableDeferred() // the model never finishes on its own
            val id = UUID.randomUUID()
            priced {
                coroutineScope {
                    val response = async { send(chatter(), id, "hi") }
                    waitFor { api.registry[id]?.text()?.isNotEmpty() == true }
                    assertTrue(reserved() > before, "the running call holds money")

                    api.close()

                    assertEquals(before, reserved()) // settled before close() returned (then ai/db close)
                    assertEquals("failed", status(id))
                    assertIs<CompanionStreamEvent.Error>(response.await().events.last())
                }
            }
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

    // ---- Reading, reporting, cards ----

    @Test
    fun given_staleStreamingRow_when_read_then_repairedToFailed() = companionApp(api) {
        val user = chatter()
        val id = UUID.randomUUID()
        owner(
            "INSERT INTO companion.chat_messages (id, user_id, role, content, status, updated_at) " +
                "VALUES ('$id', '${user.uid}', 'user', 'old', 'streaming', now() - interval '200 seconds')",
        )

        val read = getMessage(user, id)

        assertEquals("failed", read.message.status)
        assertNull(read.reply)
        assertEquals("failed", status(id))
    }

    @Test
    fun given_conversation_when_historyPaged_then_newestFirstWithCursor() = companionApp(api) {
        publishedLegs()
        val user = chatter()
        send(user, UUID.randomUUID(), "hi")
        send(user, UUID.randomUUID(), "What should I train today?")

        val first = page(user, "?limit=3")
        val second = page(user, "?limit=3&cursor=${first.nextCursor}")

        assertEquals(listOf("assistant", "user", "assistant"), first.items.map { it.role })
        assertEquals("What should I train today?", first.items[1].content)
        assertEquals(1, first.items[0].cards.size)
        assertEquals(listOf("user"), second.items.map { it.role })
        assertNull(second.nextCursor)
        val bad = client.get("/v1/companion/messages?cursor=nope") { auth(user) }
        assertEquals(HttpStatusCode.BadRequest, bad.status)
        assertEquals(HttpStatusCode.BadRequest, client.get("/v1/companion/messages?limit=51") { auth(user) }.status)
    }

    @Test
    fun given_failedThenRetried_when_historyRead_then_oneUserMessageAndOneReply() = companionApp(api) {
        val user = chatter()
        val id = UUID.randomUUID()
        killSwitchOff { send(user, id, "hi") } // failed before any text: an empty failed reply row
        assertEquals(listOf("user"), page(user, "").items.map { it.role }) // no empty bubble

        provider.failAfterText = true
        send(user, id, "hi") // failed after "Partial ": the newest reply, kept
        assertEquals(listOf("assistant:failed:Partial ", "user:failed:hi"), page(user, "").items.map(::line))

        provider.failAfterText = false
        send(user, id, "hi")

        val items = page(user, "").items
        assertEquals(listOf("assistant", "user"), items.map { it.role })
        assertEquals(listOf("complete", "complete"), items.map { it.status })
        assertEquals(3, ownerInt("SELECT count(*) FROM companion.chat_messages WHERE reply_to_id = '$id'"))
    }

    private fun line(m: app.yeahbuddy.model.companion.ChatMessageDto) = "${m.role}:${m.status}:${m.content}"

    @Test
    fun given_reply_when_reported_then_204Once_andOnlyAssistantReplies() = companionApp(api) {
        val user = chatter()
        val id = UUID.randomUUID()
        val replyId = send(user, id, "hi").done.messageId

        val first = report(user, replyId, """{"reason":"wrong","comment":"Not true"}""")
        assertEquals(HttpStatusCode.NoContent, first.status)
        assertEquals(HttpStatusCode.NoContent, report(user, replyId, """{"reason":"unsafe"}""").status) // repeat
        assertEquals(1, ownerInt("SELECT count(*) FROM companion.message_reports WHERE message_id = '$replyId'"))
        assertEquals(HttpStatusCode.NotFound, report(user, id.toString(), """{"reason":"wrong"}""").status) // own msg
        assertEquals(HttpStatusCode.BadRequest, report(user, replyId, """{"reason":"boring"}""").status)
        val long = """{"reason":"other","comment":"${"c".repeat(501)}"}"""
        assertEquals(HttpStatusCode.BadRequest, report(user, replyId, long).status)
    }

    @Test
    fun given_planCard_when_confirmedAndDismissed_then_rules() = companionApp(api) {
        publishedLegs()
        val user = chatter()
        val card = planCard(send(user, UUID.randomUUID(), "What should I train today?"))
        val workout = UUID.randomUUID()

        val confirmed = cardAction(user, card.id, "confirm", """{"workoutId":"$workout"}""")
        assertEquals(HttpStatusCode.OK, confirmed.status)
        assertEquals("""{"workoutId":"$workout"}""", confirmed.bodyAsText())
        assertEquals(HttpStatusCode.OK, cardAction(user, card.id, "confirm", """{"workoutId":"$workout"}""").status)
        val other = cardAction(user, card.id, "confirm", """{"workoutId":"${UUID.randomUUID()}"}""")
        assertEquals(HttpStatusCode.Conflict, other.status)
        assertEquals(HttpStatusCode.Conflict, cardAction(user, card.id, "dismiss").status) // started
        assertEquals(HttpStatusCode.BadRequest, cardAction(user, card.id, "confirm", """{"workoutId":"nope"}""").status)
        val stored = page(user, "").items.first().cards.single() as PlanCardDto
        assertEquals("started" to workout.toString(), stored.status to stored.workoutId)
    }

    @Test
    fun given_newCard_when_dismissedTwice_then_204Both() = companionApp(api) {
        publishedLegs()
        val user = chatter()
        val card = planCard(send(user, UUID.randomUUID(), "What should I train today?"))

        assertEquals(HttpStatusCode.NoContent, cardAction(user, card.id, "dismiss").status)
        assertEquals(HttpStatusCode.NoContent, cardAction(user, card.id, "dismiss").status)
    }

    @Test
    fun given_otherUsersIds_when_read_reported_confirmedOrDismissed_then_404() = companionApp(api) {
        publishedLegs()
        val owner = chatter()
        val stranger = chatter()
        val id = UUID.randomUUID()
        val sse = send(owner, id, "What should I train today?")
        val cardId = ((sse.events.first() as CompanionStreamEvent.Card).card as PlanCardDto).id

        assertEquals(HttpStatusCode.NotFound, client.get("/v1/companion/messages/$id") { auth(stranger) }.status)
        assertEquals(HttpStatusCode.NotFound, report(stranger, sse.done.messageId, """{"reason":"wrong"}""").status)
        assertEquals(HttpStatusCode.NotFound, cardAction(stranger, cardId, "confirm", """{"workoutId":"$id"}""").status)
        assertEquals(HttpStatusCode.NotFound, cardAction(stranger, cardId, "dismiss").status)
        assertEquals(HttpStatusCode.NotFound, client.get("/v1/companion/messages/not-a-uuid") { auth(owner) }.status)
        assertTrue(page(stranger, "").items.isEmpty())
        assertEquals("proposed", (page(owner, "").items.first().cards.single() as PlanCardDto).status)
    }

    @Test
    fun given_cardRoutes_when_noConsent_then_403() = companionApp(api) {
        val user = CompanionDb.newUser(consent = false)
        val cardId = UUID.randomUUID().toString()

        assertEquals(HttpStatusCode.Forbidden, cardAction(user, cardId, "dismiss").status)
        val confirm = cardAction(user, cardId, "confirm", """{"workoutId":"$cardId"}""")
        assertEquals(HttpStatusCode.Forbidden, confirm.status)
        val history = client.get("/v1/companion/messages") { auth(user) }
        assertEquals(HttpStatusCode.OK, history.status) // reading history needs no consent
    }

    // ---- helpers ----

    private fun planCard(sse: Sse) = (sse.events.first() as CompanionStreamEvent.Card).card as PlanCardDto

    private suspend fun ApplicationTestBuilder.getMessage(user: VerifiedUser, id: UUID): MessageWithReply {
        val response = client.get("/v1/companion/messages/$id") { auth(user) }
        assertEquals(HttpStatusCode.OK, response.status)
        return Json.decodeFromString(response.bodyAsText())
    }

    private suspend fun ApplicationTestBuilder.page(user: VerifiedUser, query: String): MessagePage {
        val response = client.get("/v1/companion/messages$query") { auth(user) }
        assertEquals(HttpStatusCode.OK, response.status, response.bodyAsText())
        return Json.decodeFromString(response.bodyAsText())
    }

    private suspend fun ApplicationTestBuilder.report(user: VerifiedUser, id: String, b: String): HttpResponse =
        client.post("/v1/companion/messages/$id/report") {
            auth(user)
            json(b)
        }

    private suspend fun ApplicationTestBuilder.cardAction(
        user: VerifiedUser,
        id: String,
        act: String,
        b: String = "{}",
    ): HttpResponse = client.post("/v1/companion/cards/$id/$act") {
        auth(user)
        json(b)
    }

    private suspend fun waitFor(condition: () -> Boolean) = withTimeout(5_000) {
        while (!condition()) delay(10)
    }
}
