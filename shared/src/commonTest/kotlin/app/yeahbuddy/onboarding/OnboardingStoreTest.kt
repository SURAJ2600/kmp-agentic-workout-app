// The onboarding wizard with the real repository, session and consent store over the fake server: the step order,
// agree vs "Not now", what reaches the server (and in which order), Skip/Back, and a double Finish.
package app.yeahbuddy.onboarding

import app.cash.turbine.test
import app.yeahbuddy.model.account.ConsentKinds
import app.yeahbuddy.model.account.ConsentUpdateRequest
import app.yeahbuddy.model.account.InjuryDto
import app.yeahbuddy.profile.HealthConsentEvent
import app.yeahbuddy.profile.ProfileRepository
import app.yeahbuddy.session.SessionState
import app.yeahbuddy.session.SessionStore
import app.yeahbuddy.testing.ProfileTestGraph
import app.yeahbuddy.testing.awaitUntil
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OnboardingStoreTest {

    private val graph = ProfileTestGraph()
    private val json = Json { ignoreUnknownKeys = true }

    private class App(val profiles: ProfileRepository, val session: SessionStore, val gate: OnboardingGate)

    /** A new guest: "Get started", the Firebase guest synced (guest-1) and its health consent state known. */
    private suspend fun startGuest(scope: CoroutineScope): App {
        val profiles = graph.repository(scope)
        val session = graph.session(scope, profiles)
        val gate = graph.gate(scope, session, profiles)
        session.state.first { it == SessionState.Welcome }
        session.getStarted()
        graph.awaitSynced(profiles, "guest-1")
        return App(profiles, session, gate)
    }

    private fun OnboardingStore.answerTheFirstFourQuestions() {
        onGoalSelected("build_muscle")
        next()
        onExperienceSelected("1_3y")
        next()
        onDaysPerWeekChange(4)
        listOf(1, 3, 5, 6).forEach(::onTrainingDayToggle)
        onSessionMinutesSelected(60)
        next()
        onLocationSelected("full_gym")
        next()
    }

    private fun patchKeys() = graph.backend.bodiesOf("PATCH /v1/me/profile").single()
        .let { json.parseToJsonElement(it).jsonObject.keys }

    @Test
    fun given_newGuest_when_agreeingAndAnsweringEverything_then_consentThenProfileReachTheServer() = runTest {
        val app = startGuest(backgroundScope)
        assertTrue(app.gate.needsOnboarding.first { it })
        val onboarding = graph.onboarding(backgroundScope, app.session, app.profiles)

        onboarding.answerTheFirstFourQuestions()
        assertEquals(OnboardingStep.CONSENT, onboarding.state.value.step)
        val consent = graph.healthConsent(backgroundScope, app.session, app.profiles, app.gate)
        assertTrue(consent.state.value.showAgeCheck)
        consent.agree() // ignored: "I'm 16 or older" isn't ticked
        assertFalse(consent.state.value.canAgree)
        consent.onAgeConfirmedChange(true)
        consent.agree()
        assertEquals(HealthConsentEvent.Agreed, consent.events.first())
        onboarding.onHealthConsentAnswered(agreed = true)
        assertEquals(OnboardingStep.INJURIES, onboarding.state.value.step)
        onboarding.onInjuryToggle("knee", "left")
        onboarding.onInjuryNoteChange("knee", "  sore on deep squats\n")
        onboarding.next()
        onboarding.onWeightChange(78.0)
        onboarding.onHeightChange(180.0)
        onboarding.onAgeChange(29)
        onboarding.onSexSelected("male")
        assertTrue(onboarding.state.value.isLastStep)
        onboarding.next()

        assertEquals(OnboardingEvent.Finished, onboarding.events.first())
        awaitUntil { graph.backend.me.profile.weightKg == 78.0 }
        val routes = graph.backend.routes()
        assertTrue(routes.indexOf("PUT /v1/me/consents") < routes.indexOf("PATCH /v1/me/profile"), "$routes")
        val sent = json.decodeFromString<ConsentUpdateRequest>(graph.backend.bodiesOf("PUT /v1/me/consents").single())
        assertEquals(setOf(ConsentKinds.HEALTH_AI, ConsentKinds.AGE_CONFIRMED), sent.items.map { it.kind }.toSet())
        val stored = graph.backend.me.profile
        assertEquals("build_muscle", stored.goal)
        assertEquals("1_3y", stored.experience)
        assertEquals(4, stored.daysPerWeek)
        assertEquals(listOf(1, 3, 5, 6), stored.trainingDays)
        assertEquals(60, stored.sessionMinutes)
        assertEquals("full_gym", stored.locationType)
        assertEquals(180.0, stored.heightCm)
        assertEquals(ProfileTestGraph.YEAR - 29, stored.birthYear)
        assertEquals("male", stored.sex)
        assertNotNull(stored.onboardingCompletedAt)
        assertEquals(listOf(InjuryDto("knee", "left", "sore on deep squats")), graph.backend.injuries)
        assertFalse(app.gate.needsOnboarding.first { !it })
        assertFalse(graph.auth.settings.onboardingPending)
        assertNull(app.profiles.snapshot.value.profile.injuries) // injuries aren't kept on the phone
    }

    @Test
    fun given_newGuest_when_notNowOnTheConsent_then_noBodyQuestions_noHealthFields_andOnlyAHealthNo() = runTest {
        val app = startGuest(backgroundScope)
        val onboarding = graph.onboarding(backgroundScope, app.session, app.profiles)
        onboarding.answerTheFirstFourQuestions()
        val consent = graph.healthConsent(backgroundScope, app.session, app.profiles, app.gate)

        consent.notNow()
        assertEquals(HealthConsentEvent.NotNow, consent.events.first())
        onboarding.onHealthConsentAnswered(agreed = false)

        assertEquals(OnboardingEvent.Finished, onboarding.events.first())
        assertEquals(OnboardingStep.CONSENT, onboarding.state.value.step) // never reached injuries / body stats
        awaitUntil { "PATCH /v1/me/profile" in graph.backend.routes() }
        assertEquals(
            setOf(
                "goal",
                "experience",
                "daysPerWeek",
                "sessionMinutes",
                "locationType",
                "trainingDays",
                "onboardingCompletedAt",
            ),
            patchKeys(),
        )
        val sent = json.decodeFromString<ConsentUpdateRequest>(graph.backend.bodiesOf("PUT /v1/me/consents").single())
        assertEquals(listOf(ConsentKinds.HEALTH_AI to false), sent.items.map { it.kind to it.granted })
    }

    @Test
    fun given_consentAlreadyCurrent_when_doubleTapFinish_then_consentSkipped_andSavedOnce() = runTest {
        graph.serverHasHealthConsent()
        val app = startGuest(backgroundScope)
        val onboarding = graph.onboarding(backgroundScope, app.session, app.profiles)

        onboarding.answerTheFirstFourQuestions()
        assertEquals(OnboardingStep.INJURIES, onboarding.state.value.step)
        onboarding.next()
        onboarding.onWeightChange(70.0)

        onboarding.events.test {
            onboarding.next()
            onboarding.next()
            assertEquals(OnboardingEvent.Finished, awaitItem())
            onboarding.next()
            expectNoEvents()
        }
        awaitUntil { "PATCH /v1/me/profile" in graph.backend.routes() }
        app.profiles.flush("guest-1")
        assertEquals(1, graph.backend.routes().count { it == "PATCH /v1/me/profile" })
        assertEquals(70.0, graph.backend.me.profile.weightKg)
    }

    @Test
    fun given_scheduleQuestion_when_daysChangeAndSkip_then_weekdaysFollowTheCount_andSkipForgetsTheAnswer() = runTest {
        val app = startGuest(backgroundScope)
        val onboarding = graph.onboarding(backgroundScope, app.session, app.profiles)
        assertFalse(onboarding.state.value.canGoBack)
        onboarding.back()
        assertEquals(OnboardingStep.GOAL, onboarding.state.value.step)
        onboarding.skip()
        onboarding.skip()

        onboarding.onDaysPerWeekChange(2)
        listOf(1, 2, 3).forEach(onboarding::onTrainingDayToggle)
        onboarding.onSessionMinutesSelected(45)
        assertEquals(listOf(1, 2), onboarding.state.value.answers.trainingDays) // a third day is refused
        assertTrue(onboarding.state.value.canContinue)
        onboarding.onDaysPerWeekChange(3)
        assertFalse(onboarding.state.value.canContinue) // 2 weekdays picked for 3 days
        onboarding.onDaysPerWeekChange(1)
        assertEquals(listOf(1), onboarding.state.value.answers.trainingDays)
        onboarding.skip()

        assertEquals(OnboardingStep.LOCATION, onboarding.state.value.step)
        val answers = onboarding.state.value.answers
        assertNull(answers.goal)
        assertNull(answers.daysPerWeek)
        assertEquals(emptyList(), answers.trainingDays)
        onboarding.back()
        assertEquals(OnboardingStep.SCHEDULE, onboarding.state.value.step)
    }

    @Test
    fun given_consentWithdrawnWhileAnswering_when_finish_then_answersSentWithoutHealthData() = runTest {
        graph.serverHasHealthConsent()
        val app = startGuest(backgroundScope)
        val onboarding = graph.onboarding(backgroundScope, app.session, app.profiles)
        onboarding.answerTheFirstFourQuestions()
        onboarding.onInjuryToggle("knee", "left")
        onboarding.next()
        onboarding.onWeightChange(78.0)
        app.profiles.recordHealthConsent("guest-1", granted = false, confirmAge = false)

        onboarding.next()

        assertEquals(OnboardingEvent.Finished, onboarding.events.first())
        awaitUntil { "PATCH /v1/me/profile" in graph.backend.routes() }
        val keys = patchKeys()
        listOf("weightKg", "injuries").forEach { assertFalse(it in keys, "$keys") }
        assertTrue("goal" in keys)
    }
}
