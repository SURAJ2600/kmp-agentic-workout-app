// M04 → M05: the workout code reads the user's unit and body weight from the real profile (ProfileRepository), not
// the M05 stand-ins. An lb user steps and sees set weights in lb; with health consent the calories use their weight.
package app.yeahbuddy.workout

import app.yeahbuddy.auth.AuthUser
import app.yeahbuddy.model.account.AuthProvider
import app.yeahbuddy.model.account.Units
import app.yeahbuddy.model.account.UpdateProfileRequest
import app.yeahbuddy.profile.ProfileRepository
import app.yeahbuddy.testing.ProfileTestGraph
import app.yeahbuddy.testing.TestClock
import app.yeahbuddy.testing.WorkoutFixtures.exercise
import app.yeahbuddy.testing.awaitUntil
import app.yeahbuddy.units.WeightUnit
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class ProfileWiringTest {

    private val u1 = AuthUser("u1", AuthProvider.GOOGLE, "sam@example.test")

    /** M04's repository after the session's first sync of [profile]'s account. */
    private suspend fun TestScope.synced(profile: ProfileTestGraph): ProfileRepository {
        val profiles = profile.repository(backgroundScope)
        profiles.afterSync("u1", profile.me())
        runCurrent()
        profiles.flush("u1")
        return profiles
    }

    @Test
    fun given_anLbUserInTheProfile_when_steppingASetWeight_then_itMovesAndShowsInLb() = runTest {
        val profile = ProfileTestGraph(u1)
        profile.backend.me = profile.backend.me.copy(user = profile.backend.me.user.copy(units = Units.LB))
        val profiles = synced(profile)
        profiles.unit.first { it == WeightUnit.LB }
        val g = WorkoutTestGraph(clock = TestClock(scheduler = testScheduler), units = profiles, bodyWeight = profiles)
        g.catalog(exercise("bench", "Bench press"))
        val store = g.store(backgroundScope)
        backgroundScope.launch { store.state.collect {} }

        store.addExercise("bench")
        runCurrent()
        val setId = assertIs<ActiveWorkoutState.Active>(store.state.value).session.current!!.nextSetId!!
        store.onWeightStep(setId, 2)
        runCurrent()

        val next = assertIs<ActiveWorkoutState.Active>(store.state.value).session.current!!.next!!
        assertEquals("10" to 4.54, next.weight to next.weightKg) // 2 × 5 lb, stored as kg
    }

    @Test
    fun given_healthConsentAndAWeightInTheProfile_when_summarised_then_caloriesUseIt_notTheAssumed70Kg() = runTest {
        val profile = ProfileTestGraph(u1)
        profile.serverHasHealthConsent()
        val profiles = synced(profile)
        profiles.saveProfile("u1", UpdateProfileRequest(weightKg = 78.5))
        awaitUntil { profiles.bodyWeightKg() == 78.5 }
        val g = WorkoutTestGraph(units = profiles, bodyWeight = profiles)
        g.catalog(exercise("bench", "Bench press"))
        val id = g.logSession("bench", 60.0 to 8)

        val store = WorkoutSummaryStore(g.repo, g.units, profiles, backgroundScope)
        store.show(id)
        runCurrent()

        val summary = assertIs<WorkoutSummaryState.Content>(store.state.value).summary
        assertEquals(StatValue("~9", "kcal"), summary.calories) // 3.5 MET × 78.5 kg × 2 min (70 kg would be ~8)
        assertEquals(SummaryMapper.WEIGHT_TIP, summary.caloriesTip)
    }
}
