// Android SecureStore: values are AES-256-GCM encrypted with a key that lives in the Android Keystore (it never
// leaves the secure hardware and can't be backed up), then stored as Base64 in a private SharedPreferences file.
// That file is excluded from Auto Backup (androidApp res/xml/backup_rules + data_extraction_rules); if it comes
// back anyway, decryption fails and SettingsSecureStore deletes the value instead of crashing.
package app.yeahbuddy.security

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.russhwolf.settings.SharedPreferencesSettings
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.ProviderException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlin.io.encoding.Base64

/** Name of the private prefs file; the backup rules in androidApp exclude exactly this file. */
internal const val SECURE_PREFS_FILE = "yeahbuddy_secure"

internal fun keystoreSecureStore(context: Context): SecureStore = SettingsSecureStore(
    settings = SharedPreferencesSettings(context.getSharedPreferences(SECURE_PREFS_FILE, Context.MODE_PRIVATE)),
    cipher = AesGcmValueCipher(key = AndroidKeystoreKey::getOrCreate),
)

/**
 * AES/GCM: encrypts and authenticates, so a changed byte fails decryption instead of returning garbage.
 * Stored form: Base64(iv ‖ ciphertext+tag). The key name is the associated data, binding a value to its key.
 * The key is injected so host tests can use a software key (Robolectric has no Keystore).
 */
internal class AesGcmValueCipher(private val key: () -> SecretKey) : ValueCipher {

    override fun encrypt(name: String, plain: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key()) // the provider picks a fresh random IV every time
        cipher.updateAAD(name.encodeToByteArray())
        return Base64.encode(cipher.iv + cipher.doFinal(plain.encodeToByteArray()))
    }

    override fun decrypt(name: String, stored: String): String? = try {
        val bytes = Base64.decode(stored)
        if (bytes.size <= IV_BYTES) return null
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(TAG_BITS, bytes, 0, IV_BYTES))
        cipher.updateAAD(name.encodeToByteArray())
        cipher.doFinal(bytes, IV_BYTES, bytes.size - IV_BYTES).decodeToString()
    } catch (ignored: GeneralSecurityException) {
        null // wrong key (restored from backup), tampered bytes, or a key the Keystore invalidated
    } catch (ignored: IllegalArgumentException) {
        null // not Base64
    } catch (ignored: ProviderException) {
        null // some Keystore implementations throw this instead of a GeneralSecurityException
    }

    private companion object {
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_BYTES = 12
        const val TAG_BITS = 128
    }
}

/** The one AES key in the Android Keystore, created on first use. */
private object AndroidKeystoreKey {
    private const val PROVIDER = "AndroidKeyStore"
    private const val ALIAS = "app.yeahbuddy.secure"
    private const val KEY_BITS = 256

    @Synchronized
    fun getOrCreate(): SecretKey {
        val keyStore = KeyStore.getInstance(PROVIDER).apply { load(null) }
        (keyStore.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val spec = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(KEY_BITS)
            .build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER).run {
            init(spec)
            generateKey()
        }
    }
}
