// The signed-in Firebase user, as the shared code sees it. Each platform's AuthGateway builds one from its SDK's
// user object (FirebaseUser on Android, FIRUser on iOS) with [AuthUser.fromFirebase].
package app.yeahbuddy.auth

import app.yeahbuddy.model.account.AuthProvider

data class AuthUser(
    /** The Firebase UID. Stays the same when a guest links Google, Apple or email. */
    val uid: String,
    /** One of [AuthProvider]: how the user signs in now. */
    val provider: String,
    val email: String? = null,
) {
    val isGuest: Boolean get() = provider == AuthProvider.ANONYMOUS

    companion object {
        /**
         * [providerIds] are the Firebase provider ids linked to the user ("apple.com", "google.com", "password").
         * An anonymous user has none. When several are linked, Apple wins over Google over password, the same
         * order the server uses for `users.auth_provider`.
         */
        fun fromFirebase(uid: String, email: String?, providerIds: List<String>): AuthUser {
            val provider = PROVIDER_ORDER.firstOrNull { (firebaseId, _) -> firebaseId in providerIds }?.second
            return AuthUser(uid = uid, provider = provider ?: AuthProvider.ANONYMOUS, email = email)
        }

        private val PROVIDER_ORDER = listOf(
            IdpProvider.APPLE.firebaseId to AuthProvider.APPLE,
            IdpProvider.GOOGLE.firebaseId to AuthProvider.GOOGLE,
            "password" to AuthProvider.PASSWORD,
        )
    }
}
