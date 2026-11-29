// s-consent: when the "I'm 16 or older" box shows, and what each button records (or doesn't, on a re-consent).
package app.yeahbuddy.profile

import app.yeahbuddy.account.PolicyVersions
import app.yeahbuddy.auth.AuthUser
import app.yeahbuddy.model.account.AuthProvider
import app.yeahbuddy.model.account.ConsentDto
import app.yeahbuddy.model.account.ConsentKinds
import app.yeahbuddy.model.account.ConsentUpdateRequest
import app.yeahbuddy.model.account.ProfileDto
import app.yeahbuddy.testing.FakeBackend
import app.yeahbuddy.testing.ProfileTestGraph
import app.yeahbuddy.testing.ProfileTestGraph.Companion.OLD_HEALTH_VERSION
import app.yeahbuddy.testing.awaitUntil
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HealthConsentStoreTest {

    private val u1 = AuthUser("u1", AuthProvider.GOOGLE, "sam@example.test")
    private val graph = ProfileTestGraph(u1)
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun given_accountThatConfirmedItsAgeAtSignUp_when_shown_then_noAgeBox_andAgreeRecordsOnlyHealth() = runTest {
        graph.auth.consentGiven("u1")
        // Sign-up stored "I'm 16 or older": the server accepts the health grant on its own (it checks that row).
        graph.backend.consents += ConsentDto(ConsentKinds.AGE_CONFIRMED, true, PolicyVersions.AGE, FakeBackend.created)
        val profiles = graph.repository(backgroundScope)
        val session = graph.session(backgroundScope, profiles)
        graph.awaitSynced(profiles, "u1")
        val store = graph.healthConsent(
            backgroundScope,
            session,
            profiles,
            graph.gate(backgroundScope, session, profiles),
        )
        assertFalse(store.state.value.showAgeCheck)
        assertTrue(store.state.value.canAgree)

        store.agree()

        assertEquals(HealthConsentEvent.Agreed, store.events.first())
        awaitUntil { graph.backend.healthCurrent() }
        val sent = json.decodeFromString<ConsentUpdateRequest>(graph.backend.bodiesOf("PUT /v1/me/consents").last())
        assertEquals(listOf(ConsentKinds.HEALTH_AI), sent.items.map { it.kind })
        assertEquals(HealthConsentState.GRANTED, profiles.snapshot.value.healthConsent)
    }

    @Test
    fun given_reconsentPrompt_when_notNow_then_nothingRecorded_nothingWiped_andNotAskedAgainThisRun() = runTest {
        graph.auth.consentGiven("u1")
        graph.serverHasHealthConsent(version = OLD_HEALTH_VERSION)
        graph.backend.me = graph.backend.me.copy(
            profile = ProfileDto(weightKg = 80.0, onboardingCompletedAt = FakeBackend.created),
        )
        val profiles = graph.repository(backgroundScope)
        val session = graph.session(backgroundScope, profiles)
        val gate = graph.gate(backgroundScope, session, profiles)
        gate.showReconsentPrompt.first { it }
        val store = graph.healthConsent(backgroundScope, session, profiles, gate)
        assertTrue(store.state.value.isReconsent)

        store.notNow()

        assertEquals(HealthConsentEvent.NotNow, store.events.first())
        assertFalse(gate.showReconsentPrompt.first { !it })
        assertFalse("PUT /v1/me/consents" in graph.backend.routes())
        assertEquals(80.0, graph.backend.me.profile.weightKg)
        assertEquals(HealthConsentState.NEEDS_RECONSENT, profiles.snapshot.value.healthConsent)
    }

    @Test
    fun given_theHistoryCouldNotBeRead_when_notNow_then_nothingIsRecorded_andTheServersDataStays() = runTest {
        // Fresh install; the account agreed to an older text on another phone, so the server keeps its data. The
        // server says "not current" and GET /v1/me/consents fails: this phone can't tell "never asked" from that.
        graph.auth.consentGiven("u1")
        graph.serverHasHealthConsent(version = OLD_HEALTH_VERSION)
        graph.backend.me = graph.backend.me.copy(profile = ProfileDto(weightKg = 80.0))
        graph.backend.failNext("GET /v1/me/consents", HttpStatusCode.InternalServerError)
        val profiles = graph.repository(backgroundScope)
        val session = graph.session(backgroundScope, profiles)
        awaitUntil { "GET /v1/me/consents" in graph.backend.routes() }
        profiles.flush("u1") // the history read finished (and failed)
        val store = graph.healthConsent(
            backgroundScope,
            session,
            profiles,
            graph.gate(backgroundScope, session, profiles),
        )

        store.notNow()

        assertEquals(HealthConsentEvent.NotNow, store.events.first())
        runCurrent()
        profiles.flush("u1") // anything recorded would be uploaded by now
        assertFalse("PUT /v1/me/consents" in graph.backend.routes(), "${graph.backend.routes()}")
        assertEquals(80.0, graph.backend.me.profile.weightKg) // not wiped
        assertEquals(HealthConsentState.UNKNOWN, profiles.snapshot.value.healthConsent)
    }

    @Test
    fun given_neverAsked_when_notNow_then_aNoIsRecorded() = runTest {
        graph.auth.consentGiven("u1")
        val profiles = graph.repository(backgroundScope)
        val session = graph.session(backgroundScope, profiles)
        graph.awaitSynced(profiles, "u1")
        val store = graph.healthConsent(
            backgroundScope,
            session,
            profiles,
            graph.gate(backgroundScope, session, profiles),
        )

        store.notNow()

        assertEquals(HealthConsentEvent.NotNow, store.events.first())
        awaitUntil { "PUT /v1/me/consents" in graph.backend.routes() }
        val sent = json.decodeFromString<ConsentUpdateRequest>(graph.backend.bodiesOf("PUT /v1/me/consents").single())
        assertEquals(listOf(ConsentKinds.HEALTH_AI to false), sent.items.map { it.kind to it.granted })
        assertEquals(HealthConsentState.DECLINED, profiles.snapshot.value.healthConsent)
    }
}
