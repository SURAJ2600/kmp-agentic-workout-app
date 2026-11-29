// SessionStore with the real account repository over fakes (FakeAuthGateway + FakeBackend): which screen the
// app shows, the offline guest path, the server sync and the sign-out order.
package app.yeahbuddy.session

import app.yeahbuddy.account.PolicyVersions
import app.yeahbuddy.account.SignUpConsents
import app.yeahbuddy.auth.AuthOutcome
import app.yeahbuddy.auth.AuthUser
import app.yeahbuddy.model.account.AuthProvider
import app.yeahbuddy.model.account.ConsentDto
import app.yeahbuddy.model.account.ConsentKinds
import app.yeahbuddy.profile.ProfileSnapshot
import app.yeahbuddy.security.SecureKeys
import app.yeahbuddy.testing.AuthTestGraph
import app.yeahbuddy.testing.FakeBackend
import app.yeahbuddy.testing.ProfileTestGraph
import app.yeahbuddy.testing.awaitUntil
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

class SessionStoreTest {

    @Test
    fun given_aProfileUploadHangsAfterSync_when_signOut_then_itCompletes_andTheUploadWritesNothing() = runTest {
        // M04: the profile upload runs in the background, never inside the session's lock.
        val profileGraph = ProfileTestGraph(AuthUser("u1", AuthProvider.GOOGLE, "sam@example.test"))
        profileGraph.auth.consentGiven("u1")
        profileGraph.auth.secureStore.write(
            SecureKeys.user("profile_pending"),
            """{"owner":"u1","patch":{"goal":"general_fitness"}}""",
        )
        val release = profileGraph.backend.holdNext("PATCH /v1/me/profile")
        val profiles = profileGraph.repository(backgroundScope)
        val session = profileGraph.session(backgroundScope, profiles)
        awaitUntil { "PATCH /v1/me/profile" in profileGraph.backend.routes() }

        // Real time: the fake server answers on its own thread, so virtual time would time out at once.
        withContext(Dispatchers.Default) { withTimeout(5.seconds) { session.signOut() } }

        assertEquals(SessionState.Welcome, session.state.value)
        release.complete(Unit)
        profiles.flush("u1") // waits for the one in flight
        assertEquals(ProfileSnapshot(), profiles.snapshot.value)
    }

    private val graph = AuthTestGraph()
    private val unauthenticated = FakeBackend.errorJson("unauthenticated")

    private suspend fun SessionStore.awaitReady(uid: String?) =
        state.first { it is SessionState.Ready && it.uid == uid } as SessionState.Ready

    @Test
    fun given_freshInstall_when_started_then_welcome() = runTest {
        val session = graph.session(backgroundScope)

        assertEquals(SessionState.Welcome, session.state.first { it != SessionState.Loading })
        assertEquals(emptyList(), graph.events)
    }

    @Test
    fun given_signedInUser_when_started_then_ready_andServerIsSynced() = runTest {
        graph.auth.user = AuthUser("u1", AuthProvider.GOOGLE, "sam@example.test")
        graph.consentGiven("u1")
        val session = graph.session(backgroundScope)

        val ready = session.awaitReady("u1")
        graph.backend.awaitRequests(2)
        // The device id is saved after the /devices response is handled — wait for it (CI raced here once).
        awaitUntil { graph.settings.deviceId("u1") != null }

        assertEquals(SessionState.Ready("u1", isGuest = false, email = "sam@example.test", AuthProvider.GOOGLE), ready)
        assertEquals(
            listOf("POST /v1/me token:u1:google", "POST /v1/me/devices token:u1:google"),
            graph.events.filterNot { it.startsWith("idToken") },
        )
        assertEquals(FakeBackend.DEVICE_ID, graph.settings.deviceId("u1"))
    }

    @Test
    fun given_welcome_when_getStarted_then_localGuestAtOnce_thenFirebaseGuestAndSync() = runTest {
        val session = graph.session(backgroundScope)
        session.state.first { it == SessionState.Welcome }

        session.getStarted()

        assertEquals(SessionState.Ready(null, true, null, AuthProvider.ANONYMOUS), session.state.value)
        val ready = session.awaitReady("guest-1")
        graph.backend.awaitRequests(2)
        assertTrue(ready.isGuest)
        assertTrue(graph.settings.welcomeSeen)
        assertEquals(1, graph.events.count { it == "signInAnonymously" })
        assertEquals(listOf("POST /v1/me", "POST /v1/me/devices"), graph.backend.routes())
    }

