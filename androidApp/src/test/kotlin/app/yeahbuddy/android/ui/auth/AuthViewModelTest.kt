// AuthViewModel = thin wrapper over the shared AuthStore.
// MockK fakes the gateway, IdP source, repositories and session; the store's own rules are tested in :shared.
package app.yeahbuddy.android.ui.auth

import app.yeahbuddy.auth.AuthGateway
import app.yeahbuddy.auth.AuthMessage
import app.yeahbuddy.auth.AuthNavigation
import app.yeahbuddy.auth.AuthOutcome
import app.yeahbuddy.auth.AuthUser
import app.yeahbuddy.auth.IdpCredential
import app.yeahbuddy.auth.IdpCredentialSource
import app.yeahbuddy.auth.IdpProvider
import app.yeahbuddy.auth.IdpResult
import app.yeahbuddy.model.account.AuthProvider
import app.yeahbuddy.network.ApiResult
import app.yeahbuddy.network.AppError
import app.yeahbuddy.session.SessionStore
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AuthViewModelTest {

    private val auth = mockk<AuthGateway>()
    private val idp = mockk<IdpCredentialSource>()
    private val session = mockk<SessionStore> {
        // M06: sign-ins that can switch accounts run with sync paused; here it just runs the Firebase call.
        coEvery { whileSyncPaused<Any?>(any()) } coAnswers { firstArg<suspend () -> Any?>().invoke() }
    }

    // viewModelScope runs on Dispatchers.Main; a test dispatcher stands in for the Android main thread.
    private val main: TestDispatcher = StandardTestDispatcher()

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(main)
    }

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private fun viewModel() = AuthViewModel(auth, idp, session)

    @Test
    fun given_bothFieldsFilled_when_noTicksExist_then_canCreateAccount() = runTest(main) {
        val viewModel = viewModel()
        assertFalse(viewModel.state.value.canCreateAccount)

        viewModel.onEmailChange("sam@mail.test")
        viewModel.onPasswordChange("secret-pass")

        assertTrue(viewModel.state.value.canCreateAccount) // the consents come later, on "One last step"
    }

    @Test
    fun given_wrongPassword_when_signInWithEmail_then_genericMessage() = runTest(main) {
        coEvery { auth.signInWithEmail("sam@mail.test", "wrong-pass") } returns AuthOutcome.InvalidCredentials
        val viewModel = viewModel()
        viewModel.onEmailChange(" sam@mail.test ")
        viewModel.onPasswordChange("wrong-pass")

        viewModel.signInWithEmail()
        advanceUntilIdle()

        assertEquals(AuthMessage.WRONG_EMAIL_OR_PASSWORD, viewModel.state.value.message)
        assertFalse(viewModel.state.value.busy)
    }

    @Test
    fun given_otherMethod_when_signInWithEmail_then_useOtherMethodMessage() = runTest(main) {
        coEvery { auth.signInWithEmail(any(), any()) } returns AuthOutcome.AccountExistsWithDifferentCredential
        val viewModel = viewModel()
        viewModel.onEmailChange("sam@mail.test")
        viewModel.onPasswordChange("whatever")

        viewModel.signInWithEmail()
        advanceUntilIdle()

        assertEquals(AuthMessage.USE_OTHER_SIGN_IN_METHOD, viewModel.state.value.message)
    }

    @Test
    fun given_apple_when_signInWith_then_appleCredentialSignsIn_andDone() = runTest(main) {
        val credential = IdpCredential(IdpProvider.APPLE, idToken = "fake")
        val user = AuthUser(uid = "u1", provider = AuthProvider.APPLE, email = "a@mail.test")
        coEvery { idp.credential(IdpProvider.APPLE) } returns IdpResult.Ok(credential)
        coEvery { auth.signInWithIdp(credential) } returns AuthOutcome.Success(user)
        coEvery { session.onSignedIn(user) } returns ApiResult.Failure(AppError.Offline)
        val viewModel = viewModel()

        viewModel.signInWith(IdpProvider.APPLE)
        advanceUntilIdle()

        assertEquals(AuthNavigation.Done, viewModel.state.value.navigation)
        viewModel.navigationHandled()
        assertNull(viewModel.state.value.navigation)
    }

    @Test
    fun given_googleBelongsToAnotherUser_when_continueWith_then_switchPrompt_andCancelClears() = runTest(main) {
        val credential = IdpCredential(IdpProvider.GOOGLE, idToken = "fake")
        coEvery { idp.credential(IdpProvider.GOOGLE) } returns IdpResult.Ok(credential)
        coEvery { auth.currentUser() } returns AuthUser(uid = "guest", provider = AuthProvider.ANONYMOUS)
        coEvery { auth.linkWithIdp(credential) } returns AuthOutcome.CredentialInUse(credential)
        val viewModel = viewModel()

        viewModel.continueWith(IdpProvider.GOOGLE)
        advanceUntilIdle()
        assertEquals(IdpProvider.GOOGLE, viewModel.state.value.switchAccountPrompt)

        viewModel.cancelSwitch()
        assertNull(viewModel.state.value.switchAccountPrompt)
        coVerify(exactly = 0) { auth.signInWithIdp(any()) }
    }

    @Test
    fun given_switchPrompt_when_confirmed_then_signsInWithThatAccount() = runTest(main) {
        val credential = IdpCredential(IdpProvider.GOOGLE, idToken = "fake")
        val other = AuthUser(uid = "other", provider = AuthProvider.GOOGLE, email = "g@mail.test")
        coEvery { idp.credential(IdpProvider.GOOGLE) } returns IdpResult.Ok(credential)
        coEvery { auth.currentUser() } returns AuthUser(uid = "guest", provider = AuthProvider.ANONYMOUS)
        coEvery { auth.linkWithIdp(credential) } returns AuthOutcome.CredentialInUse(credential)
        coEvery { auth.signInWithIdp(credential) } returns AuthOutcome.Success(other)
        coEvery { session.onSignedIn(other) } returns ApiResult.Failure(AppError.Offline)
        val viewModel = viewModel()
        viewModel.continueWith(IdpProvider.GOOGLE)
        advanceUntilIdle()

        viewModel.confirmSwitch()
        advanceUntilIdle()

        coVerify { session.onSignedIn(other) }
        assertEquals(AuthNavigation.Done, viewModel.state.value.navigation)
    }

    @Test
    fun given_validForm_when_createAccount_then_linksEmailToGuest() = runTest(main) {
        val linked = AuthUser(uid = "guest", provider = AuthProvider.PASSWORD, email = "sam@mail.test")
        coEvery { auth.currentUser() } returns AuthUser(uid = "guest", provider = AuthProvider.ANONYMOUS)
        coEvery { auth.linkWithEmail("sam@mail.test", "secret-pass") } returns AuthOutcome.Success(linked)
        coEvery { session.onSignedIn(linked) } returns ApiResult.Failure(AppError.Offline)
        val viewModel = viewModel()
        viewModel.onEmailChange("sam@mail.test")
        viewModel.onPasswordChange("secret-pass")

        viewModel.createAccount()
        advanceUntilIdle()

        coVerify { auth.linkWithEmail("sam@mail.test", "secret-pass") }
        assertEquals(AuthNavigation.Done, viewModel.state.value.navigation)
    }
}
