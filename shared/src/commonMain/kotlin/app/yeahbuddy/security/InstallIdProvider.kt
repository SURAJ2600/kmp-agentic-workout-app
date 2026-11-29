// The install ID: a random UUID made once per install and kept in SecureStore. The server stores only its
// SHA-256 hash (POST /v1/me/devices). It identifies the phone, not the person, so it survives sign-out.
package app.yeahbuddy.security

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.uuid.Uuid

class InstallIdProvider(
    private val secureStore: SecureStore,
    // Random (v4), not time-ordered (v7): the ID shouldn't reveal when the app was installed.
    private val newId: () -> String = { Uuid.random().toString() },
) {
    private val lock = Mutex() // two callers at start-up must not create two different IDs

    suspend fun installId(): String = lock.withLock {
        secureStore.read(SecureKeys.INSTALL_ID) ?: newId().also { secureStore.write(SecureKeys.INSTALL_ID, it) }
    }
}
