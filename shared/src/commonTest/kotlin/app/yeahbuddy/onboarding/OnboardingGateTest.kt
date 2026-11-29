// When the root shows onboarding instead of the app, and when it shows the health re-consent prompt.
package app.yeahbuddy.onboarding

import app.yeahbuddy.auth.AuthOutcome
import app.yeahbuddy.auth.AuthUser
import app.yeahbuddy.model.account.AuthProvider
import app.yeahbuddy.model.account.ProfileDto
import app.yeahbuddy.profile.HealthConsentState
import app.yeahbuddy.security.SecureKeys
import app.yeahbuddy.session.SessionState
import app.yeahbuddy.testing.FakeBackend
import app.yeahbuddy.testing.ProfileTestGraph
import app.yeahbuddy.testing.ProfileTestGraph.Companion.OLD_HEALTH_VERSION
import app.yeahbuddy.testing.awaitUntil
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class OnboardingGateTest {

    private val u1 = AuthUser("u1", AuthProvider.GOOGLE, "sam@example.test")

    @Test
    fun given_offlineGetStarted_when_ready_then_onboardingShows() = runTest {
        val graph = ProfileTestGraph()
        graph.auth.auth.anonymousOutcome = AuthOutcome.Offline
        val profiles = graph.repository(backgroundScope)
        val session = graph.session(backgroundScope, profiles)
        val gate = graph.gate(backgroundScope, session, profiles)
        session.state.first { it == SessionState.Welcome }
        assertFalse(gate.needsOnboarding.value)

        session.getStarted()

        assertTrue(gate.needsOnboarding.first { it }) // only this phone's "Get started" knows
    }

    @Test
    fun given_returningUserWhoFinished_when_synced_then_noOnboarding() = runTest {
        val graph = ProfileTestGraph(u1)
        graph.auth.consentGiven("u1")
        graph.backend.me = graph.backend.me.copy(profile = ProfileDto(onboardingCompletedAt = FakeBackend.created))
        val profiles = graph.repository(backgroundScope)
        val session = graph.session(backgroundScope, profiles)
        val gate = graph.gate(backgroundScope, session, profiles)

        awaitUntil { profiles.snapshot.value.onboardingDone == true }
        runCurrent()

        assertFalse(gate.needsOnboarding.value)
    }

    @Test
    fun given_accountWithAnEmptyProfile_when_serverAnswered_then_onboardingShows() = runTest {
        val graph = ProfileTestGraph(u1)
        graph.auth.consentGiven("u1")
        val profiles = graph.repository(backgroundScope)
        val session = graph.session(backgroundScope, profiles)
        val gate = graph.gate(backgroundScope, session, profiles)

        assertTrue(gate.needsOnboarding.first { it })
        assertFalse(graph.auth.settings.onboardingPending) // decided by the server's answer, not a local flag
    }

    @Test
    fun given_aLocalGuestsUnfinishedOnboarding_when_anAccountIsOpen_then_itDoesNotCountForThem() = runTest {
        // A cache without an owner is a local guest's: it counts for that guest only, never for an account.
        val graph = ProfileTestGraph(u1)
        graph.auth.consentGiven("u1")
        graph.auth.secureStore.write(SecureKeys.user("profile"), """{"owner":null,"onboardingDone":false}""")
        graph.backend.offlineNext("POST /v1/me")
        val profiles = graph.repository(backgroundScope)
        val session = graph.session(backgroundScope, profiles)
        val gate = graph.gate(backgroundScope, session, profiles)

        session.state.first { it is SessionState.Ready }
        awaitUntil { "POST /v1/me" in graph.backend.routes() && profiles.snapshot.value.onboardingDone == false }
        runCurrent()

        assertFalse(gate.needsOnboarding.value)
    }

    @Test
    fun given_returningUserOfflineWithNothingKnown_when_started_then_noOnboarding() = runTest {
        val graph = ProfileTestGraph(u1)
        graph.auth.consentGiven("u1")
        graph.backend.offlineNext("POST /v1/me")
        val profiles = graph.repository(backgroundScope)
        val session = graph.session(backgroundScope, profiles)
        val gate = graph.gate(backgroundScope, session, profiles)

        session.state.first { it is SessionState.Ready }
        awaitUntil { "POST /v1/me" in graph.backend.routes() }
        runCurrent()

        assertFalse(gate.needsOnboarding.value) // unknown never blocks the app
    }

    @Test
    fun given_anOlderHealthTextAgreed_when_synced_then_reconsentPromptOnce_untilDismissed() = runTest {
        val graph = ProfileTestGraph(u1)
        graph.auth.consentGiven("u1")
        graph.serverHasHealthConsent(version = OLD_HEALTH_VERSION)
        graph.backend.me = graph.backend.me.copy(profile = ProfileDto(onboardingCompletedAt = FakeBackend.created))
        val profiles = graph.repository(backgroundScope)
        val session = graph.session(backgroundScope, profiles)
        val gate = graph.gate(backgroundScope, session, profiles)

        assertTrue(gate.showReconsentPrompt.first { it })
        gate.dismissReconsent()

        assertFalse(gate.showReconsentPrompt.first { !it })
        assertEquals(HealthConsentState.NEEDS_RECONSENT, profiles.snapshot.value.healthConsent)
    }
}
