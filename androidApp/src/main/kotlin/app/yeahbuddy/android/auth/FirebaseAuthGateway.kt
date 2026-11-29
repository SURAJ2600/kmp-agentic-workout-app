// The shared AuthGateway on the Firebase Android SDK. The SDK keeps the user and the tokens itself (encrypted on
// the device) and refreshes the ID token; this class only translates calls and results for the shared code.
package app.yeahbuddy.android.auth

import app.yeahbuddy.auth.AuthGateway
import app.yeahbuddy.auth.AuthOutcome
import app.yeahbuddy.auth.AuthUser
import app.yeahbuddy.auth.IdpCredential
import app.yeahbuddy.auth.IdpProvider
import com.google.firebase.FirebaseNetworkException
import com.google.firebase.auth.AuthCredential
import com.google.firebase.auth.AuthResult
import com.google.firebase.auth.EmailAuthProvider
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthInvalidUserException
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.auth.OAuthProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.tasks.await
import java.io.IOException

internal class FirebaseAuthGateway(private val auth: FirebaseAuth) : AuthGateway {

    override suspend fun currentUser(): AuthUser? = auth.currentUser?.toAuthUser()

    override suspend fun idToken(forceRefresh: Boolean): String? {
        val user = auth.currentUser ?: return null
        return try {
            user.getIdToken(forceRefresh).await().token
        } catch (e: FirebaseNetworkException) {
            throw IOException("No connection to refresh the ID token", e) // TokenProvider's contract: offline
        } catch (ignored: FirebaseAuthInvalidUserException) {
            null // disabled, deleted or signed out everywhere: no token, so the session asks to sign in again (as iOS)
        }
    }

    override suspend fun signInAnonymously(): AuthOutcome = outcome { auth.signInAnonymously().await() }

    override suspend fun linkWithEmail(email: String, password: String): AuthOutcome = outcome {
        currentUserOrThrow().linkWithCredential(EmailAuthProvider.getCredential(email, password)).await()
    }

    override suspend fun signInWithEmail(email: String, password: String): AuthOutcome =
        outcome { auth.signInWithEmailAndPassword(email, password).await() }

    override suspend fun linkWithIdp(credential: IdpCredential): AuthOutcome = outcome(credential.provider) {
        currentUserOrThrow().linkWithCredential(credential.toFirebase()).await()
    }

    override suspend fun signInWithIdp(credential: IdpCredential): AuthOutcome =
        outcome(credential.provider) { auth.signInWithCredential(credential.toFirebase()).await() }

    override suspend fun signOut() = auth.signOut()

    private fun currentUserOrThrow(): FirebaseUser = auth.currentUser ?: error("No user")

    /** Runs one Firebase call; [idp] tells the error mapping whether this was a Google/Apple attempt. */
    @Suppress("TooGenericExceptionCaught") // every SDK failure becomes an AuthOutcome; cancellation is rethrown
    private suspend fun outcome(idp: IdpProvider? = null, call: suspend () -> AuthResult): AuthOutcome = try {
        call().user?.let { AuthOutcome.Success(it.toAuthUser()) } ?: AuthOutcome.Failed("no_user")
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        e.toAuthOutcome(idp)
    }
}

internal fun FirebaseUser.toAuthUser(): AuthUser = AuthUser.fromFirebase(
    uid = uid,
    email = email?.takeIf { it.isNotBlank() },
    // providerData has an entry for Firebase itself ("firebase") plus one per linked sign-in method.
    providerIds = providerData.map { it.providerId }.filter { it != FirebaseAuthProvider.FIREBASE },
)

/**
 * A Firebase credential for Google/Apple. A collision's "updated credential" is used as-is. Otherwise the ID
 * token: Google's own, or Apple's through Firebase's generic OAuth provider (no Apple SDK on Android). In dev
 * both are the emulator's fake JSON tokens from the "Emulator account" dialog.
 */
internal fun IdpCredential.toFirebase(): AuthCredential {
    (platformCredential as? AuthCredential)?.let { return it }
    val token = requireNotNull(idToken) { "An ID token is needed for ${provider.firebaseId}" }
    return when (provider) {
        IdpProvider.GOOGLE -> GoogleAuthProvider.getCredential(token, accessToken)

        IdpProvider.APPLE -> OAuthProvider.newCredentialBuilder(provider.firebaseId).run {
            rawNonce?.let { setIdTokenWithRawNonce(token, it) } ?: setIdToken(token)
        }.build()
    }
}

private object FirebaseAuthProvider {
    const val FIREBASE = "firebase"
}
