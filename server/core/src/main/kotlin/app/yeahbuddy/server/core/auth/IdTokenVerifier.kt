// Checks a Firebase ID token (a signed JWT, valid for 1 hour) and says who it belongs to.
// The real one is FirebaseIdTokenVerifier; tests pass a fake, like a fake Repository behind an interface.
package app.yeahbuddy.server.core.auth

interface IdTokenVerifier {
    /**
     * Returns the token's user, or throws [InvalidIdTokenException] when the token is bad (malformed, expired,
     * wrong project, revoked when [checkRevoked]). Any other exception means *we* failed (e.g. Google's public
     * keys couldn't be fetched) and becomes a 500, not a 401.
     */
    suspend fun verify(idToken: String, checkRevoked: Boolean = false): VerifiedUser
}

/** The caller's token is not acceptable: answer 401 `unauthenticated`. The message is logged, never the token. */
class InvalidIdTokenException(message: String, cause: Throwable? = null) : Exception(message, cause)
