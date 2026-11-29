// Sentry starts only when a DSN is configured; local dev and tests (blank DSN) never send anything.
package app.yeahbuddy.server.core

import io.ktor.server.config.HoconConfigLoader
import io.sentry.Sentry
import io.sentry.SentryOptions
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class ObservabilityTest {

    @Test
    fun blankDsn_doesNotStartSentry() {
        var started = 0

        assertFalse(Observability.initSentry(dsn = "  ", environment = "test") { started++ })
        assertFalse(Observability.initSentry(dsn = null, environment = "test") { started++ })

        assertEquals(0, started)
        assertFalse(Sentry.isEnabled())
    }

    @Test
    fun dsn_startsSentry_withReleaseEnvironmentAndNoPii() {
        val dsn = "https://publickey@o0.ingest.sentry.io/0"
        var configure: Sentry.OptionsConfiguration<SentryOptions>? = null

        assertTrue(Observability.initSentry(dsn = dsn, environment = "staging") { configure = it })

        val options = SentryOptions()
        assertNotNull(configure).configure(options)
        assertEquals(dsn, options.dsn)
        assertEquals("staging", options.environment)
        assertEquals(BuildInfo.current.full, options.release)
        assertFalse(options.isSendDefaultPii)
    }

    @Test
    fun referenceConf_givesEveryServiceSentryDefaults() {
        // reference.conf (in core) sits under every service's application.conf; core itself has none.
        val config = assertNotNull(HoconConfigLoader().load("reference.conf"))

        assertEquals("", config.property("sentry.dsn").getString())
        assertEquals("local", config.property("sentry.environment").getString())
    }
}
