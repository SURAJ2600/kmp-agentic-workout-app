// App-wide ViewModel for the root screen: who is using the app (the shared SessionStore) plus a small home for the
// ViewModels of the auth screens. Each auth screen gets its own ViewModelStore, kept across rotation (it lives
// here) and cleared when the screen closes, so reopening Sign in starts with an empty form. This is the part of
// Navigation Compose's back-stack entries that M02 needs, without adding the library for two screens.
package app.yeahbuddy.android.ui.root

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewModelScope
import app.yeahbuddy.config.AppEnvironment
import app.yeahbuddy.config.EnvName
import app.yeahbuddy.onboarding.OnboardingGate
import app.yeahbuddy.session.SessionState
import app.yeahbuddy.session.SessionStore
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

class RootViewModel(private val session: SessionStore, env: AppEnvironment, private val gate: OnboardingGate) :
    ViewModel() {
    val state: StateFlow<SessionState> = session.state

    // M04: onboarding instead of the tabs after "Get started", and the health-consent prompt after its text changed.
    val needsOnboarding: StateFlow<Boolean> = gate.needsOnboarding
    val showReconsentPrompt: StateFlow<Boolean> = gate.showReconsentPrompt

    /** Back on the re-consent prompt: like "Not now", not again until the next app open. */
    fun dismissReconsent() = gate.dismissReconsent()

    /** The Firebase UID line in Profile › Account: dev builds only (E2E reads it). */
    val showUid: Boolean = env.name == EnvName.DEV

    private val screens = mutableMapOf<String, ViewModelStoreOwner>()

    init {
        // M04: onboarding's and the re-consent prompt's ViewModels go when they are done, so answers start empty
        // next time.
        viewModelScope.launch { gate.needsOnboarding.collect { if (!it) screenClosed(ONBOARDING) } }
        viewModelScope.launch { gate.showReconsentPrompt.collect { if (!it) screenClosed(RECONSENT) } }
    }

    /** M17: "This account is being deleted. It'll be gone by …" on the welcome pages, once. */
    val welcomeNotice: StateFlow<String?> = session.welcomeNotice

    /** Leaving the welcome pages (Get started, or Sign in): the notice was seen. */
    fun dismissWelcomeNotice() = session.dismissWelcomeNotice()

    fun getStarted() {
        session.dismissWelcomeNotice()
        session.getStarted()
    }

    /** When the app comes back to the foreground: finish a guest sign-in or server sync that failed offline. */
    fun retry() = session.retry()

    /** "Please sign in again" › Start over (or Sign in, which then opens on top): back to the welcome pages. */
    fun startOver() {
        viewModelScope.launch { session.startOver() }
    }

    /** The ViewModel home of the auth screen [key] (created on first use). */
    fun screenOwner(key: String): ViewModelStoreOwner = screens.getOrPut(key) { ScreenViewModels() }

    /** The screen [key] closed: drop its ViewModels (their scopes cancel). */
    fun screenClosed(key: String) {
        screens.remove(key)?.viewModelStore?.clear()
    }

    override fun onCleared() {
        screens.values.forEach { it.viewModelStore.clear() }
        screens.clear()
    }

    companion object {
        /** [screenOwner] keys of the M04 screens the gate opens. */
        const val ONBOARDING = "onboarding"
        const val RECONSENT = "health_reconsent"
    }

    private class ScreenViewModels : ViewModelStoreOwner {
        override val viewModelStore = ViewModelStore()
    }
}
