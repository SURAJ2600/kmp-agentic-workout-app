// The worker's job endpoints. Mounted ONLY when WorkerWiring allows them (APP_ENV=local until the M19 OIDC check),
// and even then only for callers on this machine (loopback): anything else gets 404, as if they didn't exist.
//   POST /jobs/memory/nightly                         -> 202 {"enqueued": n}   (Cloud Scheduler at 03:00 UTC in M19)
//   POST /tasks/memory/consolidate {"userId": "…"}    -> 200 {"outcome": "ok", "ops": 2}   (one user, now)
package app.yeahbuddy.server.worker.tasks

import app.yeahbuddy.server.core.http.ApiException
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.plugins.origin
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.post
import kotlinx.serialization.Serializable
import java.net.InetAddress

@Serializable
data class ConsolidateRequest(val userId: String)

@Serializable
data class ConsolidateResponse(val outcome: String, val ops: Int)

@Serializable
data class NightlyResponse(val enqueued: Int)

fun Route.taskRoutes(memory: MemoryTasks, queue: TaskQueue) {
    post("/jobs/memory/nightly") {
        call.requireLoopback()
        call.respond(HttpStatusCode.Accepted, NightlyResponse(memory.startNightly(queue)))
    }
    post("/tasks/memory/consolidate") {
        call.requireLoopback()
        val userId = call.receive<ConsolidateRequest>().userId.trim()
        if (userId.isEmpty() || userId.length > USER_ID_MAX) throw ApiException.badRequest("userId is required")
        val result = memory.consolidate(userId)
        call.respond(ConsolidateResponse(result.outcome.wire, result.ops))
    }
}

private const val USER_ID_MAX = 128

/** 404 unless the caller is on this machine (the endpoints have no other caller check until M19). */
internal fun ApplicationCall.requireLoopback() {
    val host = request.origin.remoteAddress
    val loopback =
        host == "localhost" || runCatching { InetAddress.getByName(host).isLoopbackAddress }.getOrDefault(false)
    if (!loopback) throw ApiException.notFound("Not found")
}
