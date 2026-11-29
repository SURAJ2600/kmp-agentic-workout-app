// Authentication for the API: `Authorization: Bearer <Firebase ID token>` -> VerifiedUser (the principal).
// Ktor's Authentication plugin is like an OkHttp interceptor that runs before the route handler; we add a custom
// provider ("firebase") that hands the token to an IdTokenVerifier. Routes opt in with:
//
//   routing { authenticatedUser { get("/v1/me") { val uid = call.user.uid ... } } }
//
// which runs, in order: App Check (AppCheck.kt) -> ID token -> per-user rate limit -> the handler.
// Any token problem answers 401 `unauthenticated` with the standard error body. The token is never logged.
package app.yeahbuddy.server.core.auth

import app.yeahbuddy.server.core.http.ApiException
import app.yeahbuddy.server.core.http.respondError
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.auth.HttpAuthHeader
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.install
import io.ktor.server.auth.Authentication
import io.ktor.server.auth.AuthenticationContext
import io.ktor.server.auth.AuthenticationFailedCause
import io.ktor.server.auth.AuthenticationProvider
import io.ktor.server.auth.authenticate
import io.ktor.server.auth.parseAuthorizationHeader
import io.ktor.server.auth.principal
import io.ktor.server.plugins.ratelimit.rateLimit
import io.ktor.server.response.header
import io.ktor.server.routing.Route
import io.ktor.server.routing.RouteSelector
import io.ktor.server.routing.RouteSelectorEvaluation
import io.ktor.server.routing.RoutingResolveContext
import io.ktor.server.routing.application
import io.ktor.util.AttributeKey
import org.slf4j.LoggerFactory

const val FIREBASE_AUTH = "firebase"

/** What the API's auth is built from. Production: FirebaseAdmin.apiAuth(config); tests pass fakes. */
class ApiAuth(
    val idTokens: IdTokenVerifier,
    val appCheckMode: AppCheckMode,
    val appCheckTokens: AppCheckVerifier,
    val requestsPerMinute: Int = DEFAULT_REQUESTS_PER_MINUTE,
) {
    companion object {
        const val DEFAULT_REQUESTS_PER_MINUTE = 60
    }
}

private val ApiAuthKey = AttributeKey<ApiAuth>("ApiAuth")
private val log = LoggerFactory.getLogger("app.yeahbuddy.server.auth")

/** Installs Authentication (provider "firebase") and the per-user rate limit. Call once, after installPlugins. */
fun Application.installApiAuth(auth: ApiAuth) {
    attributes.put(ApiAuthKey, auth)
    install(Authentication) {
        register(FirebaseAuthProvider(auth.idTokens))
    }
    installUserRateLimit(auth.requestsPerMinute)
}

/** Routes in [build] need App Check (per mode), a valid ID token, and stay under the per-user rate limit. */
fun Route.authenticatedUser(build: Route.() -> Unit): Route {
    val auth = application.attributes[ApiAuthKey]
    val appChecked = createChild(TransparentSelector("app-check"))
    appChecked.install(AppCheck) {
        mode = auth.appCheckMode
        verifier = auth.appCheckTokens
    }
    appChecked.authenticate(FIREBASE_AUTH) {
        rateLimit(USER_RATE_LIMIT) { build() }
    }
    return appChecked
}

/** The verified caller. Only valid inside [authenticatedUser] routes. */
val ApplicationCall.user: VerifiedUser
    get() = principal<VerifiedUser>() ?: error("call.user used outside authenticatedUser { }")

/**
 * For sensitive calls (System Design: e.g. DELETE /v1/me): checks the caller's token again, this time asking
 * Firebase whether the user's sessions were revoked (a network call, so not done on every request).
 * Throws [ApiException] 401 `unauthenticated` when they were. Only inside [authenticatedUser] routes.
 */
suspend fun ApplicationCall.requireNotRevoked() {
    val verifier = application.attributes[ApiAuthKey].idTokens
    val token = bearerToken(this) ?: throw ApiException.unauthenticated("Missing Authorization header")
    try {
        verifier.verify(token, checkRevoked = true)
    } catch (e: InvalidIdTokenException) {
        log.info("id_token=revoked_or_invalid uid={} reason={}", user.uid, e.message)
        throw ApiException.unauthenticated("Session was revoked; sign in again")
    }
}

private fun bearerToken(call: ApplicationCall): String? {
    val header = runCatching { call.request.parseAuthorizationHeader() }.getOrNull()
    if (header !is HttpAuthHeader.Single || !header.authScheme.equals("Bearer", ignoreCase = true)) return null
    return header.blob.takeIf { it.isNotBlank() }
}

private class FirebaseAuthProvider(private val verifier: IdTokenVerifier) :
    AuthenticationProvider(object : Config(FIREBASE_AUTH) {}) {

    override suspend fun onAuthenticate(context: AuthenticationContext) {
        val token = bearerToken(context.call)
        if (token == null) {
            context.reject("Missing or malformed Authorization header (expected: Bearer <Firebase ID token>)")
            return
        }
        try {
            context.principal(verifier.verify(token))
        } catch (e: InvalidIdTokenException) {
            log.info("id_token=invalid reason={}", e.message)
            context.reject("Invalid or expired ID token")
        }
    }

    private fun AuthenticationContext.reject(message: String) {
        challenge(FIREBASE_AUTH, AuthenticationFailedCause.InvalidCredentials) { challenge, call ->
            call.response.header(HttpHeaders.WWWAuthenticate, "Bearer")
            call.respondError(HttpStatusCode.Unauthorized, "unauthenticated", message)
            challenge.complete()
        }
    }
}

/** A route node that matches everything and adds no path: only used to hang plugins on. */
private class TransparentSelector(private val name: String) : RouteSelector() {
    override suspend fun evaluate(context: RoutingResolveContext, segmentIndex: Int) =
        RouteSelectorEvaluation.Transparent

    override fun toString() = "($name)"
}
