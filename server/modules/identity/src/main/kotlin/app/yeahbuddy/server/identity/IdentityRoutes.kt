// The /v1/me* routes (OpenAPI tag Account). Every route is behind authenticatedUser { } (App Check, ID token,
// per-user rate limit) and acts only on the token's uid. Bodies are the shared DTOs (model/account), so the server
// and the apps can't drift; responses are checked against the generated OpenAPI models in IdentityApiIT.
package app.yeahbuddy.server.identity

import app.yeahbuddy.model.account.ConsentListResponse
import app.yeahbuddy.model.account.DataRequestDto
import app.yeahbuddy.model.account.DataRequestListResponse
import app.yeahbuddy.server.core.auth.authenticatedUser
import app.yeahbuddy.server.core.auth.requireNotRevoked
import app.yeahbuddy.server.core.auth.user
import app.yeahbuddy.server.core.http.StoredResponse
import app.yeahbuddy.server.core.http.idempotent
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.request.receive
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondOutputStream
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.patch
import io.ktor.server.routing.post
import io.ktor.server.routing.put
import io.ktor.server.routing.route
import kotlinx.serialization.json.Json
import java.util.zip.GZIPInputStream

const val PLATFORM_HEADER = "X-Platform"

fun Route.identityRoutes(dependencies: Lazy<IdentityApi>) {
    val identity by dependencies
    authenticatedUser {
        route("/v1/me") {
            post {
                val me = identity.service.upsertMe(call.user, call.receive())
                call.respond(if (me.created) HttpStatusCode.Created else HttpStatusCode.OK, me)
            }
            get { call.respond(identity.service.getMe(call.user)) }
            patch { call.respond(identity.service.updateMe(call.user, call.receive())) }
            patch("/profile") { call.respond(identity.service.updateProfile(call.user, call.receive())) }
            delete {
                // Idempotency-Key: a retried DELETE replays the stored 202 instead of running twice.
                call.idempotent(identity.idempotency, route = "DELETE /v1/me", requestBody = "") {
                    call.requireNotRevoked() // sensitive call: a revoked session can't delete
                    val request = identity.service.requestDeletion(call.user)
                    StoredResponse(
                        HttpStatusCode.Accepted,
                        Json.encodeToJsonElement(DataRequestDto.serializer(), request),
                    )
                }
            }

            post("/export") {
                // Idempotency-Key: a retried POST replays the stored 202 (an open export is returned anyway).
                call.idempotent(identity.idempotency, route = "POST /v1/me/export", requestBody = "") {
                    call.requireNotRevoked()
                    val request = identity.service.privacy.requestExport(call.user)
                    StoredResponse(
                        HttpStatusCode.Accepted,
                        Json.encodeToJsonElement(DataRequestDto.serializer(), request),
                    )
                }
            }
            get("/data-requests") {
                call.respond(DataRequestListResponse(identity.service.privacy.dataRequests(call.user)))
            }
            get("/data-requests/{id}/file") {
                call.requireNotRevoked() // the file holds everything about the user
                val file = identity.service.privacy.exportFile(call.user, call.parameters["id"])
                call.response.header(HttpHeaders.ContentDisposition, "attachment; filename=\"${file.fileName}\"")
                call.respondOutputStream(ContentType.Application.Json) {
                    GZIPInputStream(file.gzipBody.inputStream()).use { it.copyTo(this) }
                }
            }

            post("/devices") { call.respond(identity.service.registerDevice(call.user, call.receive())) }
            delete("/devices/{deviceId}") {
                identity.service.removeDevice(call.user, call.parameters["deviceId"])
                call.respond(HttpStatusCode.NoContent)
            }

            get("/consents") { call.respond(ConsentListResponse(identity.service.consents(call.user))) }
            put("/consents") {
                val items = identity.service.recordConsents(
                    call.user,
                    call.receive(),
                    call.request.headers[PLATFORM_HEADER],
                )
                call.respond(ConsentListResponse(items))
            }
        }
    }
}