    @Test
    fun given_offlineFirstLaunch_when_getStarted_then_staysLocalGuest_andRetryCreatesTheGuestLater() = runTest {
        graph.auth.anonymousOutcome = AuthOutcome.Offline
        val session = graph.session(backgroundScope)
        session.state.first { it == SessionState.Welcome }

        session.getStarted()
        graph.auth.awaitEvent("signInAnonymously")

        assertNull((session.state.value as SessionState.Ready).uid)
        assertEquals(emptyList(), graph.backend.requests)

        graph.auth.anonymousOutcome = null // back online
        session.retry()

        session.awaitReady("guest-1")
        graph.backend.awaitRequests(2)
    }

    @Test
    fun given_earlierOfflineGetStarted_when_nextStart_then_localGuest_andGuestSignInIsTriedAgain() = runTest {
        graph.settings.welcomeSeen = true // tapped Get started last time, but never got a Firebase guest

        val session = graph.session(backgroundScope)

        session.awaitReady("guest-1")
    }

    @Test
    fun given_postFailed_when_retry_then_postsAgain() = runTest {
        graph.auth.user = AuthUser("u1", AuthProvider.ANONYMOUS)
        graph.backend.offlineNext("POST /v1/me")
        val session = graph.session(backgroundScope)
        graph.backend.awaitRequests(1)

        session.retry()

        graph.backend.awaitRequests(3) // POST again, then the device
        assertEquals(listOf("POST /v1/me", "POST /v1/me", "POST /v1/me/devices"), graph.backend.routes())
    }

    @Test
    fun given_linkedWhileOffline_when_retry_then_tokenIsForcedFreshBeforeThePost() = runTest {
        graph.auth.user = AuthUser("u1", AuthProvider.ANONYMOUS)
        val session = graph.session(backgroundScope)
        graph.backend.awaitRequests(2) // synced as a guest: the SDK caches the "anonymous" token
        val linked = AuthUser("u1", AuthProvider.GOOGLE, "sam@example.test")
        graph.auth.user = linked
        graph.auth.refreshError = IOException("offline") // the forced refresh after the link fails
        session.onSignedIn(linked)
        assertTrue(graph.settings.needsFreshToken)
        graph.events.clear()

        session.retry()
        graph.backend.awaitRequests(4)

        assertEquals(
            listOf("idToken(force=true)", "idToken(force=false)", "POST /v1/me token:u1:google"),
            graph.events.take(3), // never the stale "anonymous" token
        )
        session.signOut() // waits for retry's turn on the lock
        assertFalse(graph.settings.needsFreshToken)
    }

    @Test
    fun given_freshTokenStillNeededFromLastRun_when_started_then_firstSyncForcesIt() = runTest {
        graph.auth.user = AuthUser("u1", AuthProvider.GOOGLE)
        graph.settings.needsFreshToken = true

        graph.session(backgroundScope)
        graph.backend.awaitRequests(1)

        assertEquals("idToken(force=true)", graph.events.first())
        awaitUntil { !graph.settings.needsFreshToken } // cleared once the POST went through
    }

    @Test
    fun given_401EvenAfterTheTokenRefresh_when_syncing_then_needsSignIn_andUserDataClearedLikeSignOut() = runTest {
        graph.auth.user = AuthUser("u1", AuthProvider.GOOGLE, "sam@example.test")
        graph.settings.welcomeSeen = true
        graph.settings.saveDeviceId("u1", "d-1")
        graph.secureStore.write(SecureKeys.INSTALL_ID, "install-1")
        graph.secureStore.write(SecureKeys.user("rc"), "rc-1")
        repeat(2) { graph.backend.failNext("POST /v1/me", HttpStatusCode.Unauthorized, unauthenticated) }

        val session = graph.session(backgroundScope)

        assertEquals(
            SessionState.NeedsSignIn(email = "sam@example.test", provider = AuthProvider.GOOGLE),
            session.state.first { it is SessionState.NeedsSignIn },
        )
        assertEquals(listOf("POST /v1/me", "POST /v1/me"), graph.backend.routes()) // refreshed once, no device call
        assertTrue("signOut" in graph.events)
        assertNull(graph.secureStore.read(SecureKeys.user("rc")))
        assertEquals("install-1", graph.secureStore.read(SecureKeys.INSTALL_ID))
        assertNull(graph.settings.deviceId("u1"))
        assertFalse(graph.settings.welcomeSeen)

        session.startOver()

        assertEquals(SessionState.Welcome, session.state.value)
    }

