// DEV BUILDS ONLY (src/dev). The E2E shortcut: a guest with onboarding done, without the welcome pages, the six
// questions and the consent screen (≈ 30 s of taps per flow). It calls the same shared code the screens call, in the
// same order: Get started (SessionStore.getStarted), the health-consent answer, then onboarding's save with
// "onboarding done" (ProfileRepository.saveProfile, completesOnboarding = true), then the unit if one was asked for.
// The onboarding and auth flows keep tapping through the real screens; this is for flows testing what comes after.
// M06: with an email and password it signs in to that existing account instead, like Welcome › "I have an account" ›
// Sign in (AuthGateway, then SessionStore.onSignedIn): the "second phone" of the sync flows.
package app.yeahbuddy.android.testsetup

import android.content.Context
import app.yeahbuddy.auth.AuthGateway
import app.yeahbuddy.auth.AuthOutcome
import app.yeahbuddy.model.account.UpdateProfileRequest
import app.yeahbuddy.profile.ProfileRepository
import app.yeahbuddy.profile.ProfileSaveResult
import app.yeahbuddy.session.SessionState
import app.yeahbuddy.session.SessionStore
import app.yeahbuddy.workout.RestOverride
import kotlinx.coroutines.flow.first
import org.koin.core.module.Module
import org.koin.dsl.module
import kotlin.time.Clock

internal class TestSetup(
    private val session: SessionStore,
    private val auth: AuthGateway,
    private val profiles: ProfileRepository,
    private val rest: DevRestOverride,
    private val clock: Clock,
) {
    /** Needs a cleared app (Maestro `clearState`): waits for the welcome pages like a person would. */
    suspend fun run(request: TestSetupRequest) {
        session.state.first { it is SessionState.Welcome }
        rest.save(request.restSeconds)
        if (request.email != null) return signIn(request.email, request.password.orEmpty(), request.units)
        session.getStarted()
        val uid = (session.state.value as? SessionState.Ready)?.uid // null: the local guest (sign-in still running)
        profiles.recordHealthConsent(uid, granted = request.healthConsent, confirmAge = request.healthConsent)
        val saved = profiles.saveProfile(
            uid,
            UpdateProfileRequest(onboardingCompletedAt = clock.now()),
            completesOnboarding = true,
        )
        check(saved == ProfileSaveResult.Saved) { "onboarding not saved: $saved" }
        request.units?.let { profiles.setWeightUnit(uid, it) }
    }

    private suspend fun signIn(email: String, password: String, units: String?) {
        val outcome = auth.signInWithEmail(email, password)
        check(outcome is AuthOutcome.Success) { "sign-in failed: $outcome" }
        session.onSignedIn(outcome.user)
        val ready = session.state.value
        check(ready is SessionState.Ready) { "signed in but not in the app: $ready" }
        units?.let { profiles.setWeightUnit(ready.uid, it) }
    }

    companion object {
        /** Dev's Koin bindings for the shortcut (added by FlavorAuth.module). */
        fun module(context: Context): Module = module {
            single { DevRestOverride(context) }
            single<RestOverride> { get<DevRestOverride>() }
            factory { TestSetup(session = get(), auth = get(), profiles = get(), rest = get(), clock = get()) }
        }
    }
}
