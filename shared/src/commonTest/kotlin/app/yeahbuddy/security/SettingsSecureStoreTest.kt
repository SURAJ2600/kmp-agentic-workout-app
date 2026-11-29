// SettingsSecureStore over MapSettings (in memory). The platform ciphers/Keychain are tested in their own
// source sets; here we check the behaviour every platform shares.
package app.yeahbuddy.security

import com.russhwolf.settings.MapSettings
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

class SettingsSecureStoreTest {

    private val settings = MapSettings()
    private val store = SettingsSecureStore(settings)

    @Test
    fun given_written_when_read_then_sameValue() = runTest {
        store.write("k", "secret")

        assertEquals("secret", store.read("k"))
    }

    @Test
    fun given_nothing_when_read_then_null() = runTest {
        assertNull(store.read("missing"))
    }

    @Test
    fun given_deleted_when_read_then_null() = runTest {
        store.write("k", "secret")

        store.delete("k")

        assertNull(store.read("k"))
    }

    @Test
    fun given_userAndInstallValues_when_clearUserScoped_then_onlyUserValuesGo() = runTest {
        store.write(SecureKeys.INSTALL_ID, "install-1")
        store.write(SecureKeys.user("revenuecat_id"), "rc-1")

        store.clearUserScoped()

        assertEquals("install-1", store.read(SecureKeys.INSTALL_ID))
        assertNull(store.read(SecureKeys.user("revenuecat_id")))
    }

    @Test
    fun given_values_when_clearAll_then_everythingGoes() = runTest {
        store.write(SecureKeys.INSTALL_ID, "install-1")
        store.write(SecureKeys.user("x"), "y")

        store.clearAll()

        assertNull(store.read(SecureKeys.INSTALL_ID))
        assertNull(store.read(SecureKeys.user("x")))
    }

    @Test
    fun given_cipher_when_written_then_onlyCiphertextIsStored_andReadDecrypts() = runTest {
        val store = SettingsSecureStore(settings, ReversingCipher)

        store.write("k", "abc")

        assertEquals("cba", settings.getStringOrNull("k"))
        assertEquals("abc", store.read("k"))
    }

    @Test
    fun given_undecryptableValue_when_read_then_null_andValueIsDeleted() = runTest {
        // e.g. Android restored the prefs from a backup but not the Keystore key.
        settings.putString("k", "garbage")
        val store = SettingsSecureStore(settings, FailingCipher)

        assertNull(store.read("k"))
        assertFalse(settings.hasKey("k"))
    }

    private object ReversingCipher : ValueCipher {
        override fun encrypt(name: String, plain: String) = plain.reversed()

        override fun decrypt(name: String, stored: String) = stored.reversed()
    }

    private object FailingCipher : ValueCipher {
        override fun encrypt(name: String, plain: String) = plain

        override fun decrypt(name: String, stored: String): String? = null
    }
}
