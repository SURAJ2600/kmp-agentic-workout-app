// Who is calling, taken ONLY from a verified Firebase ID token (never from the request body or path).
// It is the Ktor principal of every authenticated route: `call.user` (AuthPlugin.kt).
package app.yeahbuddy.server.core.auth

import java.time.Instant

data class VerifiedUser(
    /** Firebase UID; also identity.users.id. Stays the same when a guest links Google, Apple or email. */
    val uid: String,
    /** anonymous | apple | google | password ([AuthProviders]), worked out from the token's identities. */
    val provider: String,
    val email: String?,
    val emailVerified: Boolean,
    /** Firebase's `sign_in_provider` for THIS token's session: "google.com", "password", "anonymous", ... */
    val signInProvider: String? = null,
    /** `auth_time`: when the user last actually signed in (refreshing a token keeps it). */
    val authTime: Instant? = null,
) {
    val isGuest: Boolean get() = provider == AuthProviders.ANONYMOUS
}
