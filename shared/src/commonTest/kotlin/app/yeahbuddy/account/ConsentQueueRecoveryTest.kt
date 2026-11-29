// M17 S5 (M04 handover): a consent the server refuses for good must never jam the queue. A 403 on a queued health_ai
// grant drops that grant and the rest still goes; a 400 drops the batch; offline keeps everything. Through the profile
// repository the refused grant also leaves its own upload (else every flush queues it again), and the switch shows
// the server's history afterwards.
package app.yeahbuddy.account

import app.yeahbuddy.auth.AuthUser
import app.yeahbuddy.model.account.AuthProvider
import app.yeahbuddy.model.account.ConsentKinds
import app.yeahbuddy.model.account.ConsentUpdateItem
import app.yeahbuddy.model.account.ConsentUpdateRequest
import app.yeahbuddy.network.ApiResult
import app.yeahbuddy.network.AppError
import app.yeahbuddy.profile.HealthConsentState
import app.yeahbuddy.testing.AuthTestGraph
import app.yeahbuddy.testing.FakeBackend
import app.yeahbuddy.testing.ProfileTestGraph
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals

class ConsentQueueRecoveryTest {
    private val graph = AuthTestGraph(AuthUser("u1", AuthProvider.GOOGLE, "sam@example.test"), unconfined = true)

    // The fake server, like the real one, refuses a health_ai grant without age_confirmed (403 consent_required).
    private val healthGrant = ConsentUpdateItem(ConsentKinds.HEALTH_AI, true, PolicyVersions.HEALTH_AI)
    private val analytics = ConsentUpdateItem(ConsentKinds.ANALYTICS, true, PolicyVersions.ANALYTICS)

    private fun sentBatches() =
        graph.backend.bodiesOf("PUT /v1/me/consents").map { Json.decodeFromString<ConsentUpdateRequest>(it).items }

    @Test
    fun given_aQueuedHealthGrantTheServerRefuses_when_sent_then_itIsDropped_andTheRestStillGoes() = runTest {
        graph.account.queueConsents("u1", listOf(healthGrant, analytics))

        val result = graph.account.sendPendingConsents("u1")

        assertEquals(403, ((result as ApiResult.Failure).error as AppError.Api).httpStatus)
        assertEquals(listOf(listOf(healthGrant, analytics), listOf(analytics)), sentBatches())
        assertEquals(emptyList(), graph.account.queuedConsents("u1"))
        assertEquals(listOf(ConsentKinds.ANALYTICS), graph.backend.consents.map { it.kind })

        graph.account.sendPendingConsents("u1") // nothing jams: no request at all
        assertEquals(2, sentBatches().size)
    }

    @Test
    fun given_aBatchTheServerCallsInvalid_when_sent_then_theBatchIsDropped() = runTest {
        graph.backend.failNext(
            "PUT /v1/me/consents",
            HttpStatusCode.BadRequest,
            FakeBackend.errorJson("validation_failed"),
        )
        graph.account.queueConsents("u1", listOf(analytics))

        graph.account.sendPendingConsents("u1")

        assertEquals(emptyList(), graph.account.queuedConsents("u1"))
    }

    @Test
    fun given_offlineOrAServerError_when_sent_then_everythingIsKeptForTheNextTry() = runTest {
        graph.backend.offlineNext("PUT /v1/me/consents")
        graph.backend.failNext("PUT /v1/me/consents", HttpStatusCode.InternalServerError)
        graph.account.queueConsents("u1", listOf(healthGrant, analytics))

        graph.account.sendPendingConsents("u1")
        graph.account.sendPendingConsents("u1")

        assertEquals(listOf(healthGrant, analytics), graph.account.queuedConsents("u1"))
    }

    @Test
    fun given_theProfileQueuedARefusedHealthGrant_when_flushed_then_itLeavesTheUpload_andTheHistoryDecides() = runTest {
        val profileGraph = ProfileTestGraph(AuthUser("u1", AuthProvider.GOOGLE, "sam@example.test"), unconfined = true)
        profileGraph.auth.consentGiven("u1")
        val profiles = profileGraph.repository(backgroundScope)
        profileGraph.session(backgroundScope, profiles)
        runCurrent()

        profiles.recordHealthConsent("u1", granted = true, confirmAge = false) // no age on record: refused
        runCurrent()
        profiles.flush("u1")

        val puts = profileGraph.backend.routes().count { it == "PUT /v1/me/consents" }
        assertEquals(1, puts)
        assertEquals(emptyList(), profileGraph.auth.account.queuedConsents("u1"))
        assertEquals(HealthConsentState.NOT_ASKED, profiles.snapshot.value.healthConsent) // re-read: never granted
        profiles.flush("u1")
        assertEquals(puts, profileGraph.backend.routes().count { it == "PUT /v1/me/consents" }) // no jam
    }
}
