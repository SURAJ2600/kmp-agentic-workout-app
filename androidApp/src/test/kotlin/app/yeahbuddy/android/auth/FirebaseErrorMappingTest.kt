// Firebase SDK exceptions → AuthOutcome. MockK builds the exceptions (their credential fields have no public
// setters), so every branch the shared AuthStore reacts to is covered without a device. Robolectric: the SDK's
// exception constructors call Android's TextUtils.
package app.yeahbuddy.android.auth

import app.yeahbuddy.auth.AuthOutcome
import app.yeahbuddy.auth.IdpProvider
import com.google.firebase.FirebaseNetworkException
import com.google.firebase.FirebaseTooManyRequestsException
import com.google.firebase.auth.AuthCredential
import com.google.firebase.auth.FirebaseAuthInvalidCredentialsException
import com.google.firebase.auth.FirebaseAuthInvalidUserException
import com.google.firebase.auth.FirebaseAuthUserCollisionException
import com.google.firebase.auth.FirebaseAuthWeakPasswordException
import io.mockk.every
import io.mockk.mockk
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertSame

@RunWith(RobolectricTestRunner::class)
class FirebaseErrorMappingTest {

    private fun collision(code: String, updatedProvider: String? = null) = mockk<FirebaseAuthUserCollisionException> {
        every { errorCode } returns code
        every { updatedCredential } returns
            updatedProvider?.let { id -> mockk<AuthCredential> { every { provider } returns id } }
    }

    @Test
    fun given_linkGoogleCollisionWithUpdatedCredential_when_mapped_then_credentialInUseCarryingIt() {
        val e = collision("ERROR_CREDENTIAL_ALREADY_IN_USE", updatedProvider = "google.com")

        val outcome = assertIs<AuthOutcome.CredentialInUse>(e.toAuthOutcome(IdpProvider.GOOGLE))

        assertEquals(IdpProvider.GOOGLE, outcome.credential.provider)
        assertSame(e.updatedCredential, outcome.credential.platformCredential)
    }

    @Test
    fun given_appleCollision_when_mapped_then_switchOffersApple() {
        val e = collision("ERROR_CREDENTIAL_ALREADY_IN_USE", updatedProvider = "apple.com")

        val outcome = assertIs<AuthOutcome.CredentialInUse>(e.toAuthOutcome(IdpProvider.APPLE))

        assertEquals(IdpProvider.APPLE, outcome.credential.provider)
    }

    @Test
    fun given_collisionWithoutUpdatedCredential_when_mapped_then_failed() {
        val outcome = collision("ERROR_CREDENTIAL_ALREADY_IN_USE").toAuthOutcome(IdpProvider.GOOGLE)

        assertEquals(AuthOutcome.Failed("ERROR_CREDENTIAL_ALREADY_IN_USE"), outcome)
    }

    @Test
    fun given_linkEmailAlreadyInUse_when_mapped_then_emailInUse() {
        assertEquals(AuthOutcome.EmailInUse, collision("ERROR_EMAIL_ALREADY_IN_USE").toAuthOutcome(idp = null))
    }

    @Test
    fun given_linkGoogleWhoseEmailHasAnotherAccount_when_mapped_then_useOtherMethod() {
        assertEquals(
            AuthOutcome.AccountExistsWithDifferentCredential,
            collision("ERROR_EMAIL_ALREADY_IN_USE").toAuthOutcome(IdpProvider.GOOGLE),
        )
    }

    @Test
    fun given_accountExistsWithDifferentCredential_when_mapped_then_useOtherMethod() {
        assertEquals(
            AuthOutcome.AccountExistsWithDifferentCredential,
            collision("ERROR_ACCOUNT_EXISTS_WITH_DIFFERENT_CREDENTIAL").toAuthOutcome(idp = null),
        )
    }

    @Test
    fun given_weakPassword_when_mapped_then_weakPassword() {
        val e = FirebaseAuthWeakPasswordException("ERROR_WEAK_PASSWORD", "weak", "too short")

        assertEquals(AuthOutcome.WeakPassword, e.toAuthOutcome(idp = null))
    }

    @Test
    fun given_wrongPasswordOrUnknownUser_when_mapped_then_invalidCredentials() {
        val wrong = FirebaseAuthInvalidCredentialsException("ERROR_INVALID_CREDENTIAL", "bad")
        val unknown = FirebaseAuthInvalidUserException("ERROR_USER_NOT_FOUND", "none")

        assertEquals(AuthOutcome.InvalidCredentials, wrong.toAuthOutcome(idp = null))
        assertEquals(AuthOutcome.InvalidCredentials, unknown.toAuthOutcome(idp = null))
    }

    @Test
    fun given_rejectedGoogleToken_when_mapped_then_genericFailureNotWrongPassword() {
        val e = FirebaseAuthInvalidCredentialsException("ERROR_INVALID_CREDENTIAL", "bad token")

        assertEquals(AuthOutcome.Failed("ERROR_INVALID_CREDENTIAL"), e.toAuthOutcome(IdpProvider.GOOGLE))
    }

    @Test
    fun given_noNetwork_when_mapped_then_offline() {
        assertEquals(AuthOutcome.Offline, FirebaseNetworkException("down").toAuthOutcome(idp = null))
    }

    @Test
    fun given_somethingElse_when_mapped_then_failedWithClassNameForLogs() {
        assertEquals(
            AuthOutcome.Failed("FirebaseTooManyRequestsException"),
            FirebaseTooManyRequestsException("slow down").toAuthOutcome(idp = null),
        )
    }
}
