// M04: Swift entry points for onboarding and the Profile tab, next to IosDependencies (kept separate so that object
// stays small and other milestones don't edit the same lines). Swift: `IosProfileDependencies.shared.onboardingGate()`.
package app.yeahbuddy.di

import app.yeahbuddy.onboarding.OnboardingGate
import app.yeahbuddy.onboarding.OnboardingStore
import app.yeahbuddy.privacy.PrivacyStore
import app.yeahbuddy.profile.HealthConsentStore
import app.yeahbuddy.profile.ProfileRepository
import app.yeahbuddy.profile.ProfileStore
import app.yeahbuddy.settings.AppearanceStore
import org.koin.core.component.KoinComponent
import org.koin.core.component.get

object IosProfileDependencies : KoinComponent {
    /** App-wide: whether to show onboarding instead of the app, and the health re-consent prompt. */
    fun onboardingGate(): OnboardingGate = get()

    /** App-wide: the profile cache (units, body stats, health consent state). */
    fun profileRepository(): ProfileRepository = get()

    /** App-wide: Profile › Appearance (System / Dark / Light). */
    fun appearanceStore(): AppearanceStore = get()

    /** A new store per onboarding run; call `close()` when onboarding goes away. */
    fun onboardingStore(): OnboardingStore = get()

    /** A new store per health-consent screen (s-consent); call `close()`. */
    fun healthConsentStore(): HealthConsentStore = get()

    /** A new store per Profile tab; call `close()`. */
    fun profileStore(): ProfileStore = get()

    /** M17: a new store per Privacy & data screen (s-privacy); call `close()`. */
    fun privacyStore(): PrivacyStore = get()
}
