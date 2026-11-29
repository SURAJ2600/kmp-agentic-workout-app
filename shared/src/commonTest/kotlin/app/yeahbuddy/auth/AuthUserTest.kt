package app.yeahbuddy.auth

import app.yeahbuddy.model.account.AuthProvider
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AuthUserTest {

    @Test
    fun given_noProviders_when_fromFirebase_then_anonymousGuest() {
        val user = AuthUser.fromFirebase("u", email = null, providerIds = emptyList())

        assertEquals(AuthProvider.ANONYMOUS, user.provider)
        assertTrue(user.isGuest)
    }

    @Test
    fun given_eachProvider_when_fromFirebase_then_mapped() {
        assertEquals(AuthProvider.GOOGLE, AuthUser.fromFirebase("u", "e", listOf("google.com")).provider)
        assertEquals(AuthProvider.APPLE, AuthUser.fromFirebase("u", "e", listOf("apple.com")).provider)
        assertEquals(AuthProvider.PASSWORD, AuthUser.fromFirebase("u", "e", listOf("password")).provider)
        assertFalse(AuthUser.fromFirebase("u", "e", listOf("password")).isGuest)
    }

    @Test
    fun given_severalProviders_when_fromFirebase_then_appleOverGoogleOverPassword() {
        assertEquals(
            AuthProvider.APPLE,
            AuthUser.fromFirebase("u", "e", listOf("password", "google.com", "apple.com")).provider,
        )
        assertEquals(AuthProvider.GOOGLE, AuthUser.fromFirebase("u", "e", listOf("password", "google.com")).provider)
    }

    @Test
    fun given_unknownProviderOnly_when_fromFirebase_then_anonymous() {
        assertEquals(AuthProvider.ANONYMOUS, AuthUser.fromFirebase("u", null, listOf("github.com")).provider)
    }
}
