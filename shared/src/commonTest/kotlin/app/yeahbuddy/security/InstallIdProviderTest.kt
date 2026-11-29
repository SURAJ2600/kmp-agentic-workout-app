package app.yeahbuddy.security

import com.russhwolf.settings.MapSettings
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

class InstallIdProviderTest {

    private val secureStore = SettingsSecureStore(MapSettings())

    @Test
    fun given_firstCall_when_installId_then_createdAndStoredInSecureStore() = runTest {
        val provider = InstallIdProvider(secureStore, newId = { "id-1" })

        assertEquals("id-1", provider.installId())
        assertEquals("id-1", secureStore.read(SecureKeys.INSTALL_ID))
    }

    @Test
    fun given_storedId_when_newProvider_then_sameIdComesBack() = runTest {
        InstallIdProvider(secureStore, newId = { "id-1" }).installId()

        assertEquals("id-1", InstallIdProvider(secureStore, newId = { "id-2" }).installId())
    }

    @Test
    fun given_concurrentCallers_when_installId_then_onlyOneIdIsCreated() = runTest {
        var made = 0
        val provider = InstallIdProvider(secureStore, newId = { "id-${++made}" })

        val ids = List(5) { async { provider.installId() } }.awaitAll()

        assertEquals(setOf("id-1"), ids.toSet())
        assertEquals(1, made)
    }

    @Test
    fun given_signOut_when_clearUserScoped_then_installIdSurvives() = runTest {
        val provider = InstallIdProvider(secureStore, newId = { "id-1" })
        provider.installId()

        secureStore.clearUserScoped()

        assertEquals("id-1", provider.installId())
    }

    @Test
    fun given_defaultGenerator_when_twoInstalls_then_randomUuids() = runTest {
        val a = InstallIdProvider(SettingsSecureStore(MapSettings())).installId()
        val b = InstallIdProvider(SettingsSecureStore(MapSettings())).installId()

        assertEquals(36, a.length)
        assertNotEquals(a, b)
    }
}
