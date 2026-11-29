// OnboardingViewModel wraps the shared OnboardingStore (its rules are tested in :shared). MockK stands in for the
// profile repository; here we check intents reach the store and the units choice reaches the repository.
package app.yeahbuddy.android.ui.onboarding

import app.yeahbuddy.model.account.AuthProvider
import app.yeahbuddy.model.account.Units
import app.yeahbuddy.onboarding.OnboardingStep
import app.yeahbuddy.profile.HeightUnits
import app.yeahbuddy.profile.ProfileRepository
import app.yeahbuddy.profile.ProfileSnapshot
import app.yeahbuddy.session.SessionState
import app.yeahbuddy.session.SessionStore
import io.mockk.coJustRun
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Clock

class OnboardingViewModelTest {

    private val dispatcher = StandardTestDispatcher()
    private val session = mockk<SessionStore> {
        every { state } returns
            MutableStateFlow(SessionState.Ready("u1", isGuest = true, email = null, provider = AuthProvider.ANONYMOUS))
    }
    private val profiles = mockk<ProfileRepository> {
        every { weightUnit } returns MutableStateFlow(Units.LB)
        every { heightUnit } returns MutableStateFlow(HeightUnits.FT_IN)
        every { snapshot } returns MutableStateFlow(ProfileSnapshot())
        coJustRun { setWeightUnit(any(), any()) }
    }

    @BeforeTest
    fun setUp() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private fun viewModel() = OnboardingViewModel(session, profiles, Clock.System, currentYear = { 2026 })

    @Test
    fun given_repositoryUnits_when_created_then_stateShowsThem() = runTest(dispatcher) {
        val viewModel = viewModel()
        advanceUntilIdle()

        assertEquals(Units.LB, viewModel.state.value.weightUnit)
        assertEquals(HeightUnits.FT_IN, viewModel.state.value.heightUnit)
    }

    @Test
    fun given_goalPicked_when_continue_then_storeMovesToExperience_andBackReturns() = runTest(dispatcher) {
        val viewModel = viewModel()

        viewModel.onGoalSelected("build_muscle")
        viewModel.next()
        assertEquals(OnboardingStep.EXPERIENCE, viewModel.state.value.step)
        assertEquals("build_muscle", viewModel.state.value.answers.goal)

        viewModel.back()
        assertEquals(OnboardingStep.GOAL, viewModel.state.value.step)
    }

    @Test
    fun given_bodyStats_when_unitsTapped_then_repositorySavesItForTheUser() = runTest(dispatcher) {
        val viewModel = viewModel()

        viewModel.onWeightUnitChange(Units.KG)
        advanceUntilIdle()

        coVerify { profiles.setWeightUnit("u1", Units.KG) }
    }
}
