// The real IdTokenVerifier: Firebase Admin SDK `verifyIdToken` checks the signature (Google's public keys),
// expiry, audience (= our project id) and issuer. With FIREBASE_AUTH_EMULATOR_HOST set it accepts the emulator's
// UNSIGNED tokens instead, which is why FirebaseConfig refuses that outside demo- projects.
package app.yeahbuddy.server.core.auth

import com.google.firebase.auth.AuthErrorCode
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant

class FirebaseIdTokenVerifier(private val auth: FirebaseAuth) : IdTokenVerifier {

    // verifyIdToken blocks (it may fetch the public keys; checkRevoked calls Firebase), so run it on the IO pool.
    override suspend fun verify(idToken: String, checkRevoked: Boolean): VerifiedUser = withContext(Dispatchers.IO) {
        val token = try {
            auth.verifyIdToken(idToken, checkRevoked)
        } catch (e: IllegalArgumentException) { // empty or null token
            throw InvalidIdTokenException("ID token is empty", e)
        } catch (e: FirebaseAuthException) {
            // Only problems with the caller's token are a 401; anything else (key fetch, network) is ours: rethrow.
            if (e.authErrorCode !in callerErrors) throw e
            throw InvalidIdTokenException("ID token rejected: ${e.authErrorCode}", e)
        }
        VerifiedUser(
            uid = token.uid,
            provider = AuthProviders.fromClaims(token.claims),
            email = token.email,
            emailVerified = token.isEmailVerified,
            signInProvider = (token.claims["firebase"] as? Map<*, *>)?.get("sign_in_provider") as? String,
            authTime = (token.claims["auth_time"] as? Number)?.let { Instant.ofEpochSecond(it.toLong()) },
        )
    }

    private companion object {
        val callerErrors = setOf(
            AuthErrorCode.INVALID_ID_TOKEN,
            AuthErrorCode.EXPIRED_ID_TOKEN,
            AuthErrorCode.REVOKED_ID_TOKEN,
            AuthErrorCode.USER_DISABLED,
            AuthErrorCode.USER_NOT_FOUND,
            AuthErrorCode.TENANT_ID_MISMATCH,
        )
    }
}
