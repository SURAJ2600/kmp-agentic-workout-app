// Gives ApiClient the Firebase ID token for the Authorization header. The SDKs cache the token and refresh it
// when it is close to expiry; `forceRefresh` fetches a new one now (after a link, or when the server said 401).
package app.yeahbuddy.auth

fun interface TokenProvider {
    /**
     * The current user's ID token, or null when nobody is signed in.
     * Throws kotlinx.io.IOException when a refresh is needed and there is no network.
     */
    suspend fun idToken(forceRefresh: Boolean): String?

    companion object {
        /** No user, ever: public calls only. */
        val None: TokenProvider = TokenProvider { null }
    }
}
