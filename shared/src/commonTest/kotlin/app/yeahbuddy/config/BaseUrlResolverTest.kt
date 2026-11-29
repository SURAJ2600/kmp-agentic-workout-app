// Which server does the app talk to? Remote Config first, then the last good URL cached on the phone, then the
// URL compiled into the app. Each source is only used if its URL is valid for the build's environment.
package app.yeahbuddy.config

import app.yeahbuddy.settings.AppSettings
import com.russhwolf.settings.MapSettings
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class BaseUrlResolverTest {

    private val settings = AppSettings(MapSettings())

    private class FakeRemoteConfig(private val url: String?) : RemoteConfigSource {
        override suspend fun apiBaseUrl(): String? = url
    }

    private fun resolver(remote: String?, env: EnvName = EnvName.STAGING) = BaseUrlResolver(
        environment = AppEnvironment(env, fallbackApiBaseUrl = FALLBACK, sentryDsn = "", appVersion = "1.0.0"),
        remoteConfig = FakeRemoteConfig(remote),
        settings = settings,
    )

    @Test
    fun given_validRemote_when_resolved_then_usesRemote_andCachesItForThisEnvironment() = runTest {
        val url = resolver(remote = REMOTE).baseUrl()

        assertEquals(REMOTE, url)
        assertEquals(REMOTE, settings.cachedApiBaseUrl("staging"))
        assertEquals(null, settings.cachedApiBaseUrl("prod"))
    }

    @Test
    fun given_validRemote_andValidCache_when_resolved_then_remoteWins() = runTest {
        settings.saveApiBaseUrl("staging", CACHED)

        assertEquals(REMOTE, resolver(remote = REMOTE).baseUrl())
    }

    @Test
    fun given_invalidRemote_andValidCache_when_resolved_then_usesCache() = runTest {
        settings.saveApiBaseUrl("staging", CACHED)

        assertEquals(CACHED, resolver(remote = "not a url").baseUrl())
    }

    @Test
    fun given_noRemote_andValidCache_when_resolved_then_usesCache() = runTest {
        settings.saveApiBaseUrl("staging", CACHED)

        assertEquals(CACHED, resolver(remote = null).baseUrl())
    }

    @Test
    fun given_invalidRemote_andInvalidCache_when_resolved_then_usesFallback() = runTest {
        settings.saveApiBaseUrl("staging", "ftp://files.example.test/")

        assertEquals(FALLBACK, resolver(remote = "javascript:alert(1)").baseUrl())
    }

    @Test
    fun given_noRemote_andNoCache_when_resolved_then_usesFallback() = runTest {
        assertEquals(FALLBACK, resolver(remote = null).baseUrl())
    }

    @Test
    fun given_cacheOnlyForAnotherEnvironment_when_resolved_then_usesFallback() = runTest {
        settings.saveApiBaseUrl("dev", CACHED)

        assertEquals(FALLBACK, resolver(remote = null).baseUrl())
    }

    @Test
    fun given_httpRemote_outsideDev_when_resolved_then_rejected() = runTest {
        assertEquals(FALLBACK, resolver(remote = "http://api.example.test/", env = EnvName.STAGING).baseUrl())
        assertEquals(FALLBACK, resolver(remote = "http://api.example.test/", env = EnvName.PROD).baseUrl())
    }

    @Test
    fun given_httpCache_outsideDev_when_resolved_then_rejected() = runTest {
        settings.saveApiBaseUrl("prod", "http://api.example.test/")

        assertEquals(FALLBACK, resolver(remote = null, env = EnvName.PROD).baseUrl())
    }

    @Test
    fun given_httpRemote_inDev_when_resolved_then_allowed() = runTest {
        assertEquals("http://10.0.2.2:8080/", resolver(remote = "http://10.0.2.2:8080/", env = EnvName.DEV).baseUrl())
    }

    @Test
    fun given_urlWithoutTrailingSlash_when_resolved_then_slashAdded_soRelativePathsKeepTheBasePath() = runTest {
        assertEquals("https://api.example.test/api/", resolver(remote = "https://api.example.test/api").baseUrl())
    }

    @Test
    fun given_httpsUrlWithoutHost_when_resolved_then_rejected() = runTest {
        assertEquals(FALLBACK, resolver(remote = "https:///v1").baseUrl())
    }

    @Test
    fun given_hostWithSpaces_when_resolved_then_rejected() = runTest {
        assertEquals(FALLBACK, resolver(remote = "https://api example.test/").baseUrl())
    }

    private companion object {
        const val FALLBACK = "https://fallback.example.test/"
        const val REMOTE = "https://remote.example.test/"
        const val CACHED = "https://cached.example.test/"
    }
}
