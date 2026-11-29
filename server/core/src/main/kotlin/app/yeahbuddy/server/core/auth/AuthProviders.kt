// Which sign-in method a user has, worked out from the ID token's `firebase` claim, e.g. after a guest linked Google:
//   "firebase": { "identities": { "google.com": ["1234"], "email": ["a@b.c"] }, "sign_in_provider": "google.com" }
// `identities` lists what is LINKED to the account; `sign_in_provider` is only how this session started (and right
// after a link it can still say "anonymous"). Note that "email" appears for EVERY account with an email address
// (Google and Apple too), so it means email+password only when no Apple/Google identity is linked, or when this
// session was started with the password. Claim shapes checked against the Auth emulator (FirebaseEmulatorIT).
package app.yeahbuddy.server.core.auth

/** The values of identity.users.auth_provider (CHECK in V003). */
object AuthProviders {
    const val ANONYMOUS = "anonymous"
    const val APPLE = "apple"
    const val GOOGLE = "google"
    const val PASSWORD = "password"

    // Firebase provider ids -> our names, in priority order for accounts with several linked (stable answers).
    private val federated = linkedMapOf("apple.com" to APPLE, "google.com" to GOOGLE)
    private const val EMAIL_IDENTITY = "email"
    private const val PASSWORD_SIGN_IN = "password"

    /** [claims] = all claims of a verified ID token. Nothing linked (or only unknown methods) = a guest. */
    fun fromClaims(claims: Map<String, Any?>): String {
        val firebase = claims["firebase"] as? Map<*, *>
        val identities = (firebase?.get("identities") as? Map<*, *>)?.keys.orEmpty()
        val linked = federated.filterKeys { it in identities }.values
        val hasEmail = EMAIL_IDENTITY in identities
        val signInProvider = firebase?.get("sign_in_provider")
        val signedInWith = federated[signInProvider]
        return when {
            signInProvider == PASSWORD_SIGN_IN && hasEmail -> PASSWORD
            signedInWith != null && signedInWith in linked -> signedInWith
            linked.isNotEmpty() -> linked.first()
            hasEmail -> PASSWORD
            else -> ANONYMOUS
        }
    }
}
