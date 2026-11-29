// A failure a route or service wants to send as the standard error body, thrown instead of returned, so deep code
// (services, repositories) doesn't need the call. StatusPages (Plugins.kt) turns it into
// {"error":{"code":..., "message":..., "requestId":...}} with [status]. [code] must be an OpenAPI `ErrorCode`.
// [headers] are added to the response (e.g. Retry-After), [details] goes into the body's optional `details`.
package app.yeahbuddy.server.core.http

import io.ktor.http.HttpStatusCode
import kotlinx.serialization.json.JsonObject

class ApiException(
    val status: HttpStatusCode,
    val code: String,
    override val message: String,
    val headers: Map<String, String> = emptyMap(),
    val details: JsonObject? = null,
) : RuntimeException(message) {

    companion object {
        fun badRequest(message: String) = ApiException(HttpStatusCode.BadRequest, "validation_failed", message)

        fun unauthenticated(message: String) = ApiException(HttpStatusCode.Unauthorized, "unauthenticated", message)

        fun forbidden(message: String) = ApiException(HttpStatusCode.Forbidden, "forbidden", message)

        fun notFound(message: String) = ApiException(HttpStatusCode.NotFound, "not_found", message)

        fun conflict(message: String) = ApiException(HttpStatusCode.Conflict, "conflict", message)
    }
}
