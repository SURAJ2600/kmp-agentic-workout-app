// RootViewModel = the session for the root screen + a home for each auth screen's ViewModels. MockK fakes the
// shared SessionStore (its own rules are tested in :shared); here we check forwarding and the screen stores.
package app.yeahbuddy.android.ui.root

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.CreationExtras
import app.yeahbuddy.config.AppEnvironment
import app.yeahbuddy.config.EnvName
import app.yeahbuddy.onboarding.OnboardingGate
import app.yeahbuddy.session.SessionState
import app.yeahbuddy.session.SessionStore
import io.mockk.coVerify
import io.mockk.every
import io.mockk.justRun
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.reflect.KClass
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlin.test.assertTrue

class RootViewModelTest {

    private val sessionState = MutableStateFlow<SessionState>(SessionState.Welcome)
    private val session = mockk<SessionStore>(relaxUnitFun = true) {
        every { state } returns sessionState
        every { welcomeNotice } returns MutableStateFlow(null) // M17
        justRun { getStarted() }
        justRun { retry() }
    }

    private val needsOnboarding = MutableStateFlow(false)
    private val reconsent = MutableStateFlow(false)
    private val gate = mockk<OnboardingGate>(relaxUnitFun = true) {
        every { needsOnboarding } returns this@RootViewModelTest.needsOnboarding
        every { showReconsentPrompt } returns reconsent
    }

    private val main: TestDispatcher = StandardTestDispatcher()

    @BeforeTest
    fun setUp() = Dispatchers.setMain(main)

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private fun env(name: EnvName) = AppEnvironment(name, "http://10.0.2.2:8080/", sentryDsn = "", appVersion = "0.1.0")

    private fun viewModel(name: EnvName = EnvName.DEV) = RootViewModel(session, env(name), gate)

    /** Stands in for an auth screen's ViewModel, to see when its store is cleared. */
    class Probe : ViewModel() {
        var cleared = false

        override fun onCleared() {
            cleared = true
        }
    }

    private fun RootViewModel.probeIn(key: String): Probe = ViewModelProvider.create(screenOwner(key))[Probe::class]

    @Test
    fun given_session_when_itChanges_then_stateFollows() {
        val viewModel = viewModel()
        assertEquals(SessionState.Welcome, viewModel.state.value)

        val ready = SessionState.Ready(uid = "u1", isGuest = true, email = null, provider = "anonymous")
        sessionState.value = ready

        assertEquals(ready, viewModel.state.value)
    }

    @Test
    fun given_devBuild_when_created_then_uidShown_andHiddenElsewhere() {
        assertTrue(viewModel(EnvName.DEV).showUid)
        assertFalse(viewModel(EnvName.STAGING).showUid)
        assertFalse(viewModel(EnvName.PROD).showUid)
    }

    @Test
    fun given_intents_when_called_then_forwardedToSession() = runTest(main) {
        val viewModel = viewModel()

        viewModel.getStarted()
        viewModel.retry()
        viewModel.startOver()
        advanceUntilIdle()

        verify { session.dismissWelcomeNotice() } // M17: Get started leaves the welcome pages, so the notice was seen
        verify { session.getStarted() }
        verify { session.retry() }
        coVerify(exactly = 1) { session.startOver() }
    }

    @Test
    fun given_screen_when_ownerAskedTwice_then_sameViewModelKept() {
        val viewModel = viewModel()

        val first = viewModel.probeIn("SIGN_IN")
        val again = viewModel.probeIn("SIGN_IN")

        assertSame(first, again) // survives recomposition / rotation while the screen is open
        assertNotSame(first, viewModel.probeIn("CREATE_ACCOUNT")) // each screen has its own
    }

    @Test
    fun given_openScreen_when_closed_then_itsViewModelsClearedAndReopenStartsFresh() {
        val viewModel = viewModel()
        val signIn = viewModel.probeIn("SIGN_IN")
        val sheet = viewModel.probeIn("save_progress_sheet")

        viewModel.screenClosed("SIGN_IN")

        assertTrue(signIn.cleared)
        assertFalse(sheet.cleared) // other screens are untouched
        assertNotSame(signIn, viewModel.probeIn("SIGN_IN"))
    }

    @Test
    fun given_unknownScreen_when_closed_then_nothingHappens() {
        viewModel().screenClosed("NEVER_OPENED") // no crash
    }

    @Test
    fun given_openScreens_when_rootCleared_then_allTheirViewModelsCleared() {
        val owner = object : ViewModelStoreOwner {
            override val viewModelStore = ViewModelStore()
        }
        val viewModel = ViewModelProvider.create(
            owner,
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: KClass<T>, extras: CreationExtras): T = viewModel() as T
            },
        )[RootViewModel::class]
        val signIn = viewModel.probeIn("SIGN_IN")
        val create = viewModel.probeIn("CREATE_ACCOUNT")

        owner.viewModelStore.clear() // what happens when the Activity finishes for good

        assertTrue(signIn.cleared)
        assertTrue(create.cleared)
    }

    @Test
    fun given_gate_when_itChanges_then_onboardingAndPromptFollow_andBackDismissesPrompt() {
        val viewModel = viewModel()

        needsOnboarding.value = true
        reconsent.value = true
        assertTrue(viewModel.needsOnboarding.value)
        assertTrue(viewModel.showReconsentPrompt.value)

        viewModel.dismissReconsent()
        verify { gate.dismissReconsent() }
    }

    @Test
    fun given_onboardingOpen_when_gateTurnsOff_then_itsViewModelsCleared() = runTest(main) {
        needsOnboarding.value = true
        val viewModel = viewModel()
        advanceUntilIdle()
        val probe = viewModel.probeIn(RootViewModel.ONBOARDING)

        needsOnboarding.value = false
        advanceUntilIdle()

        assertTrue(probe.cleared)
        assertNotSame(probe, viewModel.probeIn(RootViewModel.ONBOARDING))
    }
}
