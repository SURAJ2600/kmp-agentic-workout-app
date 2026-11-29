// A pretend sync API on MockEngine: records every push and pull, answers a push with "all applied" unless a test says
// otherwise, and serves queued pull pages (an empty last page when the queue is empty). Requests arrive on MockEngine's
// thread, so the queues are concurrent.
package app.yeahbuddy.sync

import app.yeahbuddy.auth.TokenProvider
import app.yeahbuddy.model.sync.PersonalRecordDto
import app.yeahbuddy.model.sync.PullResult
import app.yeahbuddy.model.sync.PushRequest
import app.yeahbuddy.model.sync.PushResult
import app.yeahbuddy.model.sync.UserExerciseSettingDto
import app.yeahbuddy.model.sync.WorkoutDto
import app.yeahbuddy.model.sync.WorkoutExerciseDto
import app.yeahbuddy.model.sync.WorkoutSetDto
import app.yeahbuddy.network.ApiClient
import app.yeahbuddy.testing.RequestLog
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.io.IOException
import kotlinx.serialization.json.Json
import java.util.concurrent.ConcurrentLinkedDeque

class FakeSyncServer {

    sealed interface Reply {
        data class Status(val status: HttpStatusCode, val code: String = "x", val retryAfter: String? = null) : Reply

        data object Offline : Reply

        /** Waits for [release], then answers as usual. */
        data class Hold(val release: CompletableDeferred<Unit>) : Reply

        data class Page(val page: PullResult) : Reply
    }

    /** "push" or "pull <since>", in arrival order. */
    val requests = RequestLog<String>()
    val pushes = RequestLog<PushRequest>()
    val pullLimits = RequestLog<Int>()

    /** Queued answers to pulls; an empty queue answers "nothing new" at the same cursor. */
    val pulls = ConcurrentLinkedDeque<Reply>()

    /** A special answer to this push (null = the normal one from [answer]). */
    @Volatile var pushReply: (PushRequest) -> Reply? = { null }

    /** Runs when a push arrives, before it is answered: "the user edited something while the push was in flight". */
    @Volatile var onPush: (PushRequest) -> Unit = {}

    /** Runs when a pull for `since` arrives, before it is answered. */
    @Volatile var onPull: (since: Long) -> Unit = {}

    @Volatile var answer: (PushRequest) -> PushResult = {
        PushResult(it.changes.map { c -> c.changeId }, listOf(), listOf())
    }

    private val json = Json

    val engine = MockEngine { request ->
        if (request.url.encodedPath.endsWith("/push")) {
            val push = json.decodeFromString<PushRequest>(request.body.toByteArray().decodeToString())
            requests += "push"
            pushes += push
            onPush(push)
            reply(pushReply(push)) { json.encodeToString(PushResult.serializer(), answer(push)) }
        } else {
            val since = checkNotNull(request.url.parameters["since"]).toLong()
            requests += "pull $since"
            onPull(since)
            pullLimits += checkNotNull(request.url.parameters["limit"]).toInt()
            reply(pulls.pollFirst()) { json.encodeToString(PullResult.serializer(), page(cursor = since)) }
        }
    }

    fun api() = ApiClient(engine, baseUrl = { "http://test/" }, tokens = TokenProvider { "t1" })

    private suspend fun MockRequestHandleScope.reply(reply: Reply?, ok: () -> String): HttpResponseData = when (reply) {
        null -> respond(ok(), HttpStatusCode.OK, JSON)

        is Reply.Page -> respond(json.encodeToString(PullResult.serializer(), reply.page), HttpStatusCode.OK, JSON)

        is Reply.Hold -> reply.release.await().let { respond(ok(), HttpStatusCode.OK, JSON) }

        Reply.Offline -> throw IOException("connection refused")

        is Reply.Status -> respond(
            """{"error":{"code":"${reply.code}","message":"m","requestId":"r1"}}""",
            reply.status,
            headersOf(
                *listOfNotNull(
                    HttpHeaders.ContentType to listOf("application/json"),
                    reply.retryAfter?.let { HttpHeaders.RetryAfter to listOf(it) },
                ).toTypedArray(),
            ),
        )
    }

    companion object {
        private val JSON = headersOf(HttpHeaders.ContentType, "application/json")

        fun page(
            cursor: Long,
            hasMore: Boolean = false,
            fullResyncRequired: Boolean = false,
            workouts: List<WorkoutDto> = listOf(),
            exercises: List<WorkoutExerciseDto> = listOf(),
            sets: List<WorkoutSetDto> = listOf(),
            records: List<PersonalRecordDto> = listOf(),
            settings: List<UserExerciseSettingDto> = listOf(),
        ) = PullResult(cursor, hasMore, fullResyncRequired, workouts, exercises, sets, records, settings)
    }
}
