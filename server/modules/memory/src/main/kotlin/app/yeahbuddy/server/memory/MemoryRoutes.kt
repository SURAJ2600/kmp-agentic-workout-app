// The /v1/memories routes (docs/plans/M11-interfaces.md §1): the Profile -> Memory viewer and the chat card's Undo.
// All behind authenticatedUser { } (App Check, ID token, the 60/min per-user rate limit) and acting only on the
// token's uid. Guests may use them too (Q12: onboarding injuries are memories). The consent is checked inside
// MemoryStore, so deletes work without it (Q13: "Delete all memory" is always available).
package app.yeahbuddy.server.memory

import app.yeahbuddy.model.memory.MemoryPatchRequest
import app.yeahbuddy.model.memory.MemoryUndoRequest
import app.yeahbuddy.server.core.auth.authenticatedUser
import app.yeahbuddy.server.core.auth.user
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.patch
import io.ktor.server.routing.post
import io.ktor.server.routing.route

fun Route.memoryRoutes(dependencies: Lazy<MemoryService>) {
    val service by dependencies
    authenticatedUser {
        route("/v1/memories") {
            get { call.respond(service.list(call.user.uid)) }
            delete {
                service.deleteAll(call.user.uid)
                call.respond(HttpStatusCode.NoContent)
            }
            route("/{id}") {
                patch {
                    val request = call.receive<MemoryPatchRequest>()
                    call.respond(service.edit(call.user.uid, call.memoryId(), request))
                }
                delete {
                    service.delete(call.user.uid, call.memoryId())
                    call.respond(HttpStatusCode.NoContent)
                }
                post("/undo") {
                    val request = call.receive<MemoryUndoRequest>()
                    call.respond(service.undo(call.user.uid, call.memoryId(), request))
                }
            }
        }
    }
}

/** The path's {id} as sent; MemoryService treats one that doesn't parse as not found. */
private fun ApplicationCall.memoryId(): String = parameters["id"].orEmpty()
