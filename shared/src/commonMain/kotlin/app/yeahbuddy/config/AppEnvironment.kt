// Which build this is (dev / staging / prod) and the values compiled into it. Each app builds one at startup
// (Android from BuildConfig, iOS from Info.plist) and passes it to `sharedModules(env)`.
package app.yeahbuddy.config

enum class EnvName(val key: String) {
    DEV("dev"),
    STAGING("staging"),
    PROD("prod"),
    ;

    companion object {
        /** The env whose [key] matches exactly, or null. Each app decides what an unknown key means. */
        fun fromKey(key: String): EnvName? = entries.firstOrNull { it.key == key }
    }
}

data class AppEnvironment(
    val name: EnvName,
    /** API URL compiled into the app: used when Remote Config and the cache have nothing valid. */
    val fallbackApiBaseUrl: String,
    /** Sentry DSN; blank = crash reporting off (local builds, CI). */
    val sentryDsn: String,
    val appVersion: String,
) {
    /** The server version is a debug aid: dev and staging builds show it, prod never does. */
    val showsServerVersion: Boolean get() = name != EnvName.PROD
}