    @Test
    fun given_userDisabledOrDeleted_when_retry_then_needsSignIn() = runTest {
        graph.auth.user = AuthUser("u1", AuthProvider.PASSWORD, "sam@example.test")
        graph.backend.offlineNext("POST /v1/me")
        val session = graph.session(backgroundScope)
        graph.backend.awaitRequests(1)
        graph.auth.revoked = true // e.g. FirebaseAuthInvalidUserException: the token is gone, the cached user isn't

        session.retry()

        assertEquals(
            SessionState.NeedsSignIn(email = "sam@example.test", provider = AuthProvider.PASSWORD),
            session.state.first { it is SessionState.NeedsSignIn },
        )
    }

    @Test
    fun given_one401ThenTheRefreshedTokenWorks_when_syncing_then_stillReady() = runTest {
        graph.auth.user = AuthUser("u1", AuthProvider.GOOGLE)
        graph.consentGiven("u1")
        graph.backend.failNext("POST /v1/me", HttpStatusCode.Unauthorized, unauthenticated)
        val session = graph.session(backgroundScope)

        // POST, POST again with a fresh token, then the device: by now the POST's result was handled.
        graph.backend.awaitRequests(3)

        assertEquals(listOf("POST /v1/me", "POST /v1/me", "POST /v1/me/devices"), graph.backend.routes())
        assertIs<SessionState.Ready>(session.state.value)
        assertFalse("signOut" in graph.events)
    }

    @Test
    fun given_a401ThatIsNotAboutTheToken_when_syncing_then_stillReady() = runTest {
        graph.auth.user = AuthUser("u1", AuthProvider.GOOGLE)
        graph.consentGiven("u1")
        graph.backend.failNext("POST /v1/me", HttpStatusCode.Unauthorized, FakeBackend.errorJson("app_check_failed"))
        val session = graph.session(backgroundScope)
        graph.backend.awaitRequests(1)

        session.retry() // runs after the start-up sync (same lock)
        graph.backend.awaitRequests(3)

        assertIs<SessionState.Ready>(session.state.value)
        assertFalse("signOut" in graph.events)
    }

    @Test
    fun given_notNeedingSignIn_when_startOver_then_nothingChanges() = runTest {
        graph.auth.user = AuthUser("u1", AuthProvider.GOOGLE)
        graph.consentGiven("u1")
        val session = graph.session(backgroundScope)
        session.awaitReady("u1")

        session.startOver()

        assertEquals("u1", (session.state.value as SessionState.Ready).uid)
    }

    @Test
    fun given_consentPutFails_when_retry_then_replayed_andClearedOnlyOnSuccess() = runTest {
        graph.auth.user = AuthUser("u1", AuthProvider.GOOGLE)
        graph.consentGiven("u1")
        val session = graph.session(backgroundScope)
        graph.backend.awaitRequests(2)
        graph.backend.offlineNext("PUT /v1/me/consents")

        session.recordConsents(SignUpConsents.items(marketingEmail = false))

        // The failed PUT kept them.
        assertEquals(SignUpConsents.items(marketingEmail = false), graph.settings.pendingConsents("u1"))
        session.retry()

        graph.backend.awaitRequests(4)
        assertEquals(
            listOf("POST /v1/me", "POST /v1/me/devices", "PUT /v1/me/consents", "PUT /v1/me/consents"),
            graph.backend.routes(),
        )
        awaitUntil { graph.settings.pendingConsents("u1").isEmpty() }
    }

