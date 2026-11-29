// Picks the API base URL for every request:  Remote Config  →  last good URL cached on the phone  →  compiled URL.
// Like an OkHttp interceptor that rewrites the host, but decided before the request is built.
package app.yeahbuddy.config

import app.yeahbuddy.settings.AppSettings

/** Gives ApiClient the base URL (ending in "/") to use for the next request. */
fun interface BaseUrlProvider {
    suspend fun baseUrl(): String
}

/** Firebase Remote Config's `api_base_url` (wired in a later milestone). Returns null when unset or unavailable. */
interface RemoteConfigSource {
    suspend fun apiBaseUrl(): String?
}

/** M01 has no Firebase project yet, so there is no remote value. */
object NoRemoteConfig : RemoteConfigSource {
    override suspend fun apiBaseUrl(): String? = null
}

class BaseUrlResolver(
    private val environment: AppEnvironment,
    private val remoteConfig: RemoteConfigSource,
    private val settings: AppSettings,
) : BaseUrlProvider {

    override suspend fun baseUrl(): String {
        val envKey = environment.name.key
        val remote = remoteConfig.apiBaseUrl()?.let(::validated)
        if (remote != null) {
            settings.saveApiBaseUrl(envKey, remote) // remember it for the next offline start
            return remote
        }
        return settings.cachedApiBaseUrl(envKey)?.let(::validated) ?: withTrailingSlash(environment.fallbackApiBaseUrl)
    }

    /**
     * The URL with a trailing slash, or null if it must not be used: anything but https with a host, except plain
     * http in dev builds (local server, Android emulator's 10.0.2.2). A bad remote value can't downgrade prod to http.
     */
    private fun validated(raw: String): String? {
        val url = raw.trim()
        val scheme = url.substringBefore("://", missingDelimiterValue = "").lowercase()
        val host = url.substringAfter("://").takeWhile { it !in "/?#" } // "https:///v1" has no host
        val allowedScheme = scheme == "https" || (scheme == "http" && environment.name == EnvName.DEV)
        return if (allowedScheme && host.isNotBlank() && host.none(Char::isWhitespace)) {
            withTrailingSlash(url)
        } else {
            null
        }
    }

    // ApiClient appends relative paths ("v1/config"); without the slash, "https://h/api" + path would lose "api".
    private fun withTrailingSlash(url: String) = if (url.endsWith("/")) url else "$url/"
}
