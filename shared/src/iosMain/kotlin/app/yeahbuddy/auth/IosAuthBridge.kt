// What the iOS app implements in Swift (FirebaseAuthBridge, M02 step 11) on top of the Firebase iOS SDK.
// Swift can't reliably implement Kotlin `suspend` interfaces, so this one uses completion callbacks — the same
// shape as Firebase's own iOS API. IosAuthGateway / IosIdpCredentialSource turn them into suspend functions.
package app.yeahbuddy.auth

interface IosAuthBridge {
    fun currentUser(): AuthUser?

    fun signInAnonymously(completion: (AuthOutcome) -> Unit)

    fun linkWithEmail(email: String, password: String, completion: (AuthOutcome) -> Unit)

    fun signInWithEmail(email: String, password: String, completion: (AuthOutcome) -> Unit)

    fun linkWithIdp(credential: IdpCredential, completion: (AuthOutcome) -> Unit)

    fun signInWithIdp(credential: IdpCredential, completion: (AuthOutcome) -> Unit)

    /** Calls back with the user's ID token (nil token = nobody signed in), or `isOffline` if it couldn't refresh. */
    fun idToken(forceRefresh: Boolean, completion: (IosIdToken) -> Unit)

    fun signOut()
}

/** Result of [IosAuthBridge.idToken]. */
data class IosIdToken(val token: String?, val isOffline: Boolean = false)

/** The Google/Apple sign-in UI on iOS (dev: the "Emulator account" sheet), callback style for Swift. */
interface IosIdpBridge {
    fun credential(provider: IdpProvider, completion: (IdpResult) -> Unit)
}
