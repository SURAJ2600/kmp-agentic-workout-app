// The one JSON error shape for every failure (OpenAPI schema `Error`):
// {"error":{"code":"not_found","message":"...","requestId":"..."}}, plus optional `details` (e.g. resetsAt for
// credits_exhausted); a null `details` is left out of the JSON.
package app.yeahbuddy.server.core.http

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

@Serializable
data class ErrorResponse(val error: Body) {
    @Serializable
    data class Body(val code: String, val message: String, val requestId: String, val details: JsonObject? = null)
}
