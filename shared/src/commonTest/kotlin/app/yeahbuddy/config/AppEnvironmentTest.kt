// Decision (the owner, 2026-11-17): the server version is a debug aid, shown in dev and staging builds only.
package app.yeahbuddy.config

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AppEnvironmentTest {

    private fun env(name: EnvName) = AppEnvironment(name, "https://x.example.test/", sentryDsn = "", appVersion = "1")

    @Test
    fun given_devOrStaging_when_asked_then_showsServerVersion() {
        assertTrue(env(EnvName.DEV).showsServerVersion)
        assertTrue(env(EnvName.STAGING).showsServerVersion)
    }

    @Test
    fun given_prod_when_asked_then_hidesServerVersion() {
        assertFalse(env(EnvName.PROD).showsServerVersion)
    }

    @Test
    fun given_eachKey_when_fromKey_then_matchingEnvName() {
        EnvName.entries.forEach { assertEquals(it, EnvName.fromKey(it.key)) }
    }

    @Test
    fun given_unknownKey_when_fromKey_then_null() {
        listOf("", "Dev", "production", "qa").forEach { assertNull(EnvName.fromKey(it)) }
    }
}
