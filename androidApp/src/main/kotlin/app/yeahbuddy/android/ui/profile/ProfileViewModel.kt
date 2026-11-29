// Android ViewModel around the shared ProfileStore (s-profile, s-account, Training, s-privacy) and the app-wide
// AppearanceStore. It is also the home of the ViewModel of the health-consent screen that Profile opens (before body
// stats, or to turn AI use back on): that screen gets its own ViewModelStore, kept across rotation and cleared when
// it closes, so it opens unticked next time (the same pattern as RootViewModel's auth screens). M11: Profile ›
// Memory gets one the same way, so the viewer reads the list afresh each time it opens. M10 follow-up: so does
// Profile › Coach ("Edit companion"), so it shows the saved coach each time it opens.
// M17: so does Privacy & data (it reads the export's state afresh).
package app.yeahbuddy.android.ui.profile

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewModelScope
import app.yeahbuddy.companion.CompanionRepository
import app.yeahbuddy.memory.MemoryRepository
import app.yeahbuddy.platform.CurrentYear
import app.yeahbuddy.profile.ProfileEvent
import app.yeahbuddy.profile.ProfileRepository
import app.yeahbuddy.profile.ProfileStore
import app.yeahbuddy.profile.ProfileUiState
import app.yeahbuddy.profile.TrainingSettings
import app.yeahbuddy.session.SessionStore
import app.yeahbuddy.settings.Appearance
import app.yeahbuddy.settings.AppearanceStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

@Suppress("TooManyFunctions") // one forwarder per store intent
class ProfileViewModel(
    session: SessionStore,
    profiles: ProfileRepository,
    currentYear: CurrentYear,
    private val appearanceStore: AppearanceStore,
    memory: MemoryRepository,
    companion: CompanionRepository,
) : ViewModel() {
    private val store = ProfileStore(
        session,
        profiles,
        currentYear,
        viewModelScope,
        memory,
        coach = companion::cachedCompanion,
        coachStyle = companion::cachedPersonaName,
        loadCoachStyle = { companion.personas() },
    )

    val state: StateFlow<ProfileUiState> = store.state
    val events: Flow<ProfileEvent> = store.events
    val appearance: StateFlow<Appearance> = appearanceStore.appearance

    private var consentOwner: ViewModelStoreOwner? = null
    private var memoryOwner: ViewModelStoreOwner? = null
    private var privacyOwner: ViewModelStoreOwner? = null
    private var coachOwner: ViewModelStoreOwner? = null

    fun onWeightUnitChange(units: String) = store.onWeightUnitChange(units)

    fun onHeightUnitChange(unit: String) = store.onHeightUnitChange(unit)

    fun onAppearanceChange(appearance: Appearance) = appearanceStore.setAppearance(appearance)

    fun onBodyStatsOpened() = store.onBodyStatsOpened()

    /** The Profile tab is shown (again): coach row and Memory count read afresh. */
    fun onShown() = store.onShown()

    fun saveTraining(training: TrainingSettings) = store.saveTraining(training)

    fun saveBodyStats(heightCm: Double?, weightKg: Double?, age: Int?, sex: String?) =
        store.saveBodyStats(heightCm, weightKg, age, sex)

    /** The ViewModel home of the open health-consent screen (created on first use). */
    fun consentOwner(): ViewModelStoreOwner = consentOwner ?: ScreenViewModels().also { consentOwner = it }

    /** The health-consent screen closed: drop its ViewModel. */
    fun consentClosed() {
        consentOwner?.viewModelStore?.clear()
        consentOwner = null
    }

    /** The ViewModel home of the open Memory viewer (created on first use). */
    fun memoryOwner(): ViewModelStoreOwner = memoryOwner ?: ScreenViewModels().also { memoryOwner = it }

    /** The Memory viewer closed: drop its ViewModel and count the row again (it may have deleted some). */
    fun memoryClosed() {
        memoryOwner?.viewModelStore?.clear()
        memoryOwner = null
        store.refreshMemory()
    }

    /** The ViewModel home of the open Privacy & data screen (created on first use). */
    fun privacyOwner(): ViewModelStoreOwner = privacyOwner ?: ScreenViewModels().also { privacyOwner = it }

    /** Privacy & data closed: drop its ViewModel (and its store), so it reads the export afresh next time. */
    fun privacyClosed() {
        privacyOwner?.viewModelStore?.clear()
        privacyOwner = null
    }

    /** The ViewModel home of the open "Edit companion" (created on first use). */
    fun coachOwner(): ViewModelStoreOwner = coachOwner ?: ScreenViewModels().also { coachOwner = it }

    /** "Edit companion" closed (saved or not): drop its ViewModel and read the Coach row again. */
    fun coachClosed() {
        coachOwner?.viewModelStore?.clear()
        coachOwner = null
        store.refreshCoach()
    }

    override fun onCleared() {
        consentClosed()
        memoryOwner?.viewModelStore?.clear()
        privacyClosed()
        coachOwner?.viewModelStore?.clear()
    }

    private class ScreenViewModels : ViewModelStoreOwner {
        override val viewModelStore = ViewModelStore()
    }
}
