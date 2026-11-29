// Security plugins for every service: response headers, CORS allow-list and the request body limit.
// Like OkHttp interceptors, but on the server: they run on every call before the route handler.
package app.yeahbuddy.server.core.http

import app.yeahbuddy.server.core.BuildInfo
import app.yeahbuddy.server.core.HttpConfig
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.server.application.Application
import io.ktor.server.application.createApplicationPlugin
import io.ktor.server.application.install
import io.ktor.server.plugins.bodylimit.RequestBodyLimit
import io.ktor.server.plugins.cors.routing.CORS
import io.ktor.server.request.path
import io.ktor.server.response.header

/** Which build answered: "<version>+<git sha>". On every response; the JSON contract stays unchanged. */
const val SERVER_VERSION_HEADER = "X-Server-Version"

private const val CORS_MAX_AGE_SECONDS = 600L

/** JSON APIs never render HTML, so lock everything down. The default for every service. */
const val API_CONTENT_SECURITY_POLICY = "default-src 'none'; frame-ancestors 'none'"

/** No Referer at all: the default for every service. */
const val API_REFERRER_POLICY = "no-referrer"

/**
 * The page-level headers a service may change: the admin panel renders HTML (its own CSP), and its CSRF check needs
 * the browser's Origin header, which "no-referrer" turns into "null" on same-origin POSTs (Fetch spec).
 */
data class PageSecurity(
    val contentSecurityPolicy: String = API_CONTENT_SECURITY_POLICY,
    val referrerPolicy: String = API_REFERRER_POLICY,
    /** A different CSP for a few exact paths (e.g. a sign-in page that must load a provider's script). */
    val cspByPath: Map<String, String> = emptyMap(),
)

private class SecurityHeadersConfig {
    var page: PageSecurity = PageSecurity()
}

// There is no `Server` header at all (we don't install Ktor's DefaultHeaders, which would add "Server: Ktor/...").
private val SecurityHeaders = createApplicationPlugin("SecurityHeaders", ::SecurityHeadersConfig) {
    val page = pluginConfig.page
    val headers = mapOf(
        "X-Content-Type-Options" to "nosniff",
        "Referrer-Policy" to page.referrerPolicy,
        "X-Frame-Options" to "DENY",
        "Strict-Transport-Security" to "max-age=31536000; includeSubDomains",
    )
    onCall { call ->
        headers.forEach { (name, value) -> call.response.header(name, value) }
        val csp = page.cspByPath[call.request.path()] ?: page.contentSecurityPolicy
        call.response.header("Content-Security-Policy", csp)
        call.response.header(SERVER_VERSION_HEADER, BuildInfo.current.full)
    }
}

internal fun Application.installSecurity(http: HttpConfig, page: PageSecurity = PageSecurity()) {
    install(SecurityHeaders) { this.page = page }

    // Bodies over the limit throw PayloadTooLargeException -> 413 in StatusPages (Plugins.kt).
    install(RequestBodyLimit) { bodyLimit { http.maxBodyBytes } }

    // No origins configured = no CORS at all (browsers then can't call us cross-origin). Never a wildcard.
    if (http.corsAllowedOrigins.isNotEmpty()) {
        val allowed = http.corsAllowedOrigins.toSet()
        install(CORS) {
            allowOrigins { it in allowed }
            allowMethod(HttpMethod.Put)
            allowMethod(HttpMethod.Patch)
            allowMethod(HttpMethod.Delete)
            allowNonSimpleContentTypes = true // application/json
            allowHeader(HttpHeaders.Authorization)
            allowHeader(HttpHeaders.XRequestId)
            allowHeader("Idempotency-Key")
            exposeHeader(HttpHeaders.XRequestId)
            exposeHeader(SERVER_VERSION_HEADER)
            allowCredentials = false
            maxAgeInSeconds = CORS_MAX_AGE_SECONDS
        }
    }
}
