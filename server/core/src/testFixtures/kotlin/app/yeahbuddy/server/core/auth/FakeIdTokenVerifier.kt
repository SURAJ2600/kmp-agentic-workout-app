// Test double: tokens are looked up in a map instead of being verified. Tokens in [revoked] still pass a normal
// check but fail one with checkRevoked = true, like a real token whose user's sessions were revoked.
// Lives in testFixtures so every server module's tests can use it.
package app.yeahbuddy.server.core.auth

class FakeIdTokenVerifier(private val users: Map<String, VerifiedUser>, var revoked: Set<String> = emptySet()) :
    IdTokenVerifier {
    var lastCheckRevoked: Boolean? = null
        private set

    override suspend fun verify(idToken: String, checkRevoked: Boolean): VerifiedUser {
        lastCheckRevoked = checkRevoked
        if (checkRevoked && idToken in revoked) throw InvalidIdTokenException("revoked test token")
        return users[idToken] ?: throw InvalidIdTokenException("unknown test token")
    }
}
