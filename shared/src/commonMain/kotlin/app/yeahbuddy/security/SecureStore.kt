// Where secrets live: Keychain on iOS, Keystore-encrypted prefs on Android (see SettingsSecureStore and the
// platform modules). Firebase keeps its own tokens in Keychain/Keystore; we keep the install ID here (and later
// the RevenueCat app user id).
package app.yeahbuddy.security

/**
 * Encrypted key-value storage for secrets. Use this, never [app.yeahbuddy.settings.AppSettings], for anything
 * that would let someone act as the user. Keys come from [SecureKeys].
 */
interface SecureStore {
    /** The value, or null if there is none or it can't be decrypted any more (it is deleted then). */
    suspend fun read(key: String): String?

    suspend fun write(key: String, value: String)

    suspend fun delete(key: String)

    /** Deletes every value that belongs to the signed-in user ([SecureKeys.user]); install-level values stay. */
    suspend fun clearUserScoped()

    /** Deletes everything, e.g. on the first run after a reinstall (the iOS Keychain survives an uninstall). */
    suspend fun clearAll()
}

/** Every key the app stores in [SecureStore]. */
object SecureKeys {
    /** Random ID of this install (not of the user): survives sign-out, gone after a reinstall. */
    const val INSTALL_ID = "install_id"

    /** M06: who owns the workouts on this phone (uid, provider, email). Kept on sign-out-less session ends (D3). */
    const val SYNC_OWNER = "sync_owner"

    /** Prefix of values that belong to the signed-in user; [SecureStore.clearUserScoped] removes them. */
    const val USER_PREFIX = "user."

    fun user(name: String): String = USER_PREFIX + name
}
