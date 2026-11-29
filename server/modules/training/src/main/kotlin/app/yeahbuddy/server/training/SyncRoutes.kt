// POST /v1/sync/push and GET /v1/sync/pull (OpenAPI tag Sync). Behind authenticatedUser { } (App Check, ID token,
// per-user rate limit); both act only on the token's uid. Bodies are the shared sync DTOs (model/sync).
package app.yeahbuddy.server.training

import app.yeahbuddy.model.sync.PushRequest
import app.yeahbuddy.server.core.auth.authenticatedUser
import app.yeahbuddy.server.core.auth.user
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.route

/** [dependencies] is built on the first request: module() mounts routes before the database is connected. */
fun Route.syncRoutes(dependencies: Lazy<SyncService>) {
    val sync by dependencies
    authenticatedUser {
        route("/v1/sync") {
            post("/push") { call.respond(sync.push(call.user, call.receive<PushRequest>())) }
            get("/pull") {
                val params = call.request.queryParameters
                call.respond(sync.pull(call.user, params["since"], params["limit"]))
            }
        }
    }
}
