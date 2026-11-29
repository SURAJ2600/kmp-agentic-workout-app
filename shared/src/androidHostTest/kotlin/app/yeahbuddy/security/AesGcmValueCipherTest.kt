// The Android cipher with a software AES key: host tests have no Android Keystore, but the AES-GCM code path
// is the same one the app runs with the Keystore key.
package app.yeahbuddy.security

import com.russhwolf.settings.MapSettings
import kotlinx.coroutines.test.runTest
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull

class AesGcmValueCipherTest {

    private fun newKey(): SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    private val key = newKey()
    private val cipher = AesGcmValueCipher { key }

    @Test
    fun given_value_when_encryptedAndDecrypted_then_roundTrips() {
        val stored = cipher.encrypt("install_id", "0193-secret")

        assertFalse(stored.contains("0193-secret"))
        assertEquals("0193-secret", cipher.decrypt("install_id", stored))
    }

    @Test
    fun given_sameValueTwice_when_encrypted_then_ciphertextDiffers() {
        // A fresh random IV per write: equal secrets don't look equal on disk.
        assertNotEquals(cipher.encrypt("k", "v"), cipher.encrypt("k", "v"))
    }

    @Test
    fun given_otherKey_when_decrypt_then_null() {
        // Auto Backup restored the prefs on a new phone, whose Keystore has a different key.
        val stored = cipher.encrypt("k", "v")

        assertNull(AesGcmValueCipher { newKey() }.decrypt("k", stored))
    }

    @Test
    fun given_flippedByte_when_decrypt_then_null() {
        val bytes = Base64.decode(cipher.encrypt("k", "value"))
        bytes[bytes.size - 1] = (bytes[bytes.size - 1].toInt() xor 1).toByte()

        assertNull(cipher.decrypt("k", Base64.encode(bytes)))
    }

    @Test
    fun given_valueMovedToAnotherName_when_decrypt_then_null() {
        // The key name is authenticated data: copying one entry's ciphertext under another name doesn't work.
        val stored = cipher.encrypt(SecureKeys.user("token"), "v")

        assertNull(cipher.decrypt(SecureKeys.INSTALL_ID, stored))
    }

    @Test
    fun given_notBase64OrTooShort_when_decrypt_then_null() {
        assertNull(cipher.decrypt("k", "%%% not base64 %%%"))
        assertNull(cipher.decrypt("k", Base64.encode(ByteArray(5))))
    }

    @Test
    fun given_corruptStoredValue_when_secureStoreReads_then_null_andEntryDeleted() = runTest {
        val settings = MapSettings()
        val store = SettingsSecureStore(settings, cipher)
        store.write("k", "v")
        settings.putString("k", Base64.encode(ByteArray(40)))

        assertNull(store.read("k"))
        assertFalse(settings.hasKey("k"))
    }

    @Test
    fun given_secureStoreWithCipher_when_written_then_diskHoldsCiphertext_andReadsBack() = runTest {
        val settings = MapSettings()
        val store = SettingsSecureStore(settings, cipher)

        store.write(SecureKeys.INSTALL_ID, "install-1")

        assertNotEquals("install-1", settings.getStringOrNull(SecureKeys.INSTALL_ID))
        assertEquals("install-1", store.read(SecureKeys.INSTALL_ID))
    }
}
