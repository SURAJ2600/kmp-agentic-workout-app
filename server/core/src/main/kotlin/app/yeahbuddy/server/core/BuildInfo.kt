// Which build of the server is running: `version` from gradle.properties (server.version) and the short git sha,
// written to build-info.properties by the `generateBuildInfo` Gradle task in server/core/build.gradle.kts.
package app.yeahbuddy.server.core

import java.io.InputStream
import java.util.Properties

data class BuildInfo(val version: String, val gitSha: String) {
    /** "0.1.0+abc1234" (SemVer build metadata): what /healthz and the X-Server-Version header report. */
    val full: String = "$version+$gitSha"

    companion object {
        private const val RESOURCE = "/build-info.properties"
        private const val UNKNOWN_VERSION = "0.0.0"
        private const val UNKNOWN_SHA = "dev"

        /** The running server's build info, read once from the classpath. */
        val current: BuildInfo by lazy { load(BuildInfo::class.java.getResourceAsStream(RESOURCE)) }

        /** Parses build-info.properties; a missing file or blank value falls back to "0.0.0" / "dev". */
        fun load(stream: InputStream?): BuildInfo {
            val properties = Properties()
            stream?.use { properties.load(it) }
            return BuildInfo(
                version = properties.getProperty("version")?.trim().orEmpty().ifEmpty { UNKNOWN_VERSION },
                gitSha = properties.getProperty("gitSha")?.trim().orEmpty().ifEmpty { UNKNOWN_SHA },
            )
        }
    }
}
