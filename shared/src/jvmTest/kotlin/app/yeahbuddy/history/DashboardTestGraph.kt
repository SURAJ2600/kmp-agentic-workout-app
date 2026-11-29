// A real workout log for the M07 store tests (Today, History, detail, muscle map): in-memory SQLite, a clock that
// follows the coroutine test scheduler's virtual time (so the midnight ticker fires on advanceTimeBy), a Berlin
// zone with Monday weeks, and a profile the test can change. Build it inside runTest: it needs the test scheduler.
package app.yeahbuddy.history

import app.yeahbuddy.db.TrainingRows.logSession
import app.yeahbuddy.model.account.ProfileDto
import app.yeahbuddy.platform.LocalCalendar
import app.yeahbuddy.profile.ProfileSnapshot
import app.yeahbuddy.testing.FakeConfigRepository
import app.yeahbuddy.testing.StatsFixtures
import app.yeahbuddy.testing.TestClock
import app.yeahbuddy.testing.TestUnits
import app.yeahbuddy.testing.WorkoutFixtures.MINUTE_MS
import app.yeahbuddy.testing.WorkoutFixtures.exercise
import app.yeahbuddy.today.TodayStore
import app.yeahbuddy.workout.FinishResult
import app.yeahbuddy.workout.WorkoutTestGraph
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.TimeZone
import kotlin.test.assertIs

class DashboardTestGraph(
    scope: TestScope,
    startMs: Long = FRIDAY_10_00,
    io: CoroutineDispatcher = Dispatchers.Unconfined, // DB work in line; a test dispatcher makes it really queue
    withCatalog: Boolean = true, // false: a fresh install whose bundled catalog is not loaded yet
) {
    val clock = TestClock(startMs, scope.testScheduler)
    val units = TestUnits()
    val g = WorkoutTestGraph(clock = clock, units = units, io = io).apply {
        if (withCatalog) {
            catalog(
                exercise("bench", "Bench press", primaryMuscles = listOf("chest"), split = "push"),
                exercise("squat", "Squat", bodyPart = "legs", primaryMuscles = listOf("quadriceps"), split = "legs"),
            )
        }
    }
    val history = HistoryRepository(g.db, g.repo, io)
    var zone: TimeZone = StatsFixtures.BERLIN
    val calendar = LocalCalendar(clock, { zone }, { DayOfWeek.MONDAY })
    val profile = MutableStateFlow(ProfileSnapshot(profile = ProfileDto(daysPerWeek = 4)))
    val config = FakeConfigRepository()

    fun active(scope: CoroutineScope) = g.store(scope)

    fun today(scope: CoroutineScope) = TodayStore(config, true, history, profile, units, active(scope), calendar, scope)

    /** A whole session of [exerciseId] logged on the phone right now, a minute per set; the day does not change. */
    suspend fun finishNow(exerciseId: String, vararg done: Pair<Double, Int>): String {
        val id = g.startWith(exerciseId)
        val weId = g.sets(id).first().workout_exercise_id
        repeat(done.size - g.sets(id).size) { g.repo.addSet(weId) }
        g.sets(id).zip(done).forEach { (row, set) ->
            g.repo.updateSet(row.id, weightKg = set.first, reps = set.second)
            clock.advance(MINUTE_MS)
            g.repo.completeSet(row.id)
        }
        assertIs<FinishResult.Finished>(g.repo.finish())
        return id
    }

    /** A finished workout written straight into the DB (no outbox), started at [startedAt]. */
    fun seed(id: String, startedAt: Long, exerciseId: String = "bench", sets: Int = 3) =
        g.db.logSession(id, startedAt, exerciseId, List(sets) { 60.0 to 12L })

    companion object {
        /** Friday 15 January 2027, 10:00 in Berlin. */
        val FRIDAY_10_00 = StatsFixtures.at(StatsFixtures.BERLIN, 2027, 1, 15, 10)
        const val DAY_MS = 24 * 60 * MINUTE_MS
    }
}
