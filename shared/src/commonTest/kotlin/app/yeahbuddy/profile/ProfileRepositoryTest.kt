// ProfileRepository over the fake server: the upload order (consent before profile), the offline local guest, an
// account switch, the server's 403/400 answers, withdrawal, re-consent, sign-out, and where health data is kept.
package app.yeahbuddy.profile

import app.yeahbuddy.auth.AuthOutcome
import app.yeahbuddy.auth.AuthUser
import app.yeahbuddy.model.account.AuthProvider
import app.yeahbuddy.model.account.ConsentDto
import app.yeahbuddy.model.account.ConsentKinds
import app.yeahbuddy.model.account.ConsentUpdateRequest
import app.yeahbuddy.model.account.HealthAiPolicy
import app.yeahbuddy.model.account.InjuryDto
import app.yeahbuddy.model.account.MeResponse
import app.yeahbuddy.model.account.Units
import app.yeahbuddy.model.account.UpdateProfileRequest
import app.yeahbuddy.security.SecureKeys
import app.yeahbuddy.session.SessionState
import app.yeahbuddy.settings.Appearance
import app.yeahbuddy.settings.AppearanceStore
import app.yeahbuddy.testing.FakeBackend
import app.yeahbuddy.testing.ProfileTestGraph
import app.yeahbuddy.testing.ProfileTestGraph.Companion.NOW
import app.yeahbuddy.testing.ProfileTestGraph.Companion.OLD_HEALTH_VERSION
import app.yeahbuddy.testing.awaitUntil
import app.yeahbuddy.units.WeightUnit
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ProfileRepositoryTest {

    private val u1 = AuthUser("u1", AuthProvider.GOOGLE, "sam@example.test")
    private val health = UpdateProfileRequest(goal = "build_muscle", weightKg = 78.5, heightCm = 181.5)
    private val json = Json { ignoreUnknownKeys = true }

    private fun FakeBackend.count(route: String) = routes().count { it == route }

    /** afterSync, then wait for the upload (and history read) it starts in the background: flush queues behind it. */
    private suspend fun TestScope.synced(profiles: ProfileRepository, uid: String, me: MeResponse) {
        profiles.afterSync(uid, me)
        runCurrent()
        profiles.flush(uid)
    }

    @Test
    fun given_offlineLocalGuestFinished_when_guestCreatedLater_then_consentIsSentBeforeTheProfile() = runTest {
        val graph = ProfileTestGraph()
        graph.auth.auth.anonymousOutcome = AuthOutcome.Offline
        val profiles = graph.repository(backgroundScope)
        val session = graph.session(backgroundScope, profiles)
        session.state.first { it == SessionState.Welcome }
        session.getStarted()
        runCurrent() // its guest sign-in fails offline now, not later

        profiles.recordHealthConsent(uid = null, granted = true, confirmAge = true)
        val saved = profiles.saveProfile(null, health.copy(onboardingCompletedAt = NOW), completesOnboarding = true)
        assertEquals(ProfileSaveResult.Saved, saved)
        assertEquals(emptyList(), graph.backend.routes()) // a local guest has no account: nothing sent yet
        graph.auth.auth.anonymousOutcome = null // back online
        session.retry()
        awaitUntil { "PATCH /v1/me/profile" in graph.backend.routes() }

        val routes = graph.backend.routes()
        assertTrue(routes.indexOf("PUT /v1/me/consents") < routes.indexOf("PATCH /v1/me/profile"), "$routes")
        val sent = json.decodeFromString<ConsentUpdateRequest>(graph.backend.bodiesOf("PUT /v1/me/consents").single())
        assertEquals(setOf(ConsentKinds.HEALTH_AI, ConsentKinds.AGE_CONFIRMED), sent.items.map { it.kind }.toSet())
        assertEquals(78.5, graph.backend.me.profile.weightKg)
        assertNotNull(graph.backend.me.profile.onboardingCompletedAt)
        awaitUntil { profiles.snapshot.value.owner == "guest-1" }
    }

    @Test
    fun given_aGuestUploadWaiting_when_anotherAccountSyncs_then_itIsDropped_notSentAsTheirs() = runTest {
        val graph = ProfileTestGraph(u1)
        val profiles = graph.repository(backgroundScope)
        graph.backend.offlineNext("PATCH /v1/me/profile")
        profiles.saveProfile("guest-1", UpdateProfileRequest(goal = "lose_fat"))
        awaitUntil { graph.backend.count("PATCH /v1/me/profile") == 1 } // the guest's try, offline

        synced(profiles, "u1", graph.me())
        profiles.flush("guest-1")

        assertEquals(1, graph.backend.count("PATCH /v1/me/profile"))
        assertNull(graph.backend.me.profile.goal)
        assertNull(profiles.snapshot.value.profile.goal)
        assertEquals("u1", profiles.snapshot.value.owner)
    }

    @Test
    fun given_aLocalGuestsAnswers_when_anExistingAccountSignsIn_then_nothingIsSentAsTheirs() = runTest {
        // Privacy: the guest's "no" must not reach account u1 (the server would wipe u1's health data).
        val graph = ProfileTestGraph(u1)
        val profiles = graph.repository(backgroundScope)
        profiles.recordHealthConsent(uid = null, granted = false, confirmAge = false)
        profiles.saveProfile(null, UpdateProfileRequest(goal = "lose_fat", onboardingCompletedAt = NOW))
        val me = graph.me()

        synced(profiles, "u1", me.copy(user = me.user.copy(id = "u1", authProvider = AuthProvider.GOOGLE)))
        profiles.flush("u1")

        assertFalse("PUT /v1/me/consents" in graph.backend.routes(), "${graph.backend.routes()}")
        assertFalse("PATCH /v1/me/profile" in graph.backend.routes(), "${graph.backend.routes()}")
        assertNull(graph.auth.secureStore.read(SecureKeys.user("profile_pending")))
        assertEquals("u1", profiles.snapshot.value.owner)
        assertNull(profiles.snapshot.value.profile.goal)
        assertTrue(graph.backend.consents.none { it.kind == ConsentKinds.HEALTH_AI })
    }

    @Test
    fun given_aLocalGuestsAnswers_when_anAccountSavesBeforeItsFirstSync_then_theGuestsAreNeverSent() = runTest {
        val graph = ProfileTestGraph(u1)
        val profiles = graph.repository(backgroundScope)
        profiles.recordHealthConsent(uid = null, granted = false, confirmAge = false)
        profiles.saveProfile(null, UpdateProfileRequest(goal = "lose_fat"))

        profiles.flush("u1") // nobody has adopted the guest's upload: nothing goes
        assertEquals(emptyList(), graph.backend.routes())
        profiles.saveProfile("u1", UpdateProfileRequest(daysPerWeek = 3)) // u1's own change, not merged
        profiles.flush("u1")

        assertFalse("PUT /v1/me/consents" in graph.backend.routes(), "${graph.backend.routes()}")
        assertEquals(3, graph.backend.me.profile.daysPerWeek)
        assertNull(graph.backend.me.profile.goal)
    }

    @Test
    fun given_aLocalGuestsAnswers_when_itsOwnGuestIsCreated_andThenLinked_then_theyAreSent() = runTest {
        // The guest's own anonymous account adopts them as soon as it exists, so a link (same uid, new provider)
        // before the first sync went through still uploads them.
        val graph = ProfileTestGraph()
        graph.auth.auth.anonymousOutcome = AuthOutcome.Offline
        val profiles = graph.repository(backgroundScope)
        val session = graph.session(backgroundScope, profiles)
        session.state.first { it == SessionState.Welcome }
        session.getStarted()
        runCurrent() // its guest sign-in fails offline now, not later
        profiles.recordHealthConsent(uid = null, granted = true, confirmAge = true)
        profiles.saveProfile(null, UpdateProfileRequest(goal = "lose_fat"))
        graph.auth.auth.anonymousOutcome = null
        graph.backend.offlineNext("POST /v1/me") // the guest exists, but its first sync fails
        session.retry()
        awaitUntil { "POST /v1/me" in graph.backend.routes() }
        session.state.first { it is SessionState.Ready && it.uid == "guest-1" }
        runCurrent()
        assertEquals(listOf("POST /v1/me"), graph.backend.routes()) // no sync went through as the guest
        val me = graph.me()

        synced(profiles, "guest-1", me.copy(user = me.user.copy(authProvider = AuthProvider.GOOGLE)))
        profiles.flush("guest-1")

        assertEquals("lose_fat", graph.backend.me.profile.goal)
        assertTrue(graph.backend.healthCurrent())
        assertTrue(profiles.snapshot.value.ageConfirmed) // the guest's cache was kept, not reset
    }

    @Test
    fun given_offlineDuringThePatch_when_nextSync_then_sentThen() = runTest {
        val graph = ProfileTestGraph(u1)
        val profiles = graph.repository(backgroundScope)
        synced(profiles, "u1", graph.me())
        graph.backend.offlineNext("PATCH /v1/me/profile")

        profiles.saveProfile("u1", UpdateProfileRequest(goal = "lose_fat", daysPerWeek = 3))
        awaitUntil { graph.backend.count("PATCH /v1/me/profile") == 1 }
        synced(profiles, "u1", graph.me())

        assertEquals(2, graph.backend.count("PATCH /v1/me/profile"))
        assertEquals("lose_fat", graph.backend.me.profile.goal)
        assertEquals(3, profiles.snapshot.value.profile.daysPerWeek)
    }

    @Test
    fun given_consentWithdrawnOnAnotherPhone_when_403_then_healthDropped_restSent_andStateDeclined() = runTest {
        val graph = ProfileTestGraph(u1)
        graph.serverHasHealthConsent()
        val profiles = graph.repository(backgroundScope)
        synced(profiles, "u1", graph.me())
        assertEquals(HealthConsentState.GRANTED, profiles.snapshot.value.healthConsent)
        graph.backend.consents += ConsentDto(ConsentKinds.HEALTH_AI, false, HealthAiPolicy.VERSION, FakeBackend.created)

        assertEquals(ProfileSaveResult.Saved, profiles.saveProfile("u1", health))
        awaitUntil { profiles.snapshot.value.healthConsent == HealthConsentState.DECLINED }

        val bodies = graph.backend.bodiesOf("PATCH /v1/me/profile")
        assertEquals(2, bodies.size)
        assertContains(bodies[0], "weightKg")
        assertFalse("weightKg" in bodies[1] || "heightCm" in bodies[1], bodies[1])
        assertEquals("build_muscle", graph.backend.me.profile.goal)
        assertNull(graph.backend.me.profile.weightKg)
        assertNull(profiles.snapshot.value.profile.weightKg)
        assertNull(profiles.bodyWeightKg())
    }

    @Test
    fun given_400_when_uploading_then_dropped_andReportedWithFieldNamesOnly() = runTest {
        val graph = ProfileTestGraph(u1)
        graph.serverHasHealthConsent()
        val profiles = graph.repository(backgroundScope)
        synced(profiles, "u1", graph.me())
        graph.backend.failNext(
            "PATCH /v1/me/profile",
            HttpStatusCode.BadRequest,
            FakeBackend.errorJson("validation_failed"),
        )

        profiles.saveProfile("u1", health)
        awaitUntil { graph.crash.recorded.isNotEmpty() }
        profiles.flush("u1")

        val message = graph.crash.recorded.single().message.orEmpty()
        assertContains(message, "weightKg")
        assertContains(message, "req-1")
        assertFalse("78.5" in message || "181.5" in message, message) // never the values: health data
        assertEquals(1, graph.backend.count("PATCH /v1/me/profile")) // not retried forever
    }

    @Test
    fun given_healthData_when_withdrawn_then_goneFromThePhone_andOnlyANoIsSent() = runTest {
        val graph = ProfileTestGraph(u1)
        graph.serverHasHealthConsent()
        val profiles = graph.repository(backgroundScope)
        synced(profiles, "u1", graph.me())
        profiles.saveProfile("u1", health)
        awaitUntil { graph.backend.me.profile.weightKg == 78.5 }
        assertEquals(78.5, profiles.bodyWeightKg())

        profiles.recordHealthConsent("u1", granted = false, confirmAge = false)
        awaitUntil { graph.backend.count("PUT /v1/me/consents") == 1 }

        assertNull(profiles.snapshot.value.profile.weightKg)
        assertNull(profiles.snapshot.value.profile.heightCm)
        assertNull(profiles.bodyWeightKg())
        assertEquals("build_muscle", profiles.snapshot.value.profile.goal) // answers stay
        val sent = json.decodeFromString<ConsentUpdateRequest>(graph.backend.bodiesOf("PUT /v1/me/consents").single())
        assertEquals(listOf(ConsentKinds.HEALTH_AI to false), sent.items.map { it.kind to it.granted })
        assertNull(graph.backend.me.profile.weightKg) // the fake server wipes like the real one
        assertFalse(graph.auth.secureStore.read(SecureKeys.user("profile")).orEmpty().contains("78.5"))
    }

    @Test
    fun given_anOlderTextWasAgreedTo_when_synced_then_needsReconsent_andHealthValuesHidden() = runTest {
        val graph = ProfileTestGraph(u1)
        graph.serverHasHealthConsent(version = OLD_HEALTH_VERSION)
        graph.backend.me = graph.backend.me.copy(profile = graph.backend.me.profile.copy(weightKg = 80.0))
        val profiles = graph.repository(backgroundScope)

        synced(profiles, "u1", graph.me())

        assertEquals(HealthConsentState.NEEDS_RECONSENT, profiles.snapshot.value.healthConsent)
        assertNull(profiles.snapshot.value.profile.weightKg)
        assertNull(profiles.bodyWeightKg())
        assertEquals(
            ProfileSaveResult.NeedsHealthConsent,
            profiles.saveProfile("u1", UpdateProfileRequest(weightKg = 81.0)),
        )
        assertEquals(80.0, graph.backend.me.profile.weightKg) // kept on the server, unused (the owner's answer 2)
    }

    @Test
    fun given_aCachedGrant_when_theServerSaysNotCurrentAnyMore_then_cachedHealthValuesAreCleared() = runTest {
        val graph = ProfileTestGraph(u1)
        graph.serverHasHealthConsent()
        val profiles = graph.repository(backgroundScope)
        synced(profiles, "u1", graph.me())
        profiles.saveProfile("u1", health)
        awaitUntil { profiles.snapshot.value.profile.weightKg == 78.5 && graph.backend.me.profile.weightKg == 78.5 }
        graph.backend.consents += ConsentDto(ConsentKinds.HEALTH_AI, true, OLD_HEALTH_VERSION, FakeBackend.created)

        synced(profiles, "u1", graph.me())

        assertEquals(HealthConsentState.NEEDS_RECONSENT, profiles.snapshot.value.healthConsent)
        assertNull(profiles.snapshot.value.profile.weightKg)
    }

    @Test
    fun given_healthDataSaved_when_storedOnThePhone_then_onlyInSecureStore_neverInAppSettings() = runTest {
        val graph = ProfileTestGraph(u1)
        graph.serverHasHealthConsent()
        val profiles = graph.repository(backgroundScope)
        synced(profiles, "u1", graph.me())
        graph.backend.offlineNext("PATCH /v1/me/profile") // stays queued too

        profiles.saveProfile("u1", health.copy(injuries = listOf(InjuryDto("knee", "left"))))
        awaitUntil { graph.backend.count("PATCH /v1/me/profile") == 1 }

        val plain = graph.auth.plainSettings
        val plainText = plain.keys.joinToString { key -> "$key=${plain.getStringOrNull(key)}" }
        listOf("78.5", "181.5", "knee", "weightKg").forEach { assertFalse(it in plainText, plainText) }
        assertContains(graph.auth.secureStore.read(SecureKeys.user("profile_pending")).orEmpty(), "knee")
        assertContains(graph.auth.secureStore.read(SecureKeys.user("profile")).orEmpty(), "78.5")
        assertFalse("knee" in graph.auth.secureStore.read(SecureKeys.user("profile")).orEmpty()) // injuries not cached
    }

    @Test
    fun given_signedIn_when_signOut_then_profileCacheForgotten_andAppearanceKept() = runTest {
        val graph = ProfileTestGraph(u1)
        graph.auth.consentGiven("u1")
        graph.serverHasHealthConsent()
        val profiles = graph.repository(backgroundScope)
        val session = graph.session(backgroundScope, profiles)
        graph.awaitSynced(profiles, "u1")
        profiles.saveProfile("u1", health)
        awaitUntil { graph.backend.me.profile.weightKg == 78.5 }
        AppearanceStore(graph.auth.settings).setAppearance(Appearance.DARK)

        session.signOut()

        assertEquals(ProfileSnapshot(), profiles.snapshot.value)
        assertNull(graph.auth.secureStore.read(SecureKeys.user("profile")))
        assertEquals(Appearance.DARK, AppearanceStore(graph.auth.settings).appearance.value)
    }

    @Test
    fun given_anUploadInFlight_when_signedOutBeforeItAnswers_then_nothingIsWrittenIntoTheFreshState() = runTest {
        val graph = ProfileTestGraph(u1)
        val profiles = graph.repository(backgroundScope)
        synced(profiles, "u1", graph.me())
        profiles.flush("u1")
        val release = graph.backend.holdNext("PATCH /v1/me/profile")
        profiles.recordHealthConsent("u1", granted = true, confirmAge = true)
        profiles.saveProfile("u1", health.copy(onboardingCompletedAt = NOW), completesOnboarding = true)
        awaitUntil { "PATCH /v1/me/profile" in graph.backend.routes() } // consent went, the profile hangs

        profiles.onUserForgotten() // sign-out
        release.complete(Unit)
        profiles.flush("u1") // waits for the one in flight

        assertEquals(ProfileSnapshot(), profiles.snapshot.value)
        assertNull(graph.auth.secureStore.read(SecureKeys.user("profile")))
        assertNull(graph.auth.secureStore.read(SecureKeys.user("profile_pending")))
    }

    @Test
    fun given_aConsentInFlight_when_signedOutBeforeItAnswers_then_noGrantLandsInTheFreshState() = runTest {
        val graph = ProfileTestGraph(u1)
        val profiles = graph.repository(backgroundScope)
        synced(profiles, "u1", graph.me())
        val release = graph.backend.holdNext("PUT /v1/me/consents")
        profiles.recordHealthConsent("u1", granted = true, confirmAge = true)
        awaitUntil { "PUT /v1/me/consents" in graph.backend.routes() }

        profiles.onUserForgotten() // sign-out
        release.complete(Unit)
        profiles.flush("u1") // waits for the one in flight

        assertEquals(ProfileSnapshot(), profiles.snapshot.value)
        assertNull(graph.auth.secureStore.read(SecureKeys.user("profile")))
    }

    @Test
    fun given_lbUser_when_synced_then_unitsFollowTheServer_andHeightDefaultsToFeetInches() = runTest {
        val graph = ProfileTestGraph(u1)
        graph.backend.me = graph.backend.me.copy(user = graph.backend.me.user.copy(units = Units.LB))
        val profiles = graph.repository(backgroundScope)

        synced(profiles, "u1", graph.me())
        profiles.weightUnit.first { it == Units.LB }
        profiles.unit.first { it == WeightUnit.LB } // what the workout code (M05) reads
        profiles.heightUnit.first { it == HeightUnits.FT_IN }
        profiles.setHeightUnit(HeightUnits.CM)
        profiles.setWeightUnit("u1", Units.KG)

        assertEquals(HeightUnits.CM, profiles.heightUnit.first { it == HeightUnits.CM })
        awaitUntil { graph.backend.me.user.units == Units.KG }
        assertEquals(Units.KG, profiles.weightUnit.first { it == Units.KG })
        assertEquals(WeightUnit.KG, profiles.unit.first { it == WeightUnit.KG })
    }

    @Test
    fun given_noCurrentConsent_when_savingHealthData_then_refused_andNothingQueued() = runTest {
        val graph = ProfileTestGraph(u1)
        val profiles = graph.repository(backgroundScope)
        synced(profiles, "u1", graph.me())

        val result = profiles.saveProfile("u1", UpdateProfileRequest(goal = "lose_fat", weightKg = 70.0))
        profiles.flush("u1")

        assertEquals(ProfileSaveResult.NeedsHealthConsent, result)
        assertEquals(0, graph.backend.count("PATCH /v1/me/profile"))
        assertNull(graph.auth.secureStore.read(SecureKeys.user("profile_pending")))
    }

    @Test
    fun given_anInvalidValue_when_saving_then_invalidWithTheField() = runTest {
        val graph = ProfileTestGraph(u1)
        val profiles = graph.repository(backgroundScope)

        val result = profiles.saveProfile("u1", UpdateProfileRequest(daysPerWeek = 8))

        assertEquals(ProfileSaveResult.Invalid("daysPerWeek"), result)
    }

    @Test
    fun given_storedUploadFromLastRun_when_repositoryStarts_then_itIsLoadedAndSent() = runTest {
        val graph = ProfileTestGraph(u1)
        graph.auth.secureStore.write(
            SecureKeys.user("profile_pending"),
            """{"owner":"u1","patch":{"goal":"general_fitness"}}""",
        )
        val profiles = graph.repository(backgroundScope)

        profiles.flush("u1")

        assertEquals("general_fitness", graph.backend.me.profile.goal)
        assertTrue(graph.backend.requests.isNotEmpty())
    }

    @Test
    fun given_theConsentCannotBeSent_when_flushing_then_theProfileWaits_andFollowsItLater() = runTest {
        val graph = ProfileTestGraph(u1)
        val profiles = graph.repository(backgroundScope)
        synced(profiles, "u1", graph.me())
        graph.backend.offlineNext("PUT /v1/me/consents")
        graph.backend.offlineNext("PUT /v1/me/consents")

        profiles.recordHealthConsent("u1", granted = true, confirmAge = true) // no age on record: the box is ticked
        awaitUntil { graph.backend.count("PUT /v1/me/consents") == 1 }
        profiles.saveProfile("u1", health) // its upload tries the consent again, offline again
        awaitUntil { graph.backend.count("PUT /v1/me/consents") == 2 }
        profiles.flush("u1")

        val routes = graph.backend.routes()
        assertEquals(1, graph.backend.count("PATCH /v1/me/profile"), "$routes") // never before the consent
        assertTrue(routes.lastIndexOf("PUT /v1/me/consents") < routes.indexOf("PATCH /v1/me/profile"), "$routes")
        assertEquals(78.5, graph.backend.me.profile.weightKg)
    }

    @Test
    fun given_aServerAnswerWithHealthValuesButNoCurrentConsent_when_synced_then_thePhoneDoesNotKeepThem() = runTest {
        // Defence in depth: the server hides them then, but the phone must not rely on that.
        val graph = ProfileTestGraph(u1)
        val profiles = graph.repository(backgroundScope)
        val me = graph.me()
        graph.backend.offlineNext("GET /v1/me/consents")

        synced(profiles, "u1", me.copy(profile = me.profile.copy(weightKg = 80.0, heightCm = 180.0)))

        assertNull(profiles.snapshot.value.profile.weightKg)
        assertNull(profiles.snapshot.value.profile.heightCm)
        assertNull(profiles.bodyWeightKg())
    }
}
