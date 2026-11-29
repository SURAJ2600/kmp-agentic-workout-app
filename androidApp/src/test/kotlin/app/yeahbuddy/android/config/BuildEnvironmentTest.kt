// The flavor name compiled into BuildConfig decides which AppEnvironment the shared code gets.
package app.yeahbuddy.android.config

import app.yeahbuddy.config.AppEnvironment
import app.yeahbuddy.config.EnvName
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class BuildEnvironmentTest {

    private fun env(flavor: String) =
        buildEnvironment(flavor, apiBaseUrl = "https://api.example.test/", sentryDsn = "", versionName = "0.1.0")

    @Test
    fun given_eachFlavor_when_built_then_matchingEnvName() {
        assertEquals(EnvName.DEV, env("dev").name)
        assertEquals(EnvName.STAGING, env("staging").name)
        assertEquals(EnvName.PROD, env("prod").name)
    }

    @Test
    fun given_buildValues_when_built_then_passedThrough() {
        val env = buildEnvironment("staging", "https://api.example.test/", sentryDsn = "dsn", versionName = "1.2.3")

        assertEquals(AppEnvironment(EnvName.STAGING, "https://api.example.test/", "dsn", "1.2.3"), env)
    }

    @Test
    fun given_unknownFlavor_when_built_then_failsLoudly() {
        assertFailsWith<IllegalStateException> { env("qa") }
    }
}
