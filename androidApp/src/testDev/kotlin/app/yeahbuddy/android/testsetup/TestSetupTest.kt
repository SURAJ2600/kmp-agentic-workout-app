// Dev-only E2E shortcut: it waits for the welcome pages, then does what Get started → "Not now"/"I agree" →
// onboarding's Finish → Profile › Units do, in that order, on the same shared code. M06: or signs in to an existing
// email account, like Sign in does.
package app.yeahbuddy.android.testsetup

import app.yeahbuddy.auth.AuthGateway
import app.yeahbuddy.auth.AuthOutcome
import app.yeahbuddy.auth.AuthUser
import app.yeahbuddy.model.account.AuthProvider
import app.yeahbuddy.model.account.UpdateProfileRequest
import app.yeahbuddy.network.ApiResult
import app.yeahbuddy.profile.ProfileRepository
import app.yeahbuddy.profile.ProfileSaveResult
import app.yeahbuddy.session.SessionState
import app.yeahbuddy.session.SessionStore
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.coVerifyOrder
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.runs
import io.mockk.verify
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.time.Clock
import kotlin.time.Instant

// detekt's test-folder exclusion doesn't cover src/testDev: given_when_then names and literal test values are fine.
@Suppress("FunctionNaming", "MagicNumber")
class TestSetupTest {

    private val now = Instant.parse("2026-11-24T10:00:00Z")
    private val clock = object : Clock {
        override fun now() = now
    }
    private val state = MutableStateFlow<SessionState>(SessionState.Loading)
    private val guest = SessionState.Ready(uid = "guest-1", isGuest = true, email = null, provider = "anonymous")
    private val session = mockk<SessionStore> {
        every { state } returns this@TestSetupTest.state
        every { getStarted() } answers { this@TestSetupTest.state.value = guest }
    }
    private val profiles = mockk<ProfileRepository> {
        coEvery { recordHealthConsent(any(), any(), any()) } just runs
        coEvery { saveProfile(any(), any(), any()) } returns ProfileSaveResult.Saved
        coEvery { setWeightUnit(any(), any()) } just runs
    }
    private val rest = mockk<DevRestOverride> { every { save(any()) } just runs }
    private val auth = mockk<AuthGateway>()
    private val setup = TestSetup(session, auth, profiles, rest, clock)

    private val account = AuthUser(uid = "acct-1", provider = AuthProvider.PASSWORD, email = "a@x.com")
    private val ready = SessionState.Ready(uid = "acct-1", isGuest = false, email = "a@x.com", provider = "password")

    @Test
    fun given_theWelcomePages_when_run_then_getStarted_consent_onboardingDone_unit_inThatOrder() = runTest {
        state.value = SessionState.Welcome

        setup.run(TestSetupRequest(units = "lb", healthConsent = true, restSeconds = 5))

        coVerifyOrder {
            rest.save(5)
            session.getStarted()
            profiles.recordHealthConsent("guest-1", granted = true, confirmAge = true)
            profiles.saveProfile(
                "guest-1",
                UpdateProfileRequest(onboardingCompletedAt = now),
                completesOnboarding = true,
            )
            profiles.setWeightUnit("guest-1", "lb")
        }
    }

    @Test
    fun given_noUnitAndNoConsent_when_run_then_healthDeclined_noUnitSet_realRests() = runTest {
        state.value = SessionState.Welcome

        setup.run(TestSetupRequest())

        verify { rest.save(null) }
        coVerify { profiles.recordHealthConsent("guest-1", granted = false, confirmAge = false) }
        coVerify(exactly = 0) { profiles.setWeightUnit(any(), any()) }
    }

    @Test
    fun given_theAppStillLoading_when_run_then_itWaitsForTheWelcomePages() = runTest {
        val running = async { setup.run(TestSetupRequest()) }
        yield()

        verify(exactly = 0) { session.getStarted() }
        assertFalse(running.isCompleted)
        state.value = SessionState.Welcome
        running.await()
        verify { session.getStarted() }
    }

    @Test
    fun given_anEmailAccount_when_run_then_signsInLikeSignIn_noGuestNoOnboarding_unitSet() = runTest {
        state.value = SessionState.Welcome
        coEvery { auth.signInWithEmail("a@x.com", "secret123") } returns AuthOutcome.Success(account)
        coEvery { session.onSignedIn(account) } answers {
            state.value = ready
            ApiResult.Ok(mockk())
        }

        setup.run(TestSetupRequest(units = "kg", email = "a@x.com", password = "secret123"))

        coVerifyOrder {
            auth.signInWithEmail("a@x.com", "secret123")
            session.onSignedIn(account)
            profiles.setWeightUnit("acct-1", "kg")
        }
        verify(exactly = 0) { session.getStarted() }
        coVerify(exactly = 0) { profiles.saveProfile(any(), any(), any()) }
        coVerify(exactly = 0) { profiles.recordHealthConsent(any(), any(), any()) }
    }

    @Test
    fun given_wrongPassword_when_run_then_itFails() = runTest {
        state.value = SessionState.Welcome
        coEvery { auth.signInWithEmail(any(), any()) } returns AuthOutcome.InvalidCredentials

        assertFailsWith<IllegalStateException> { setup.run(TestSetupRequest(email = "a@x.com", password = "nope")) }
        coVerify(exactly = 0) { session.onSignedIn(any()) }
    }

    @Test
    fun given_signedInButNotInTheApp_when_run_then_itFails() = runTest {
        state.value = SessionState.Welcome
        coEvery { auth.signInWithEmail(any(), any()) } returns AuthOutcome.Success(account)
        coEvery { session.onSignedIn(account) } answers {
            state.value = SessionState.NeedsConsent("acct-1", "a@x.com", "password")
            ApiResult.Ok(mockk())
        }

        assertFailsWith<IllegalStateException> {
            setup.run(TestSetupRequest(email = "a@x.com", password = "secret123"))
        }
    }

    @Test
    fun given_onboardingNotSaved_when_run_then_itFails() = runTest {
        state.value = SessionState.Welcome
        coEvery { profiles.saveProfile(any(), any(), any()) } returns ProfileSaveResult.NeedsHealthConsent

        assertFailsWith<IllegalStateException> { setup.run(TestSetupRequest(units = "kg")) }
        coVerify(exactly = 0) { profiles.setWeightUnit(any(), any()) }
    }
}
