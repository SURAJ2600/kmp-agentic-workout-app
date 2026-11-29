// Signs a user out everywhere: revokes their Firebase refresh tokens, so no device can get a new ID token.
// Tokens already issued stay valid until they expire (at most 1 hour) unless a call checks revocation
// (requireNotRevoked). Used by DELETE /v1/me, after the database change is committed.
package app.yeahbuddy.server.core.auth

import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

fun interface SessionRevoker {
    suspend fun revokeSessions(uid: String)
}

class FirebaseSessionRevoker(private val auth: FirebaseAuth) : SessionRevoker {
    // A blocking call to Firebase (or the emulator): run it on the IO pool.
    override suspend fun revokeSessions(uid: String) {
        withContext(Dispatchers.IO) { auth.revokeRefreshTokens(uid) }
    }
}
