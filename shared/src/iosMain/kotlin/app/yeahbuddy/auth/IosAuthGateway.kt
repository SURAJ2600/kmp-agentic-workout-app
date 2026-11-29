// Adapts the Swift callback bridges to the shared suspend interfaces (awaitCallback: suspend until Swift calls back).
// Firebase can't cancel a running call, so a result that arrives after cancellation is dropped.
package app.yeahbuddy.auth

import app.yeahbuddy.platform.awaitCallback
import kotlinx.io.IOException

class IosAuthGateway(private val bridge: IosAuthBridge) : AuthGateway {

    override suspend fun currentUser(): AuthUser? = bridge.currentUser()

    override suspend fun idToken(forceRefresh: Boolean): String? {
        val result = awaitCallback { done -> bridge.idToken(forceRefresh, done) }
        if (result.isOffline) throw IOException("Could not refresh the ID token: offline")
        return result.token
    }

    override suspend fun signInAnonymously(): AuthOutcome = awaitCallback(bridge::signInAnonymously)

    override suspend fun linkWithEmail(email: String, password: String): AuthOutcome =
        awaitCallback { done -> bridge.linkWithEmail(email, password, done) }

    override suspend fun signInWithEmail(email: String, password: String): AuthOutcome =
        awaitCallback { done -> bridge.signInWithEmail(email, password, done) }

    override suspend fun linkWithIdp(credential: IdpCredential): AuthOutcome =
        awaitCallback { done -> bridge.linkWithIdp(credential, done) }

    override suspend fun signInWithIdp(credential: IdpCredential): AuthOutcome =
        awaitCallback { done -> bridge.signInWithIdp(credential, done) }

    override suspend fun signOut() = bridge.signOut()
}

class IosIdpCredentialSource(private val bridge: IosIdpBridge) : IdpCredentialSource {
    override suspend fun credential(provider: IdpProvider): IdpResult =
        awaitCallback { done -> bridge.credential(provider, done) }
}
