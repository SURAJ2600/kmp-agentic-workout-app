// SentryCrashReporter with a fake SDK: we check WHEN Sentry is started, without sending anything anywhere.
package app.yeahbuddy.crash

import app.yeahbuddy.config.AppEnvironment
import app.yeahbuddy.config.EnvName
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SentryCrashReporterTest {

    private class FakeSentrySdk : SentrySdk {
        val inits = mutableListOf<Triple<String, String, String>>()
        val captured = mutableListOf<Throwable>()

        override fun init(dsn: String, environment: String, release: String) {
            inits += Triple(dsn, environment, release)
        }

        override fun capture(throwable: Throwable) {
            captured += throwable
        }
    }

    private val sdk = FakeSentrySdk()

    private fun reporter(dsn: String) = SentryCrashReporter(
        AppEnvironment(EnvName.STAGING, "https://x.example.test/", sentryDsn = dsn, appVersion = "0.1.0"),
        sdk,
    )

    @Test
    fun given_blankDsn_when_started_then_sentryIsNotInitialised_andNothingIsSent() {
        val reporter = reporter(dsn = "  ")

        reporter.start()
        reporter.record(IllegalStateException("boom"))

        assertTrue(sdk.inits.isEmpty())
        assertTrue(sdk.captured.isEmpty())
    }

    @Test
    fun given_dsn_when_started_then_initialisedOnceWithEnvironmentAndRelease() {
        val reporter = reporter(dsn = DSN)

        reporter.start()
        reporter.start()

        assertEquals(listOf(Triple(DSN, "staging", "0.1.0")), sdk.inits)
    }

    @Test
    fun given_started_when_record_then_exceptionIsCaptured() {
        val reporter = reporter(dsn = DSN).apply { start() }
        val error = IllegalStateException("boom")

        reporter.record(error)

        assertEquals(listOf<Throwable>(error), sdk.captured)
    }

    @Test
    fun given_notStarted_when_record_then_nothingIsSent() {
        reporter(dsn = DSN).record(IllegalStateException("boom"))

        assertTrue(sdk.captured.isEmpty())
    }

    private companion object {
        const val DSN = "https://public@o0.ingest.example.test/1"
    }
}
