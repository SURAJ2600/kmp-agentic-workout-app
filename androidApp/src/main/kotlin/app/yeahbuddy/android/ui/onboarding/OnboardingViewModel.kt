// Android ViewModel around the shared OnboardingStore (the 6 setup questions + the health-consent step). The store
// keeps the answers in memory and saves them all on Finish; viewModelScope cancels its work when onboarding ends.
// Rotation keeps the answers (the ViewModel survives it); process death starts again at question 1 (plan default 10).
package app.yeahbuddy.android.ui.onboarding

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.yeahbuddy.onboarding.OnboardingEvent
import app.yeahbuddy.onboarding.OnboardingStore
import app.yeahbuddy.onboarding.OnboardingUiState
import app.yeahbuddy.platform.CurrentYear
import app.yeahbuddy.profile.ProfileRepository
import app.yeahbuddy.session.SessionState
import app.yeahbuddy.session.SessionStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlin.time.Clock

@Suppress("TooManyFunctions") // one forwarder per store intent
class OnboardingViewModel(
    private val session: SessionStore,
    private val profiles: ProfileRepository,
    clock: Clock,
    currentYear: CurrentYear,
) : ViewModel() {
    private val store = OnboardingStore(session, profiles, clock, currentYear, viewModelScope)

    val state: StateFlow<OnboardingUiState> = store.state
    val events: Flow<OnboardingEvent> = store.events

    fun onGoalSelected(goal: String) = store.onGoalSelected(goal)

    fun onExperienceSelected(experience: String) = store.onExperienceSelected(experience)

    fun onDaysPerWeekChange(days: Int) = store.onDaysPerWeekChange(days)

    fun onTrainingDayToggle(day: Int) = store.onTrainingDayToggle(day)

    fun onSessionMinutesSelected(minutes: Int) = store.onSessionMinutesSelected(minutes)

    fun onLocationSelected(locationType: String) = store.onLocationSelected(locationType)

    fun onInjuryToggle(bodyArea: String, side: String?) = store.onInjuryToggle(bodyArea, side)

    fun onInjuryNoteChange(bodyArea: String, note: String) = store.onInjuryNoteChange(bodyArea, note)

    fun onHeightChange(heightCm: Double?) = store.onHeightChange(heightCm)

    fun onWeightChange(weightKg: Double?) = store.onWeightChange(weightKg)

    fun onAgeChange(age: Int?) = store.onAgeChange(age)

    fun onSexSelected(sex: String?) = store.onSexSelected(sex)

    /** s-body-stats › Units (kg / lb): the same app-wide choice as Profile › Account › Units. */
    fun onWeightUnitChange(units: String) {
        viewModelScope.launch { profiles.setWeightUnit((session.state.value as? SessionState.Ready)?.uid, units) }
    }

    fun next() = store.next()

    fun skip() = store.skip()

    fun back() = store.back()

    fun onHealthConsentAnswered(agreed: Boolean) = store.onHealthConsentAnswered(agreed)
}
