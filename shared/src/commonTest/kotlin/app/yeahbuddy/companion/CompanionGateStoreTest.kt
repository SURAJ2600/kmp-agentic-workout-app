// What the Companion tab opens (M10 §4): guest, consent, setup, paused, unavailable, offline or the chat.
package app.yeahbuddy.companion

import app.yeahbuddy.model.account.AuthProvider
import app.yeahbuddy.model.account.CompanionDto
import app.yeahbuddy.model.companion.StreamErrorCode
import app.yeahbuddy.profile.HealthConsentState
import app.yeahbuddy.session.SessionState
import app.yeahbuddy.testing.FakeCompanionServer
import app.yeahbuddy.testing.FakeCompanionServer.Companion.json
import app.yeahbuddy.testing.FakeCompanionServer.Reply
import app.yeahbuddy.testing.TestClock
import com.russhwolf.settings.MapSettings
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class CompanionGateStoreTest {
    private val server = FakeCompanionServer()
    private val settings = MapSettings()
    private val repo = CompanionRepository(server.api(), settings, { "u1" }, TestClock())
    private val session = MutableStateFlow<SessionState>(account)
    private val consent = MutableStateFlow(HealthConsentState.GRANTED)
    private var flushes = 0

    private fun TestScope.gate(): CompanionGateStore =
        CompanionGateStore(repo, session, consent, consentFlush = { flushes++ }, scope = backgroundScope)
            .also { runCurrent() }

    @Test
    fun given_aGuest_when_opened_then_guest_andNothingIsAsked() = runTest {
        session.value = SessionState.Ready("g1", isGuest = true, email = null, provider = AuthProvider.ANONYMOUS)

        assertEquals(CompanionGate.Guest, gate().state.value)
        assertEquals(emptyList(), server.routes())
    }

    @Test
    fun given_noCurrentConsent_when_opened_then_needsConsent_untilItIsGiven() = runTest {
        consent.value = HealthConsentState.DECLINED
        val gate = gate()
        assertEquals(CompanionGate.NeedsConsent, gate.state.value)

        consent.value = HealthConsentState.GRANTED
        runCurrent()

        assertEquals(CompanionGate.NeedsSetup, gate.state.value)
    }

    @Test
    fun given_noCompanion_when_opened_then_setup_andAfterSavingRefreshOpensTheChat() = runTest {
        val gate = gate()
        assertEquals(CompanionGate.NeedsSetup, gate.state.value)

        server.companion = CompanionDto("Rex", "🦖", "p-coach", 50)
        gate.refresh()
        runCurrent()

        assertEquals(CompanionGate.Ready, gate.state.value)
    }

    @Test
    fun given_aServerWithoutM10_when_opened_then_unavailable() = runTest {
        server.on("GET /v1/companion/personas", json(HttpStatusCode.NotFound, "not_found"))

        assertEquals(CompanionGate.Unavailable(CompanionText.UNAVAILABLE), gate().state.value)
    }

    @Test
    fun given_noAccessBeforeM08_when_opened_then_unavailable() = runTest {
        server.on("GET /v1/companion", json(HttpStatusCode.PaymentRequired, StreamErrorCode.SUBSCRIPTION_REQUIRED))

        assertEquals(CompanionGate.Unavailable(CompanionText.UNAVAILABLE), gate().state.value)
    }

    @Test
    fun given_theKillSwitch_when_opened_then_paused() = runTest {
        server.on("GET /v1/companion", json(HttpStatusCode.ServiceUnavailable, StreamErrorCode.COMPANION_PAUSED))

        assertEquals(CompanionGate.Paused(CompanionText.paused("")), gate().state.value)
    }

    @Test
    fun given_aConsentStillQueued_when_theServerSays403_then_flushOnce_andAskAgain() = runTest {
        server.companion = CompanionDto("Rex", "🦖", "p-coach", 50)
        server.on("GET /v1/companion", json(HttpStatusCode.Forbidden, CompanionErrorCode.CONSENT_REQUIRED))

        assertEquals(CompanionGate.Ready, gate().state.value)
        assertEquals(1, flushes)
    }

    @Test
    fun given_theServerStillSays403AfterTheFlush_when_opened_then_needsConsent() = runTest {
        val refused = json(HttpStatusCode.Forbidden, CompanionErrorCode.CONSENT_REQUIRED)
        server.on("GET /v1/companion", refused, refused)

        assertEquals(CompanionGate.NeedsConsent, gate().state.value)
        assertEquals(1, flushes)
    }

    @Test
    fun given_offline_when_opened_then_offline_unlessACompanionIsCached() = runTest {
        server.on("GET /v1/companion", Reply.Offline)
        assertEquals(CompanionGate.Offline(CompanionText.offline("")), gate().state.value)

        server.companion = CompanionDto("Rex", "🦖", "p-coach", 50)
        repo.companion() // cached now
        server.on("GET /v1/companion", Reply.Offline)
        val gate = gate()

        assertEquals(CompanionGate.Ready, gate.state.value)
    }

    private companion object {
        val account = SessionState.Ready("u1", isGuest = false, email = "a@b.c", provider = AuthProvider.PASSWORD)
    }
}
