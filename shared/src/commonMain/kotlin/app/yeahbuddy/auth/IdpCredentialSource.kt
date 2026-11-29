// Where Google and Apple credentials come from. Real sources (Credential Manager / GoogleSignIn-iOS /
// Sign in with Apple) need client IDs and an Apple team, so they arrive in M19; dev builds use a fake source that
// makes emulator tokens. Both platforms offer both providers.
package app.yeahbuddy.auth

/** Identity providers the app offers. [firebaseId] is Firebase's provider id. */
enum class IdpProvider(val firebaseId: String) {
    GOOGLE("google.com"),
    APPLE("apple.com"),
}

/**
 * A credential to hand to Firebase. [idToken] is the provider's ID token (on the Auth emulator a fake JSON one),
 * [rawNonce] is Apple's nonce. [platformCredential] carries an SDK credential object as-is (e.g. the "updated
 * credential" from a collision), which the platform gateway uses instead of the token fields.
 */
data class IdpCredential(
    val provider: IdpProvider,
    val idToken: String? = null,
    val rawNonce: String? = null,
    val accessToken: String? = null,
    val platformCredential: Any? = null,
)

sealed interface IdpResult {
    data class Ok(val credential: IdpCredential) : IdpResult

    data object Cancelled : IdpResult

    data object Unavailable : IdpResult

    /** [reason] is for logs only. */
    data class Failed(val reason: String) : IdpResult
}

interface IdpCredentialSource {
    /** Shows the provider's sign-in UI (or the dev "Emulator account" dialog) and returns its credential. */
    suspend fun credential(provider: IdpProvider): IdpResult
}

/** For builds without sign-in (staging/prod until M19, tests): every provider is unavailable. */
object UnavailableIdpCredentialSource : IdpCredentialSource {
    override suspend fun credential(provider: IdpProvider): IdpResult = IdpResult.Unavailable
}
