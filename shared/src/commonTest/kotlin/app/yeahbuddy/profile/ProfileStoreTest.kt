// The Profile tab: body stats need a current consent, training saves, invalid values, units and withdrawal, and the
// Coach row (M10 follow-up).
package app.yeahbuddy.profile

import app.yeahbuddy.auth.AuthUser
import app.yeahbuddy.model.account.AuthProvider
import app.yeahbuddy.model.account.CompanionDto
import app.yeahbuddy.model.account.Units
import app.yeahbuddy.session.SessionState
import app.yeahbuddy.session.SessionStore
import app.yeahbuddy.testing.ProfileTestGraph
import app.yeahbuddy.testing.awaitUntil
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ProfileStoreTest {

    private val graph = ProfileTestGraph(AuthUser("u1", AuthProvider.GOOGLE, "sam@example.test"))

    private suspend fun signedIn(scope: CoroutineScope): Pair<ProfileRepository, SessionStore> {
        graph.auth.consentGiven("u1")
        val profiles = graph.repository(scope)
        val session = graph.session(scope, profiles)
        graph.awaitSynced(profiles, "u1")
        return profiles to session
    }

    @Test
    fun given_noHealthConsent_when_bodyStatsOpenedOrSaved_then_consentScreenAsked_andNothingSent() = runTest {
        val (profiles, session) = signedIn(backgroundScope)
        val store = graph.profileStore(backgroundScope, session, profiles)
        assertFalse(store.state.value.canEditBodyStats)

        store.onBodyStatsOpened()
        assertEquals(ProfileEvent.ShowHealthConsent, store.events.first())
        store.saveBodyStats(heightCm = 180.0, weightKg = 78.0, age = 29, sex = "male")
        assertEquals(ProfileEvent.ShowHealthConsent, store.events.first())

        assertFalse("PATCH /v1/me/profile" in graph.backend.routes())
    }

    @Test
    fun given_consent_when_profileOpens_then_theMemoryRowCountsItems() = runTest {
        graph.serverHasHealthConsent()
        graph.backend.memoryCount = 8
        val (profiles, session) = signedIn(backgroundScope)
        val store = graph.profileStore(backgroundScope, session, profiles, withMemory = true)

        val row = store.state.first { it.memoryRow.value != null }.memoryRow

        assertEquals(ProfileMemoryRow(show = true, value = "8 items"), row)
    }

    @Test
    fun given_consentGivenOnThePhone_when_itsUploadIsSlow_then_theCountWaitsForIt_notA403() = runTest {
        graph.backend.memoryCount = 1
        val (profiles, session) = signedIn(backgroundScope)
        val store = graph.profileStore(backgroundScope, session, profiles, withMemory = true)
        val upload = graph.backend.holdNext("PUT /v1/me/consents")

        profiles.recordHealthConsent("u1", granted = true, confirmAge = true) // the server doesn't know it yet
        awaitUntil { "PUT /v1/me/consents" in graph.backend.routes() }
        upload.complete(Unit)

        awaitUntil { store.state.value.memoryRow.value == "1 item" }
        val routes = graph.backend.routes()
        assertTrue(routes.indexOf("GET /v1/memories") > routes.indexOf("PUT /v1/me/consents")) // no early 403
    }

    @Test
    fun given_consentStuckOffline_when_itIsUploadedLater_then_theMemoryRowCountsAgain() = runTest {
        graph.backend.memoryCount = 1
        val (profiles, session) = signedIn(backgroundScope)
        val store = graph.profileStore(backgroundScope, session, profiles, withMemory = true)
        repeat(2) { graph.backend.offlineNext("PUT /v1/me/consents") }

        profiles.recordHealthConsent("u1", granted = true, confirmAge = true)
        awaitUntil { "GET /v1/memories" in graph.backend.routes() }
        assertNull(store.state.value.memoryRow.value) // not sent: no count yet

        profiles.flush("u1") // the next sync gets it through
        awaitUntil { store.state.value.memoryRow.value == "1 item" }
    }

    @Test
    fun given_aCoachNamedBolt_when_privacyShown_then_theFooterNamesBolt_elseYourCoach() = runTest {
        val (profiles, session) = signedIn(backgroundScope)
        var name = "Bolt"
        val store = graph.profileStore(backgroundScope, session, profiles, coach = { rex(name) })

        assertEquals(
            "Turning off AI use keeps the logger; Bolt stops storing health details.",
            store.state.value.privacyFooter,
        ) // QA: it said "Rex" whatever the coach was called

        name = " "
        store.refreshMemory() // back on Profile: the name is read again
        assertEquals(
            "Turning off AI use keeps the logger; your coach stops storing health details.",
            store.state.value.privacyFooter,
        )
    }

    @Test
    fun given_noCoachYet_when_profileOpens_then_theCoachRowIsHidden() = runTest {
        val (profiles, session) = signedIn(backgroundScope)

        val store = graph.profileStore(backgroundScope, session, profiles, coachStyle = { "Friend" })

        assertEquals(ProfileCoachRow(show = false, value = ""), store.state.value.coachRow)
    }

    @Test
    fun given_aCoach_when_profileOpens_then_theCoachRowShowsFaceNameAndStyle() = runTest {
        val (profiles, session) = signedIn(backgroundScope)

        val store = graph.profileStore(backgroundScope, session, profiles, coach = {
            rex("Rex")
        }, coachStyle = { "Friend" })

        assertEquals(ProfileCoachRow(show = true, value = "🦖 Rex · Friend"), store.state.value.coachRow)
    }

    @Test
    fun given_aGuest_when_profileOpens_then_theCoachRowIsHidden() = runTest {
        val guest = ProfileTestGraph()
        val profiles = guest.repository(backgroundScope)
        val session = guest.session(backgroundScope, profiles)
        session.state.first { it == SessionState.Welcome }
        session.getStarted()
        guest.awaitSynced(profiles, "guest-1")

        val store = guest.profileStore(backgroundScope, session, profiles, coach = {
            rex("Rex")
        }, coachStyle = { "Friend" })

        assertFalse(store.state.value.coachRow.show)
    }

    @Test
    fun given_editCompanionSaved_when_backOnProfile_then_theCoachRowReadsTheNewStyle() = runTest {
        val (profiles, session) = signedIn(backgroundScope)
        var style: String? = null // the personas weren't read yet: no style name
        val store = graph.profileStore(backgroundScope, session, profiles, coach = {
            rex("Rex")
        }, coachStyle = { style })
        assertEquals("🦖 Rex", store.state.value.coachRow.value)

        style = "Drill sergeant"
        store.refreshCoach()

        assertEquals("🦖 Rex · Drill sergeant", store.state.value.coachRow.value)
    }

    @Test
    fun given_aCoachWithoutAKnownStyleName_when_profileOpens_then_theStylesAreLoadedOnce_andTheRowUpdates() = runTest {
        val (profiles, session) = signedIn(backgroundScope)
        var style: String? = null // a fresh install: the style list wasn't loaded yet
        var loads = 0
        val store = graph.profileStore(backgroundScope, session, profiles, coach = { rex("Rex") }, coachStyle = {
            style
        }, loadCoachStyle = {
            loads++
            style = "Friend"
        })

        store.state.first { it.coachRow.value == "🦖 Rex · Friend" }
        assertEquals(1, loads)
        graph.profileStore(backgroundScope, session, profiles, coach = { rex("Rex") }, coachStyle = {
            style
        }, loadCoachStyle = { loads++ })
        graph.profileStore(backgroundScope, session, profiles, coachStyle = { null }, loadCoachStyle = { loads++ })
        assertEquals(1, loads) // known already, or no coach: nothing to load
    }

    @Test
    fun given_noCurrentConsent_when_theCoachRowIsTapped_then_consentScreenAskedFirst() = runTest {
        val (profiles, session) = signedIn(backgroundScope)
        val store = graph.profileStore(backgroundScope, session, profiles, coach = { rex("Rex") })

        store.onBodyStatsOpened() // the Coach row asks the same way

        assertEquals(ProfileEvent.ShowHealthConsent, store.events.first())
    }

    @Test
    fun given_profileOpenedBeforeTheCoachAndAMemory_when_shownAgain_then_rowCountsIt_andFooterNamesBolt() = runTest {
        graph.serverHasHealthConsent()
        val (profiles, session) = signedIn(backgroundScope)
        var coach: String? = null
        val store = graph.profileStore(backgroundScope, session, profiles, withMemory = true, coach = {
            coach?.let(::rex)
        }, coachStyle = { "Friend" })
        awaitUntil { store.state.value.memoryRow.value == "0 items" }

        coach = "Bolt" // the coach was made, then a chat saved "My left knee is injured"
        graph.backend.memoryCount = 1
        store.onShown() // QA: back on the Profile tab it still said "0 items" and "your coach"

        awaitUntil { store.state.value.memoryRow.value == "1 item" }
        assertEquals(ProfileCoachRow(show = true, value = "🦖 Bolt · Friend"), store.state.value.coachRow)
        assertEquals(
            "Turning off AI use keeps the logger; Bolt stops storing health details.",
            store.state.value.privacyFooter,
        )
    }

    @Test
    fun given_aCountLoading_when_shownAgain_then_oneRequestOnly() = runTest {
        graph.serverHasHealthConsent()
        val (profiles, session) = signedIn(backgroundScope)
        val store = graph.profileStore(backgroundScope, session, profiles, withMemory = true)
        awaitUntil { store.state.value.memoryRow.value == "0 items" }
        val slow = graph.backend.holdNext("GET /v1/memories")

        store.onShown()
        awaitUntil { graph.backend.routes().count { it == "GET /v1/memories" } == 2 }
        store.onShown() // a quick tab switch while the count is still loading
        graph.backend.memoryCount = 1
        slow.complete(Unit)

        awaitUntil { store.state.value.memoryRow.value == "1 item" }
        assertEquals(2, graph.backend.routes().count { it == "GET /v1/memories" })
    }

    @Test
    fun given_profileOpenedBeforeTheCoach_when_shownAgain_then_theStylesAreLoadedOnce_andTheRowNamesTheStyle() =
        runTest {
            val (profiles, session) = signedIn(backgroundScope)
            var coach: CompanionDto? = null
            var style: String? = null // a fresh install: the style list wasn't loaded yet
            var loads = 0
            val store = graph.profileStore(backgroundScope, session, profiles, coach = { coach }, coachStyle = {
                style
            }, loadCoachStyle = {
                loads++
                style = "Friend"
            })

            coach = rex("Rex") // the first chat made the coach
            store.onShown()

            store.state.first { it.coachRow.value == "🦖 Rex · Friend" }
            store.onShown()
            assertEquals(1, loads)
        }

    @Test
    fun given_noCurrentConsent_when_profileOpens_then_theMemoryRowShows_withoutACount() = runTest {
        val (profiles, session) = signedIn(backgroundScope)
        val store = graph.profileStore(backgroundScope, session, profiles, withMemory = true)
        store.refreshMemory()

        assertEquals(ProfileMemoryRow(show = true, value = null), store.state.value.memoryRow) // the viewer gates (Q13)
        assertFalse("GET /v1/memories" in graph.backend.routes())
        assertFalse(graph.profileStore(backgroundScope, session, profiles).state.value.memoryRow.show) // no viewer yet
    }

    @Test
    fun given_consent_when_savingBodyStatsAndTraining_then_sent_andAgeShown() = runTest {
        graph.serverHasHealthConsent()
        val (profiles, session) = signedIn(backgroundScope)
        val store = graph.profileStore(backgroundScope, session, profiles)

        store.saveBodyStats(heightCm = 180.0, weightKg = 78.0, age = 29, sex = null)
        assertEquals(ProfileEvent.Saved, store.events.first())
        store.saveTraining(TrainingSettings("get_stronger", null, 3, 45, listOf(1, 3, 5), "home_dumbbells"))
        assertEquals(ProfileEvent.Saved, store.events.first())

        awaitUntil {
            graph.backend.me.profile.locationType == "home_dumbbells" &&
                graph.backend.me.profile.weightKg == 78.0
        }
        // The store copies the repository's snapshot in a collector a few dispatches later: wait for it, never read
        // state.value right after an event (the server can have the values before the screen does).
        val shown = store.state.first { it.age != null && it.profile.trainingDays != null }
        assertEquals(29, shown.age)
        assertEquals(listOf(1, 3, 5), shown.profile.trainingDays)
    }

    @Test
    fun given_aSaveRunning_when_tappedAgain_then_savedOnce() = runTest {
        graph.serverHasHealthConsent()
        val (profiles, session) = signedIn(backgroundScope)
        val store = graph.profileStore(backgroundScope, session, profiles)

        store.saveBodyStats(heightCm = null, weightKg = 78.0, age = null, sex = null)
        store.saveBodyStats(heightCm = null, weightKg = 80.0, age = null, sex = null) // before the first one finished

        assertEquals(ProfileEvent.Saved, store.events.first())
        assertEquals(78.0, profiles.snapshot.value.profile.weightKg)
    }

    @Test
    fun given_saved_when_savingAgainRightAway_then_notDroppedAsADoubleTap() = runTest {
        graph.serverHasHealthConsent()
        val (profiles, session) = signedIn(backgroundScope)
        val store = graph.profileStore(backgroundScope, session, profiles)
        val events = MutableStateFlow(emptyList<ProfileEvent>())
        // Collects like Main.immediate: runs while the event is sent, so this save comes right after "Saved".
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            store.events.collect { event ->
                events.update { it + event }
                if (events.value.size == 1) {
                    store.saveBodyStats(heightCm = null, weightKg = 80.0, age = null, sex = null)
                }
            }
        }

        store.saveBodyStats(heightCm = null, weightKg = 78.0, age = null, sex = null)

        awaitUntil { events.value.size == 2 } // a dropped save never sends its event
        assertEquals(listOf(ProfileEvent.Saved, ProfileEvent.Saved), events.value)
        awaitUntil { graph.backend.me.profile.weightKg == 80.0 }
    }

    @Test
    fun given_aValueOutOfRange_when_saving_then_invalidField_andNothingSent() = runTest {
        val (profiles, session) = signedIn(backgroundScope)
        val store = graph.profileStore(backgroundScope, session, profiles)

        store.saveTraining(TrainingSettings(null, null, null, 5, null, null))

        assertEquals(ProfileEvent.Invalid("sessionMinutes"), store.events.first())
        assertFalse("PATCH /v1/me/profile" in graph.backend.routes())
    }

    @Test
    fun given_bodyStats_when_withdrawn_then_eventAndValuesGone() = runTest {
        graph.serverHasHealthConsent()
        val (profiles, session) = signedIn(backgroundScope)
        val store = graph.profileStore(backgroundScope, session, profiles)
        store.saveBodyStats(heightCm = null, weightKg = 78.0, age = null, sex = null)
        store.events.first()
        store.state.first { it.profile.weightKg == 78.0 }

        store.withdrawHealthConsent()

        assertEquals(ProfileEvent.HealthConsentWithdrawn, store.events.first())
        val state = store.state.first { it.healthConsent == HealthConsentState.DECLINED }
        assertNull(state.profile.weightKg)
        awaitUntil { !graph.backend.healthCurrent() && graph.backend.me.profile.weightKg == null }
    }

    @Test
    fun given_kg_when_unitsSwitchedToLb_then_shownAtOnce_andSentWithPatchMe() = runTest {
        val (profiles, session) = signedIn(backgroundScope)
        val store = graph.profileStore(backgroundScope, session, profiles)

        store.onWeightUnitChange(Units.LB)

        // Height follows the weight unit until chosen (lb -> ft-in); both flows settle within a frame.
        store.state.first { it.weightUnit == Units.LB && it.heightUnit == HeightUnits.FT_IN }
        awaitUntil { graph.backend.me.user.units == Units.LB }
        store.onHeightUnitChange(HeightUnits.CM)
        assertEquals(HeightUnits.CM, store.state.first { it.heightUnit == HeightUnits.CM }.heightUnit)
    }

    private fun rex(name: String) = CompanionDto(name, "🦖", "p-friend")
}
