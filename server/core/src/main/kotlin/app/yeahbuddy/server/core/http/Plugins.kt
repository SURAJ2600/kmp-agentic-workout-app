// Cross-cutting Ktor plugins every service installs: JSON, request ids (X-Request-Id), request logging,
// security (Security.kt), and one JSON error shape for every failure:
// {"error":{"code":"not_found","message":"...","requestId":"..."}}  (OpenAPI schema `Error`).
package app.yeahbuddy.server.core.http

import app.yeahbuddy.server.core.HttpConfig
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.install
import io.ktor.server.plugins.BadRequestException
import io.ktor.server.plugins.CannotTransformContentToTypeException
import io.ktor.server.plugins.PayloadTooLargeException
import io.ktor.server.plugins.UnsupportedMediaTypeException
import io.ktor.server.plugins.callid.CallId
import io.ktor.server.plugins.callid.callId
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.plugins.statuspages.StatusPages
import io.ktor.server.request.httpMethod
import io.ktor.server.request.path
import io.ktor.server.response.header
import io.ktor.server.response.respondText
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import java.util.UUID

// A client-sent request id is reused only if it is short and plain. Anything else (newlines, quotes, spaces)
// could forge or break log lines, so it is replaced by a generated id.
private val SAFE_REQUEST_ID = Regex("[A-Za-z0-9._-]{1,64}")

fun Application.installPlugins(http: HttpConfig = HttpConfig(), page: PageSecurity = PageSecurity()) {
    install(ContentNegotiation) { json() }

    install(CallId) {
        retrieveFromHeader(HttpHeaders.XRequestId) // reuse the client's id if it sent a safe one...
        generate { UUID.randomUUID().toString() } // ...otherwise make one
        verify { SAFE_REQUEST_ID.matches(it) }
        replyToHeader(HttpHeaders.XRequestId) // and always echo it back
    }

    installRequestLogging()
    installSecurity(http, page)

    install(StatusPages) {
        // Ktor answers some errors itself with an empty body (no route, wrong method, wrong Content-Type/Accept,
        // CORS refusal). Give those the standard shape too; an error a route already sent with a body stays as is.
        errorStatuses.forEach { errorStatus ->
            status(errorStatus) { status ->
                if (content is OutgoingContent.NoContent || content.contentLength == 0L) {
                    call.respondError(status, contractCode(status), defaultMessage(call, status))
                }
            }
        }
        exception<UnsupportedMediaTypeException> { call, _ -> call.respondUnsupportedMediaType() }
        exception<CannotTransformContentToTypeException> { call, _ -> call.respondUnsupportedMediaType() }
        exception<PayloadTooLargeException> { call, _ ->
            call.respondError(HttpStatusCode.PayloadTooLarge, "payload_too_large", "Request body is too large")
        }
        exception<BadRequestException> { call, cause ->
            call.respondError(HttpStatusCode.BadRequest, "validation_failed", cause.message ?: "Bad request")
        }
        exception<ApiException> { call, cause ->
            cause.headers.forEach { (name, value) -> call.response.header(name, value) }
            call.respondError(cause.status, cause.code, cause.message, cause.details)
        }
        exception<Throwable> { call, cause ->
            call.application.environment.log.error("Unhandled error", cause)
            call.respondError(HttpStatusCode.InternalServerError, "internal", "Something went wrong")
        }
    }
}

private val errorStatuses = HttpStatusCode.allStatusCodes.filter { it.value >= HttpStatusCode.BadRequest.value }

// Codes come only from the OpenAPI `ErrorCode` enum (docs/6-openapi.yaml), so the apps always know them;
// the HTTP status keeps the detail (405, 406, 415 are all "the request itself is wrong": validation_failed).
private fun contractCode(status: HttpStatusCode): String = when (status) {
    HttpStatusCode.Unauthorized -> "unauthenticated"
    HttpStatusCode.Forbidden -> "forbidden"
    HttpStatusCode.NotFound -> "not_found"
    HttpStatusCode.Conflict -> "conflict"
    HttpStatusCode.PayloadTooLarge -> "payload_too_large"
    HttpStatusCode.TooManyRequests -> "rate_limited"
    else -> if (status.value >= HttpStatusCode.InternalServerError.value) "internal" else "validation_failed"
}

private fun defaultMessage(call: ApplicationCall, status: HttpStatusCode): String = when (status) {
    // Path only: the query string can hold tokens and must not be echoed back or logged.
    HttpStatusCode.NotFound -> "No route for ${call.request.path()}"

    HttpStatusCode.MethodNotAllowed -> "${call.request.httpMethod.value} is not allowed on ${call.request.path()}"

    else -> status.description
}

private suspend fun ApplicationCall.respondUnsupportedMediaType() =
    respondError(HttpStatusCode.UnsupportedMediaType, "validation_failed", "Unsupported Content-Type")

// Encoded here rather than via ContentNegotiation: an error is always JSON, even when the client's Accept
// header asks for something else (otherwise a 406 would come back empty).
suspend fun ApplicationCall.respondError(
    status: HttpStatusCode,
    code: String,
    message: String,
    details: JsonObject? = null,
) = respondText(
    Json.encodeToString(ErrorResponse(ErrorResponse.Body(code, message, callId ?: "unknown", details))),
    ContentType.Application.Json,
    status,
)
