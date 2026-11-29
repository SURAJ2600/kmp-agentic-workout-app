// ConsentStore (the "One last step" screen) with the real SessionStore over fakes: the ticks, Continue, the links.
package app.yeahbuddy.auth

import app.yeahbuddy.account.SignUpConsents
import app.yeahbuddy.model.account.AuthProvider
import app.yeahbuddy.network.ApiResult
import app.yeahbuddy.network.AppError
import app.yeahbuddy.session.SessionState
import app.yeahbuddy.session.SessionStore
import app.yeahbuddy.testing.AuthTestGraph
import app.yeahbuddy.testing.FakeConfigRepository
import app.yeahbuddy.testing.awaitUntil
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ConsentStoreTest {

    private val graph = AuthTestGraph(user = AuthUser("u1", AuthProvider.GOOGLE, "sam@example.test"))
    private val config = FakeConfigRepository()

    /** A new account on the consent step. */
    private suspend fun TestScope.onConsentStep(): Pair<SessionStore, ConsentStore> {
        val session = graph.session(backgroundScope)
        session.state.first { it is SessionState.NeedsConsent }
        return session to ConsentStore(session, config, backgroundScope)
    }

    @Test
    fun given_requiredTicks_when_changed_then_continueIsEnabledOnlyWithBoth_andMarketingNeverPreTicked() = runTest {
        val (_, store) = onConsentStep()

        assertFalse(store.state.value.canContinue)
        assertFalse(store.state.value.marketingOptIn)
        store.onAgeConfirmedChange(true)
        assertFalse(store.state.value.canContinue)
        store.onTermsAcceptedChange(true)
        assertTrue(store.state.value.canContinue)
        store.onMarketingOptInChange(true) // optional: changes nothing about Continue
        store.onAgeConfirmedChange(false)
        assertFalse(store.state.value.canContinue)
    }

    @Test
    fun given_aMissingTick_when_accept_then_nothingIsRecorded() = runTest {
        val (session, store) = onConsentStep()
        store.onTermsAcceptedChange(true)

        store.accept()

        assertFalse(store.state.value.busy)
        assertIs<SessionState.NeedsConsent>(session.state.value)
        assertEquals(emptyList(), graph.settings.pendingConsents("u1"))
    }

    @Test
    fun given_bothTicksAndMarketing_when_accept_then_ready_withTheChosenConsents() = runTest {
        val (session, store) = onConsentStep()
        store.onAgeConfirmedChange(true)
        store.onTermsAcceptedChange(true)
        store.onMarketingOptInChange(true)

        store.accept()

        assertEquals("u1", (session.state.first { it is SessionState.Ready } as SessionState.Ready).uid)
        assertFalse(store.state.first { !it.busy }.busy)
        assertTrue(SignUpConsents.areGiven(graph.backend.consents))
        assertTrue("marketing_email" in graph.backend.bodiesOf("PUT /v1/me/consents").single())
    }

    @Test
    fun given_config_when_created_then_policyLinksFromIt_orNoneWhenItFails() = runTest {
        val (session, store) = onConsentStep()
        assertEquals(PolicyLinks(terms = "t", privacy = "p"), store.state.first { it.links != null }.links)

        config.next = ApiResult.Failure(AppError.Offline)
        val offline = ConsentStore(session, config, backgroundScope)
        awaitUntil { config.calls == 2 }
        assertNull(offline.state.value.links)
    }
}
