// Crash and error reporting behind one interface, so shared code never imports Sentry directly and tests
// (or builds without a DSN) use a no-op. Sentry's KMP SDK reports from Android and iOS with one API.
package app.yeahbuddy.crash

import app.yeahbuddy.config.AppEnvironment
import io.sentry.kotlin.multiplatform.Sentry

interface CrashReporter {
    /** Call once at app start, after Koin is up. */
    fun start()

    /** A handled error worth knowing about (e.g. a response we couldn't read). Never put personal data in it. */
    fun record(throwable: Throwable)
}

object NoopCrashReporter : CrashReporter {
    override fun start() = Unit

    override fun record(throwable: Throwable) = Unit
}

class SentryCrashReporter internal constructor(private val environment: AppEnvironment, private val sdk: SentrySdk) :
    CrashReporter {

    constructor(environment: AppEnvironment) : this(environment, KmpSentrySdk)

    private var started = false

    override fun start() {
        if (started || environment.sentryDsn.isBlank()) return // blank DSN = reporting off, Sentry never starts
        sdk.init(dsn = environment.sentryDsn, environment = environment.name.key, release = environment.appVersion)
        started = true
    }

    override fun record(throwable: Throwable) {
        if (started) sdk.capture(throwable)
    }
}

/** The two Sentry calls we use, behind a seam so tests can check them without sending anything. */
internal interface SentrySdk {
    fun init(dsn: String, environment: String, release: String)

    fun capture(throwable: Throwable)
}

internal object KmpSentrySdk : SentrySdk {
    override fun init(dsn: String, environment: String, release: String) = Sentry.init { options ->
        options.dsn = dsn
        options.environment = environment
        options.release = release
    }

    override fun capture(throwable: Throwable) {
        Sentry.captureException(throwable)
    }
}