    @Test
    fun given_firebaseAlreadyOnAnotherUser_when_consentsSent_then_notSentWithTheirToken_andKeptForTheOwner() = runTest {
        graph.auth.user = AuthUser("u1", AuthProvider.GOOGLE)
        graph.consentGiven("u1")
        val session = graph.session(backgroundScope)
        graph.backend.awaitRequests(2)

        graph.auth.user = AuthUser("u2", AuthProvider.GOOGLE) // account switch: Firebase moved on, the session not yet
        session.recordConsents(SignUpConsents.items(marketingEmail = true))

        assertEquals(listOf("POST /v1/me", "POST /v1/me/devices"), graph.backend.routes()) // no PUT with u2's token
        assertEquals(SignUpConsents.items(marketingEmail = true), graph.settings.pendingConsents("u1"))
    }

    @Test
    fun given_queuedConsents_when_signOut_then_theyAreForgotten() = runTest {
        graph.auth.user = AuthUser("u1", AuthProvider.GOOGLE)
        graph.consentGiven("u1")
        graph.backend.offlineNext("POST /v1/me")
        val session = graph.session(backgroundScope)
        graph.backend.awaitRequests(1)

        session.recordConsents(SignUpConsents.items(marketingEmail = false)) // not synced: queued only

        assertEquals(listOf("POST /v1/me"), graph.backend.routes())
        assertEquals(SignUpConsents.items(marketingEmail = false), graph.settings.pendingConsents("u1"))
        session.signOut()
        assertEquals(emptyList(), graph.settings.pendingConsents("u1"))
    }

    // ---- consent step (NeedsConsent) ----

    private fun serverConsents(vararg items: Pair<String, String>) = items.map { (kind, version) ->
        ConsentDto(kind, granted = true, policyVersion = version, createdAt = FakeBackend.created)
    }

    private val current = arrayOf(
        ConsentKinds.AGE_CONFIRMED to PolicyVersions.AGE,
        ConsentKinds.TERMS to PolicyVersions.TERMS,
        ConsentKinds.PRIVACY to PolicyVersions.PRIVACY,
    )

    @Test
    fun given_existingAccountWithCurrentConsents_when_started_then_ready_andTheNextStartDoesNotAskAgain() = runTest {
        graph.auth.user = AuthUser("u1", AuthProvider.GOOGLE, "sam@example.test")
        graph.backend.consents += serverConsents(*current)
        val first = graph.session(backgroundScope)

        assertEquals(SessionState.Loading, first.state.value) // not known yet: no flash of the app
        first.awaitReady("u1")
        assertEquals(SignUpConsents.versionKey, graph.settings.consentedVersions("u1"))
        graph.backend.awaitRequests(3)
        graph.backend.requests.clear()

        val second = graph.session(backgroundScope)

        assertEquals("u1", (second.state.first { it != SessionState.Loading } as SessionState.Ready).uid)
        graph.backend.awaitRequests(2)
        assertFalse("GET /v1/me/consents" in graph.backend.routes())
    }

    @Test
    fun given_anOutdatedOrWithdrawnOrMissingConsent_when_started_then_needsConsent() = runTest {
        val cases = listOf(
            serverConsents(
                ConsentKinds.AGE_CONFIRMED to PolicyVersions.AGE,
                ConsentKinds.TERMS to "terms-2020-01",
                ConsentKinds.PRIVACY to PolicyVersions.PRIVACY,
            ),
            serverConsents(*current) +
                ConsentDto(ConsentKinds.TERMS, false, PolicyVersions.TERMS, FakeBackend.created + 1.seconds),
            serverConsents(ConsentKinds.TERMS to PolicyVersions.TERMS, ConsentKinds.PRIVACY to PolicyVersions.PRIVACY),
        )
        for (consents in cases) {
            graph.auth.user = AuthUser("u1", AuthProvider.PASSWORD, "sam@example.test")
            graph.backend.consents.clear()
            graph.backend.consents += consents

            val session = graph.session(backgroundScope)

            assertEquals(
                SessionState.NeedsConsent("u1", "sam@example.test", AuthProvider.PASSWORD),
                session.state.first { it is SessionState.NeedsConsent },
                "for $consents",
            )
        }
        assertNull(graph.settings.consentedVersions("u1"))
    }

    @Test
    fun given_aPolicyVersionBump_when_started_then_theRememberedOldVersionsDontCount() = runTest {
        graph.auth.user = AuthUser("u1", AuthProvider.GOOGLE)
        graph.settings.saveConsentedVersions("u1", "terms=terms-2020-01")

        val session = graph.session(backgroundScope)

        assertIs<SessionState.NeedsConsent>(session.state.first { it != SessionState.Loading })
    }

