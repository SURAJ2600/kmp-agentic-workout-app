// Test double for AuthGateway that behaves like Firebase where it matters for the shared logic:
//  - linking keeps the UID; signing in to another account changes it;
//  - idToken(false) returns the *cached* token, which still names the old provider after a link until
//    idToken(true) refreshes it (that's why the app must force a refresh before POST /v1/me).
// Every call is appended to [events], the same list FakeBackend writes requests to, so tests can assert order.
package app.yeahbuddy.testing

import app.yeahbuddy.auth.AuthGateway
import app.yeahbuddy.auth.AuthOutcome
import app.yeahbuddy.auth.AuthUser
import app.yeahbuddy.auth.IdpCredential
import app.yeahbuddy.auth.IdpProvider
import app.yeahbuddy.model.account.AuthProvider
import kotlinx.coroutines.CompletableDeferred

class FakeAuthGateway(var user: AuthUser? = null, val events: RequestLog<String> = RequestLog()) : AuthGateway {

    /** Set one of these to make the next such call end differently; null = the normal Firebase success. */
    var anonymousOutcome: AuthOutcome? = null
    var linkEmailOutcome: AuthOutcome? = null
    var signInEmailOutcome: AuthOutcome? = null
    var linkIdpOutcome: AuthOutcome? = null
    var signInIdpOutcome: AuthOutcome? = null

    /**
     * The user was disabled, deleted or had their sessions revoked: the SDK still has [user] cached, but asking for a
     * token answers null (what the platform gateways map those SDK errors to).
     */
    var revoked = false

    /** Thrown by the next idToken(forceRefresh = true) (an SDK error or IOException), then cleared. */
    var refreshError: Throwable? = null

    /** Thrown by the next link call (an SDK bug the platform mapping missed), then cleared. */
    var linkError: Throwable? = null

    /** When set, link calls wait for it (to test taps while a call is running). */
    var linkGate: CompletableDeferred<Unit>? = null

    private var cachedToken: String? = null
    private var guests = 0

    override suspend fun currentUser(): AuthUser? = user

    /** Waits until [event] was recorded (calls run on the store's scope). */
    suspend fun awaitEvent(event: String) = awaitUntil { event in events }

    override suspend fun idToken(forceRefresh: Boolean): String? {
        events += "idToken(force=$forceRefresh)"
        if (forceRefresh) {
            refreshError?.let {
                refreshError = null
                throw it
            }
        }
        val current = user?.takeUnless { revoked } ?: return null
        if (forceRefresh || cachedToken == null) cachedToken = tokenFor(current)
        return cachedToken
    }

    override suspend fun signInAnonymously(): AuthOutcome {
        events += "signInAnonymously"
        return resolve(anonymousOutcome) { AuthUser(uid = "guest-${++guests}", provider = AuthProvider.ANONYMOUS) }
    }

    override suspend fun linkWithEmail(email: String, password: String): AuthOutcome {
        events += "linkWithEmail($email)"
        linkGate?.await()
        return link(linkEmailOutcome) { it.copy(provider = AuthProvider.PASSWORD, email = email) }
    }

    override suspend fun signInWithEmail(email: String, password: String): AuthOutcome {
        events += "signInWithEmail($email)"
        return resolve(signInEmailOutcome) { AuthUser("email-user", AuthProvider.PASSWORD, email) }
    }

    override suspend fun linkWithIdp(credential: IdpCredential): AuthOutcome {
        events += "linkWithIdp(${credential.provider})"
        linkGate?.await()
        return link(linkIdpOutcome) { it.copy(provider = credential.provider.authProvider(), email = IDP_EMAIL) }
    }

    override suspend fun signInWithIdp(credential: IdpCredential): AuthOutcome {
        events += "signInWithIdp(${credential.provider}, ${credential.idToken})"
        return resolve(signInIdpOutcome) { AuthUser("idp-user", credential.provider.authProvider(), IDP_EMAIL) }
    }

    override suspend fun signOut() {
        events += "signOut"
        user = null
        cachedToken = null
    }

    // Link: same user, more providers; the cached token is NOT refreshed (like Firebase).
    private fun link(override: AuthOutcome?, linked: (AuthUser) -> AuthUser): AuthOutcome {
        linkError?.let {
            linkError = null
            throw it
        }
        if (override != null) return override
        val current = checkNotNull(user) { "link needs a signed-in guest" }
        return AuthOutcome.Success(linked(current).also { user = it })
    }

    // Sign-in: a (possibly) different user; Firebase starts with a fresh token for them.
    private fun resolve(override: AuthOutcome?, signedIn: () -> AuthUser): AuthOutcome {
        val outcome = override ?: AuthOutcome.Success(signedIn())
        if (outcome is AuthOutcome.Success) {
            user = outcome.user
            cachedToken = null
        }
        return outcome
    }

    companion object {
        const val IDP_EMAIL = "idp@example.test"

        fun tokenFor(user: AuthUser) = "token:${user.uid}:${user.provider}"

        fun IdpProvider.authProvider() = when (this) {
            IdpProvider.GOOGLE -> AuthProvider.GOOGLE
            IdpProvider.APPLE -> AuthProvider.APPLE
        }
    }
}
