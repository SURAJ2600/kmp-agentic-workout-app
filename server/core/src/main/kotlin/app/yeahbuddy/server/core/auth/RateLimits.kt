// Per-user rate limit (API Design: 60 requests a minute per user). Keyed by the verified UID, so it runs after
// authentication; one user's burst never slows anyone else. Over the limit, Ktor answers 429 with Retry-After
// (seconds) and our StatusPages gives it the `rate_limited` error body.
// The counters live in this server's memory: with several instances each has its own budget (M19 note).
// Public endpoints that run before anyone is signed in (the admin's POST /session) use the per-IP limit instead.
package app.yeahbuddy.server.core.auth

import io.ktor.server.application.Application
import io.ktor.server.application.install
import io.ktor.server.auth.principal
import io.ktor.server.plugins.origin
import io.ktor.server.plugins.ratelimit.RateLimit
import io.ktor.server.plugins.ratelimit.RateLimitName
import kotlin.time.Duration.Companion.minutes

val USER_RATE_LIMIT = RateLimitName("user")
val IP_RATE_LIMIT = RateLimitName("ip")

internal fun Application.installUserRateLimit(requestsPerMinute: Int) {
    require(requestsPerMinute > 0) { "rateLimit.perMinute must be positive" }
    install(RateLimit) {
        register(USER_RATE_LIMIT) {
            rateLimiter(limit = requestsPerMinute, refillPeriod = 1.minutes)
            // Always set on these routes (authenticate runs first); the fallback only keeps the key non-null.
            requestKey { call -> call.principal<VerifiedUser>()?.uid ?: "" }
        }
    }
}

/** [requestsPerMinute] per client IP on routes wrapped in `rateLimit(IP_RATE_LIMIT)`. Install once per service. */
fun Application.installIpRateLimit(requestsPerMinute: Int) {
    require(requestsPerMinute > 0) { "IP rate limit must be positive" }
    install(RateLimit) {
        register(IP_RATE_LIMIT) {
            rateLimiter(limit = requestsPerMinute, refillPeriod = 1.minutes)
            requestKey { call -> call.request.origin.remoteAddress }
        }
    }
}