    @Test
    fun given_offlineStartWithNothingKnown_when_started_then_failSafeNeedsConsent_andAcceptWorksOffline_thenReplays() =
        runTest {
            graph.auth.user = AuthUser("u1", AuthProvider.GOOGLE, "sam@example.test")
            graph.backend.offlineNext("POST /v1/me")
            val session = graph.session(backgroundScope)
            assertIs<SessionState.NeedsConsent>(session.state.first { it != SessionState.Loading })

            session.acceptConsents(marketingEmail = true)

            assertEquals(SessionState.Ready("u1", false, "sam@example.test", AuthProvider.GOOGLE), session.state.value)
            assertEquals(SignUpConsents.items(marketingEmail = true), graph.settings.pendingConsents("u1"))
            assertEquals(listOf("POST /v1/me"), graph.backend.routes()) // queued, nothing sent offline

            session.retry() // back online
            graph.backend.awaitRequests(4)

            assertEquals(
                listOf("POST /v1/me", "POST /v1/me", "POST /v1/me/devices", "PUT /v1/me/consents"),
                graph.backend.routes(),
            )
            awaitUntil { graph.settings.pendingConsents("u1").isEmpty() }
            assertTrue(SignUpConsents.areGiven(graph.backend.consents))
            assertIs<SessionState.Ready>(session.state.value)
        }

    @Test
    fun given_needsConsentWhileSynced_when_accepted_then_sentAtOnce_andRemembered() = runTest {
        graph.auth.user = AuthUser("u1", AuthProvider.APPLE)
        val session = graph.session(backgroundScope)
        session.state.first { it is SessionState.NeedsConsent }

        session.acceptConsents(marketingEmail = false)

        assertEquals("PUT /v1/me/consents", graph.backend.routes().last())
        assertEquals(emptyList(), graph.settings.pendingConsents("u1"))
        assertEquals(SignUpConsents.versionKey, graph.settings.consentedVersions("u1"))
        assertFalse("marketing_email" in graph.backend.bodiesOf("PUT /v1/me/consents").single())
    }

    @Test
    fun given_notNeedingConsent_when_acceptConsents_then_nothingIsRecorded() = runTest {
        graph.auth.user = AuthUser("u1", AuthProvider.ANONYMOUS) // a guest is never asked
        val session = graph.session(backgroundScope)
        session.awaitReady("u1")
        graph.backend.awaitRequests(2)

        session.acceptConsents(marketingEmail = true)

        assertEquals(listOf("POST /v1/me", "POST /v1/me/devices"), graph.backend.routes())
        assertEquals(emptyList(), graph.settings.pendingConsents("u1"))
    }

    @Test
    fun given_consentCheckSays401_when_started_then_needsSignIn() = runTest {
        graph.auth.user = AuthUser("u1", AuthProvider.GOOGLE)
        repeat(2) { graph.backend.failNext("GET /v1/me/consents", HttpStatusCode.Unauthorized, unauthenticated) }

        val session = graph.session(backgroundScope)

        assertIs<SessionState.NeedsSignIn>(session.state.first { it is SessionState.NeedsSignIn })
    }

    @Test
    fun given_synced_when_retry_then_nothingIsSentAgain() = runTest {
        graph.auth.user = AuthUser("u1", AuthProvider.ANONYMOUS)
        val session = graph.session(backgroundScope)
        graph.backend.awaitRequests(2)

        session.retry()
        session.signOut() // runs after retry (same lock), so retry has finished by now

        assertEquals(
            listOf("POST /v1/me", "POST /v1/me/devices", "DELETE /v1/me/devices/${FakeBackend.DEVICE_ID}"),
            graph.backend.routes(),
        )
    }

    @Test
    fun given_doubleTapGetStarted_when_running_then_oneFirebaseGuestOnly() = runTest {
        val session = graph.session(backgroundScope)
        session.state.first { it == SessionState.Welcome }

        session.getStarted()
        session.getStarted()

        session.awaitReady("guest-1")
        session.signOut() // waits for the second getStarted's turn on the lock
        assertEquals(1, graph.events.count { it == "signInAnonymously" })
    }

