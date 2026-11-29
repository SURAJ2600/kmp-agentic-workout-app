// One result type for every API call, so callers handle success and each kind of failure explicitly
// (like a sealed Result in Android). UI code branches on AppError's type and `code`, never on `message`.
package app.yeahbuddy.network

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

sealed interface ApiResult<out T> {
    data class Ok<T>(val value: T) : ApiResult<T>

    data class Failure(val error: AppError) : ApiResult<Nothing>
}

sealed interface AppError {
    /** The server answered with an error status. [code] comes from the error body ("unknown" if it had none). */
    data class Api(
        val code: String,
        val message: String,
        val requestId: String?,
        val httpStatus: Int,
        /** A 429's `Retry-After` in seconds (null when absent or not a number). */
        val retryAfterSeconds: Long? = null,
    ) : AppError {
        val isUnauthenticated: Boolean get() = code == UNAUTHENTICATED

        /** M17: the account is in its 30-day deletion grace period; the phone shows Welcome with the notice. */
        val isAccountDeleting: Boolean get() = httpStatus == HTTP_UNAUTHORIZED && code == ACCOUNT_DELETING

        companion object {
            const val UNKNOWN_CODE = "unknown"

            /** Missing, expired or revoked token (API design: 401). The app shows "sign in again". */
            const val UNAUTHENTICATED = "unauthenticated"

            /** 401 on every /v1/me* call of an account being deleted (M17). The message has no date. */
            const val ACCOUNT_DELETING = "account_deleting"

            /** A health write without a current health_ai consent (PATCH /v1/me/profile, 403): nothing was stored. */
            const val CONSENT_REQUIRED = "consent_required"

            /** The body broke a rule (400); retrying the same body never helps. */
            const val VALIDATION_FAILED = "validation_failed"

            const val HTTP_UNAUTHORIZED = 401
            const val HTTP_FORBIDDEN = 403
            const val HTTP_BAD_REQUEST = 400

            /** The status a route this server doesn't have answers (e.g. an older server). */
            const val HTTP_NOT_FOUND = 404

            /** An authenticated call with nobody signed in: answered locally, nothing is sent. */
            fun notSignedIn() = Api(UNAUTHENTICATED, "Not signed in", requestId = null, httpStatus = 401)
        }
    }

    /** No answer at all: no network, DNS failure, connection refused or timed out. */
    data object Offline : AppError

    /** We got an answer we can't read (e.g. HTML from a Wi-Fi login page), or a bug. Report it, show generic text. */
    data class Unexpected(val cause: Throwable) : AppError
}

/** The server's error code; null when it succeeded, had no answer, or answered something unreadable. */
fun ApiResult<*>.apiCode(): String? = ((this as? ApiResult.Failure)?.error as? AppError.Api)?.code

/** The API's error shape: `{"error":{"code","message","requestId","details"}}` (docs/6-openapi.yaml `Error`). */
@Serializable
internal data class ApiErrorEnvelope(val error: ApiErrorBody)

@Serializable
internal data class ApiErrorBody(
    val code: String,
    val message: String,
    val requestId: String? = null,
    val details: JsonObject? = null,
)
