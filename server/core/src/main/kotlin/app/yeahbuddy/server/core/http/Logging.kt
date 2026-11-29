// Request logging: one line per request, written as JSON by logback.xml (LogstashEncoder) with the fields
// requestId, method, path, status and latencyMs. No bodies, no headers (so no Authorization), and the
// path only — never the query string, which can carry tokens (e.g. /email/unsubscribe?token=...).
package app.yeahbuddy.server.core.http

import io.ktor.server.application.Application
import io.ktor.server.application.install
import io.ktor.server.plugins.callid.callIdMdc
import io.ktor.server.plugins.calllogging.CallLogging
import io.ktor.server.plugins.calllogging.processingTimeMillis
import io.ktor.server.request.httpMethod
import io.ktor.server.request.path
import org.slf4j.LoggerFactory
import org.slf4j.event.Level

/** Logger name of the per-request lines (handy to filter on in Cloud Logging). */
const val REQUEST_LOGGER_NAME = "app.yeahbuddy.server.requests"

/** Needs CallId installed first (for the requestId field). */
internal fun Application.installRequestLogging() {
    install(CallLogging) {
        logger = LoggerFactory.getLogger(REQUEST_LOGGER_NAME)
        level = Level.INFO
        disableDefaultColors()
        // MDC = per-request key/values that every log line of this request carries (requestId too).
        callIdMdc("requestId")
        mdc("method") { it.request.httpMethod.value }
        mdc("path") { it.request.path() }
        // Status and latency only exist once the response is out. Returning null before that makes CallLogging
        // read them again when it writes the request line.
        mdc("status") { it.response.status()?.value?.toString() }
        mdc("latencyMs") { call -> call.response.status()?.let { call.processingTimeMillis().toString() } }
        format { call -> "${call.request.httpMethod.value} ${call.request.path()} ${call.response.status()?.value}" }
    }
}