    @Test
    fun given_signedIn_when_signOut_then_deviceDeletedBeforeFirebaseSignOut_andUserDataCleared() = runTest {
        graph.auth.user = AuthUser("u1", AuthProvider.GOOGLE, "sam@example.test")
        graph.consentGiven("u1")
        graph.secureStore.write(SecureKeys.INSTALL_ID, "install-1")
        graph.secureStore.write(SecureKeys.user("rc"), "rc-1")
        graph.settings.firstRunDone = true
        val session = graph.session(backgroundScope)
        graph.backend.awaitRequests(2)
        graph.events.clear()

        session.signOut()

        assertEquals(
            listOf("DELETE /v1/me/devices/${FakeBackend.DEVICE_ID} token:u1:google", "signOut"),
            graph.events.filterNot { it.startsWith("idToken") },
        )
        assertEquals(SessionState.Welcome, session.state.value)
        assertNull(graph.secureStore.read(SecureKeys.user("rc")))
        assertEquals("install-1", graph.secureStore.read(SecureKeys.INSTALL_ID))
        assertNull(graph.settings.deviceId("u1"))
        assertFalse(graph.settings.welcomeSeen)
        assertTrue(graph.settings.firstRunDone)
    }

    @Test
    fun given_deviceDeleteFails_when_signOut_then_stillSignedOut() = runTest {
        graph.auth.user = AuthUser("u1", AuthProvider.ANONYMOUS)
        val session = graph.session(backgroundScope)
        graph.backend.awaitRequests(2)
        graph.backend.failNext("DELETE /v1/me/devices", HttpStatusCode.InternalServerError)

        session.signOut()

        assertEquals(SessionState.Welcome, session.state.value)
        assertNull(graph.auth.user)
    }

    @Test
    fun given_localGuest_when_signOut_then_noDeviceCall_andWelcome() = runTest {
        graph.auth.anonymousOutcome = AuthOutcome.Offline
        graph.settings.welcomeSeen = true
        val session = graph.session(backgroundScope)
        graph.auth.awaitEvent("signInAnonymously")

        session.signOut()

        assertEquals(SessionState.Welcome, session.state.value)
        assertEquals(emptyList(), graph.backend.requests)
    }

    // ---- M04: after-sync hooks and the onboarding flag ----

    private class RecordingHook(val calls: MutableList<String>) : SessionSyncHook {
        override suspend fun afterSync(uid: String, me: app.yeahbuddy.model.account.MeResponse) {
            calls += "afterSync($uid)"
        }

        override suspend fun onUserForgotten() {
            calls += "forgotten"
        }
    }

    @Test
    fun given_hooks_when_syncWentThrough_then_calledWithTheUid_afterTheQueuedConsents() = runTest {
        graph.auth.user = AuthUser("u1", AuthProvider.GOOGLE, "sam@example.test")
        graph.consentGiven("u1")
        val calls = mutableListOf<String>()
        graph.session(backgroundScope, hooks = listOf(RecordingHook(calls)))

        awaitUntil { calls.isNotEmpty() }

        assertEquals(listOf("afterSync(u1)"), calls)
        assertEquals(listOf("POST /v1/me", "POST /v1/me/devices"), graph.backend.routes())
    }

    @Test
    fun given_hooks_when_syncFailed_then_notCalled() = runTest {
        graph.auth.user = AuthUser("u1", AuthProvider.GOOGLE, "sam@example.test")
        graph.consentGiven("u1")
        graph.backend.offlineNext("POST /v1/me")
        val calls = mutableListOf<String>()
        val session = graph.session(backgroundScope, hooks = listOf(RecordingHook(calls)))

        session.awaitReady("u1")
        graph.backend.awaitRequests(1)

        assertEquals(emptyList(), calls)
    }

    @Test
    fun given_welcome_when_getStarted_then_onboardingPending_untilSignOut_andHooksForgetTheUser() = runTest {
        val calls = mutableListOf<String>()
        val session = graph.session(backgroundScope, hooks = listOf(RecordingHook(calls)))
        session.state.first { it == SessionState.Welcome }

        session.getStarted()
        assertTrue(graph.settings.onboardingPending)
        awaitUntil { "afterSync(guest-1)" in calls }
        session.signOut()

        assertFalse(graph.settings.onboardingPending)
        assertEquals(listOf("afterSync(guest-1)", "forgotten"), calls)
    }
}
