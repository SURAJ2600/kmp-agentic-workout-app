// BuildInfo reads build-info.properties (written by the generateBuildInfo Gradle task) from the classpath.
package app.yeahbuddy.server.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class BuildInfoTest {

    @Test
    fun load_readsVersionAndSha() {
        val info = BuildInfo.load("version=1.2.3\ngitSha=abc1234\n".byteInputStream())

        assertEquals("1.2.3", info.version)
        assertEquals("abc1234", info.gitSha)
        assertEquals("1.2.3+abc1234", info.full)
    }

    @Test
    fun load_missingFile_fallsBackToUnknownDev() {
        assertEquals("0.0.0+dev", BuildInfo.load(null).full)
    }

    @Test
    fun load_blankValues_fallBack() {
        assertEquals("0.0.0+dev", BuildInfo.load("version=\ngitSha=  \n".byteInputStream()).full)
    }

    @Test
    fun current_comesFromTheGeneratedResource() {
        // Gradle writes server.version from gradle.properties plus the sha from -Pserver.gitSha (or "dev").
        val full = BuildInfo.current.full
        assertTrue(Regex("""\d+\.\d+\.\d+\+([0-9a-f]{7,}|dev)""").matches(full), "unexpected build info: $full")
        assertTrue(full != "0.0.0+dev", "build-info.properties was not on the classpath")
    }
}
