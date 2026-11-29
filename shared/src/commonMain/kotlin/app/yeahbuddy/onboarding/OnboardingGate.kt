// Decides, at the root of both apps, whether to show onboarding instead of the app shell, and whether to show the
// health-consent prompt again after its text changed. A separate gate (not a new SessionState) so the session's
// security-sensitive states stay as they are. One instance for the whole app (Koin single).
package app.yeahbuddy.onboarding

import app.yeahbuddy.profile.HealthConsentState
import app.yeahbuddy.profile.ProfileRepository
import app.yeahbuddy.profile.ProfileSnapshot
import app.yeahbuddy.session.SessionState
import app.yeahbuddy.session.SessionStore
import app.yeahbuddy.settings.AppSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

class OnboardingGate(
    private val session: SessionStore,
    private val profiles: ProfileRepository,
    private val settings: AppSettings,
    scope: CoroutineScope = MainScope(),
) {
    private val reconsentDismissed = MutableStateFlow(false)

    /**
     * True while the app is open (Ready) and onboarding isn't finished: the server's answer decides when known
     * (a returning user who finished it never sees it again; an account with an empty profile onboards once);
     * offline with nothing known, only a "Get started" on this phone does. Unknown otherwise = false (never block).
     */
    val needsOnboarding: StateFlow<Boolean> = combine(session.state, profiles.snapshot, ::decide)
        .stateIn(scope, SharingStarted.Eagerly, decide(session.state.value, profiles.snapshot.value))

    /**
     * True when the user agreed to an older health text: show s-consent once per app open (dismissible), never
     * during onboarding. "Not now" calls [dismissReconsent] and records nothing.
     */
    val showReconsentPrompt: StateFlow<Boolean> =
        combine(needsOnboarding, session.state, profiles.snapshot, reconsentDismissed) {
                onboarding,
                state,
                snap,
                dismissed,
            ->
            !onboarding && !dismissed && state is SessionState.Ready && snap.belongsTo(state.uid, state.isGuest) &&
                snap.healthConsent == HealthConsentState.NEEDS_RECONSENT
        }.stateIn(scope, SharingStarted.Eagerly, false)

    /** "Not now" on the re-consent prompt: not again until the next app open. */
    fun dismissReconsent() {
        reconsentDismissed.value = true
    }

    private fun decide(state: SessionState, snapshot: ProfileSnapshot): Boolean {
        if (state !is SessionState.Ready) return false
        // A local guest's answers (no owner) count for its own guest account only; another account's never do.
        val done = snapshot.onboardingDone.takeIf { snapshot.belongsTo(state.uid, state.isGuest) }
        return done?.not() ?: settings.onboardingPending
    }
}
