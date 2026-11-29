// The shared code's door to Firebase Authentication. Android implements it with the Firebase Android SDK
// (androidApp), iOS with a Swift class behind IosAuthBridge (adapted in iosMain), tests with FakeAuthGateway.
// Like a Repository interface that Hilt binds per build: here Koin binds it per platform (sharedModules(env, auth)).
package app.yeahbuddy.auth

interface AuthGateway : TokenProvider {
    /** The signed-in user (guest or linked), or null. Firebase keeps it across app starts. */
    suspend fun currentUser(): AuthUser?

    /** Creates a guest (Firebase anonymous user). */
    suspend fun signInAnonymously(): AuthOutcome

    /** Adds email+password to the current guest. Keeps the UID. */
    suspend fun linkWithEmail(email: String, password: String): AuthOutcome

    suspend fun signInWithEmail(email: String, password: String): AuthOutcome

    /** Adds Google/Apple to the current guest. Keeps the UID, or returns [AuthOutcome.CredentialInUse]. */
    suspend fun linkWithIdp(credential: IdpCredential): AuthOutcome

    suspend fun signInWithIdp(credential: IdpCredential): AuthOutcome

    /** Signs out of Firebase on this phone (the SDK forgets its tokens). */
    suspend fun signOut()
}

/** For builds without a Firebase project yet (staging/prod until M19): nobody is ever signed in. */
object UnavailableAuthGateway : AuthGateway {
    override suspend fun currentUser(): AuthUser? = null

    override suspend fun idToken(forceRefresh: Boolean): String? = null

    override suspend fun signInAnonymously(): AuthOutcome = AuthOutcome.Unavailable

    override suspend fun linkWithEmail(email: String, password: String): AuthOutcome = AuthOutcome.Unavailable

    override suspend fun signInWithEmail(email: String, password: String): AuthOutcome = AuthOutcome.Unavailable

    override suspend fun linkWithIdp(credential: IdpCredential): AuthOutcome = AuthOutcome.Unavailable

    override suspend fun signInWithIdp(credential: IdpCredential): AuthOutcome = AuthOutcome.Unavailable

    override suspend fun signOut() = Unit
}
