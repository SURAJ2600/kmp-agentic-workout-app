// M04: Swift entry points for onboarding and the Profile tab, next to IosDependencies (kept separate so that object
// stays small and other milestones don't edit the same lines). Swift: `IosProfileDependencies.shared.onboardingGate()`.
package app.repcoach.di

import app.repcoach.onboarding.OnboardingGate
import app.repcoach.onboarding.OnboardingStore
import app.repcoach.privacy.PrivacyStore
import app.repcoach.profile.HealthConsentStore
import app.repcoach.profile.ProfileRepository
import app.repcoach.profile.ProfileStore
import app.repcoach.settings.AppearanceStore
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
