// The provider comes from firebase.identities (what is linked), not only sign_in_provider (how this session
// started). The claim shapes below are the ones the Auth emulator really issues (see FirebaseEmulatorIT).
package app.yeahbuddy.server.core.auth

import kotlin.test.Test
import kotlin.test.assertEquals

class AuthProvidersTest {

    private fun claims(signInProvider: String, vararg identities: String) = mapOf(
        "sub" to "u1",
        "firebase" to mapOf(
            "sign_in_provider" to signInProvider,
            "identities" to identities.associateWith { listOf("id-of-$it") },
        ),
    )

    private fun providerOf(signInProvider: String, vararg identities: String) =
        AuthProviders.fromClaims(claims(signInProvider, *identities))

    @Test
    fun guest_isAnonymous() = assertEquals("anonymous", providerOf("anonymous"))

    @Test
    fun linkedAccounts_asTheEmulatorIssuesThem() {
        assertEquals("google", providerOf("google.com", "email", "google.com"))
        assertEquals("apple", providerOf("apple.com", "email", "apple.com"))
        assertEquals("password", providerOf("password", "email"))
    }

    @Test
    fun googleUser_isNotPassword_justBecauseItHasAnEmailIdentity() {
        assertEquals("google", providerOf("anonymous", "email", "google.com")) // stale sign_in_provider after a link
        assertEquals("google", providerOf("custom", "google.com", "email"))
    }

    @Test
    fun passwordAndGoogle_followTheMethodThisSessionUsed() {
        assertEquals("password", providerOf("password", "email", "google.com"))
        assertEquals("google", providerOf("google.com", "email", "google.com"))
    }

    @Test
    fun emailOnly_withStaleSignInProvider_isPassword() = assertEquals("password", providerOf("anonymous", "email"))

    @Test
    fun signInProviderThatIsNoLongerLinked_isIgnored() = assertEquals("password", providerOf("google.com", "email"))

    @Test
    fun severalFederated_noUsefulSignInProvider_usesFixedOrder() =
        assertEquals("apple", providerOf("anonymous", "email", "google.com", "apple.com"))

    @Test
    fun unknownOrMissingClaims_areAnonymous() {
        assertEquals("anonymous", providerOf("phone", "phone"))
        assertEquals("anonymous", providerOf("password")) // password sign-in claim without an email identity
        assertEquals("anonymous", AuthProviders.fromClaims(mapOf("sub" to "u1")))
        assertEquals("anonymous", AuthProviders.fromClaims(mapOf("firebase" to "not-a-map")))
    }
}
