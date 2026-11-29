// One SecureStore for every platform, on top of a multiplatform-settings `Settings`:
//   iOS     KeychainSettings (the Keychain itself encrypts)       + PlainValueCipher
//   Android SharedPreferences in a private file                   + AES-GCM with a key in the Android Keystore
//   JVM     MapSettings (in memory; tests and the server only)    + PlainValueCipher
// The platform modules (di/PlatformModule.*.kt) pick the pair.
package app.yeahbuddy.security

import com.russhwolf.settings.Settings
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Turns a value into what is stored on disk and back. */
interface ValueCipher {
    /** [name] is the key the value is stored under; ciphers bind the value to it so values can't be swapped. */
    fun encrypt(name: String, plain: String): String

    /** The plain value, or null if [stored] can't be decrypted (corrupt, tampered, or the key is gone). */
    fun decrypt(name: String, stored: String): String?
}

/** For storage that is already encrypted (Keychain) or doesn't need to be (in-memory tests). */
object PlainValueCipher : ValueCipher {
    override fun encrypt(name: String, plain: String): String = plain

    override fun decrypt(name: String, stored: String): String = stored
}

class SettingsSecureStore(private val settings: Settings, private val cipher: ValueCipher = PlainValueCipher) :
    SecureStore {

    // Settings calls are blocking and not atomic across calls; one lock keeps read-delete and clears consistent.
    private val lock = Mutex()

    override suspend fun read(key: String): String? = lock.withLock {
        val stored = settings.getStringOrNull(key) ?: return@withLock null
        cipher.decrypt(key, stored) ?: null.also {
            // e.g. Android Auto Backup restored the prefs but not the Keystore key: forget the value, don't crash.
            settings.remove(key)
        }
    }

    override suspend fun write(key: String, value: String) = lock.withLock {
        settings.putString(key, cipher.encrypt(key, value))
    }

    override suspend fun delete(key: String) = lock.withLock { settings.remove(key) }

    override suspend fun clearUserScoped() = lock.withLock {
        settings.keys.filter { it.startsWith(SecureKeys.USER_PREFIX) }.forEach(settings::remove)
    }

    override suspend fun clearAll() = lock.withLock { settings.clear() }
}
