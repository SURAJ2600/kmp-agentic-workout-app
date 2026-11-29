// Error reporting with Sentry. Starts only when a DSN is configured (SENTRY_DSN); local dev and tests run
// with a blank DSN, so nothing is ever sent from them. Once started, ERROR log lines also go to Sentry
// (the SentryAppender in logback.xml).
package app.yeahbuddy.server.core

import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationStopped
import io.sentry.Sentry
import io.sentry.SentryOptions

object Observability {

    /**
     * Starts Sentry if [dsn] is set and returns true; a null/blank DSN does nothing and returns false.
     * [start] is the real Sentry start-up; tests pass a fake to check the options without sending anything.
     */
    fun initSentry(
        dsn: String?,
        environment: String?,
        start: (Sentry.OptionsConfiguration<SentryOptions>) -> Unit = { Sentry.init(it) },
    ): Boolean {
        if (dsn.isNullOrBlank()) return false
        start { options ->
            options.dsn = dsn
            options.environment = environment
            options.release = BuildInfo.current.full
            options.isSendDefaultPii = false // never attach IPs, cookies or user data automatically
        }
        return true
    }
}

/** Reads `sentry.dsn` / `sentry.environment` (defaults in core's reference.conf) and starts Sentry if a DSN is set. */
fun Application.installObservability() {
    val config = environment.config
    val started = Observability.initSentry(
        dsn = config.propertyOrNull("sentry.dsn")?.getString(),
        environment = config.propertyOrNull("sentry.environment")?.getString(),
    )
    if (started) monitor.subscribe(ApplicationStopped) { Sentry.close() }
}
