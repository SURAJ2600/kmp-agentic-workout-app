// TodayStore over a real DB (JVM SQLite) with a virtual-time clock: the dashboard follows a finish, a sync pull, a
// unit switch, a profile change, a sign-out wipe and local midnight; Start opens the suggested split. The dev server
// card (M01) is checked with a fake config repository, as before.
package app.yeahbuddy.today

import app.yeahbuddy.history.DashboardTestGraph
import app.yeahbuddy.history.DashboardTestGraph.Companion.DAY_MS
import app.yeahbuddy.model.account.ProfileDto
import app.yeahbuddy.model.sync.PullResult
import app.yeahbuddy.model.sync.WorkoutDto
import app.yeahbuddy.model.sync.WorkoutExerciseDto
import app.yeahbuddy.model.sync.WorkoutSetDto
import app.yeahbuddy.network.ApiResult
import app.yeahbuddy.network.AppError
import app.yeahbuddy.network.ServerConfig
import app.yeahbuddy.profile.BodyView
import app.yeahbuddy.profile.MuscleMap
import app.yeahbuddy.profile.ProfileSnapshot
import app.yeahbuddy.repository.ConfigRepository
import app.yeahbuddy.rules.BalanceRow
import app.yeahbuddy.sync.SyncLocalStore
import app.yeahbuddy.testing.Fixtures
import app.yeahbuddy.testing.StatsFixtures
import app.yeahbuddy.units.WeightUnit
import app.yeahbuddy.workout.StatValue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

class TodayStoreTest {

    private fun TestScope.started(d: DashboardTestGraph): TodayStore = d.today(backgroundScope).also { runCurrent() }

    // ---- dashboard ----

    @Test
    fun given_noWorkouts_when_opened_then_emptyStateWithZeros_andPushSuggested() = runTest {
        val d = DashboardTestGraph(this)

        val s = started(d).state.value

        assertFalse(s.loading)
        assertTrue(s.isEmpty)
        assertEquals(2027 to 15, s.date?.let { it.year to it.day })
        assertEquals(7, s.week.size)
        assertTrue(s.week.last().isToday)
        assertTrue(s.week.all { it.sessions == 0 && it.split == null })
        assertEquals(WeekLine(0, 4, StatValue("0", "kg"), null, s.stats!!.caloriesTip, 0), s.stats)
        assertEquals(TodayPlan("push", "Push day", null), s.suggestion)
        assertEquals(BalanceRow.entries.toList(), s.balance.map { it.row }) // all 0: plan order
        assertEquals(MuscleMap.regions(BodyView.FRONT).size, s.figure.size)
        assertTrue(s.figure.all { it.shade == 0 })
        assertEquals(emptyList(), s.recent)
    }

    @Test
    fun given_openToday_when_aWorkoutIsFinished_then_statsStripBalanceAndHistoryFollow() = runTest {
        val d = DashboardTestGraph(this)
        val store = started(d)

        val id = d.finishNow("bench", 60.0 to 12, 60.0 to 12, 60.0 to 12)
        runCurrent()

        val s = store.state.value
        assertFalse(s.isEmpty)
        val stats = assertNotNull(s.stats)
        assertEquals(1, stats.sessions)
        assertEquals(StatValue("2,160", "kg"), stats.volume)
        assertNotNull(stats.caloriesKcal)
        assertEquals(1 to "push", s.week.last().sessions to s.week.last().split)
        assertEquals(BalanceRowSets(BalanceRow.PUSH, "Chest, shoulders", 3), s.balance.first())
        assertEquals(1, s.figure.single { it.region.id == "front_chest_left" }.shade) // 1–3 sets
        assertEquals(listOf(id), s.recent.map { it.workoutId })
        assertEquals(StatValue("2,160", "kg"), s.recent.single().volume)
        assertEquals("pull", s.suggestion?.split) // push was trained today
    }

    @Test
    fun given_fourWorkouts_when_opened_then_theNewestThreeShow_titledBySplit() = runTest {
        val d = DashboardTestGraph(this)
        (1..4).forEach { d.seed("w$it", DashboardTestGraph.FRIDAY_10_00 - (5 - it) * DAY_MS) }

        val recent = started(d).state.value.recent

        assertEquals(listOf("w4", "w3", "w2"), recent.map { it.workoutId })
        assertEquals("Push day", recent.first().title)
        assertEquals(60, recent.first().durationMinutes)
        assertEquals(14, recent.first().day.day)
    }

    @Test
    fun given_openToday_when_syncPullInsertsAWorkout_then_itCounts() = runTest {
        val d = DashboardTestGraph(this)
        val store = started(d)
        val startedAt = Instant.fromEpochMilliseconds(DashboardTestGraph.FRIDAY_10_00 - 2 * HOUR_MS)

        SyncLocalStore(d.g.db, Dispatchers.Unconfined).applyPage(pulledWorkout(startedAt), 0)
        runCurrent()

        val stats = assertNotNull(store.state.value.stats)
        assertEquals(1, stats.sessions)
        assertEquals(StatValue("1,200", "kg"), stats.volume) // 2 × 60 kg × 10
        assertEquals(250, stats.caloriesKcal)
        assertEquals(listOf("pulled"), store.state.value.recent.map { it.workoutId })
    }

    @Test
    fun given_kgVolume_when_theUnitSwitchesToLb_then_volumesAreReformatted() = runTest {
        val d = DashboardTestGraph(this)
        val store = started(d)
        d.finishNow("bench", 60.0 to 12, 60.0 to 12, 60.0 to 12)
        runCurrent()

        d.units.unit.value = WeightUnit.LB
        runCurrent()

        assertEquals(StatValue("4,762", "lb"), store.state.value.stats?.volume)
        assertEquals(StatValue("4,762", "lb"), store.state.value.recent.single().volume)
    }

    @Test
    fun given_aTarget_when_theProfileChangesIt_then_theStatsLineFollows() = runTest {
        val d = DashboardTestGraph(this)
        val store = started(d)

        d.profile.value = ProfileSnapshot(profile = ProfileDto(daysPerWeek = 3))
        runCurrent()
        assertEquals(3, store.state.value.stats?.target)

        d.profile.value = ProfileSnapshot()
        runCurrent()
        assertNull(store.state.value.stats?.target)
    }

    @Test
    fun given_workouts_when_signOutWipesTheDb_then_emptyState() = runTest {
        val d = DashboardTestGraph(this)
        val store = started(d)
        d.finishNow("bench", 60.0 to 12)
        runCurrent()
        assertFalse(store.state.value.isEmpty)

        d.g.db.syncQueries.wipe()
        runCurrent()

        val s = store.state.value
        assertTrue(s.isEmpty)
        assertEquals(0, s.stats?.sessions)
        assertEquals(emptyList(), s.recent)
    }

    @Test
    fun given_openAcrossMidnight_when_localMidnightPasses_then_theWindowRolls() = runTest {
        val d = DashboardTestGraph(this, startMs = StatsFixtures.at(StatsFixtures.BERLIN, 2027, 1, 15, 23))
        val store = started(d)
        d.finishNow("bench", 60.0 to 12)
        runCurrent()
        assertEquals(15 to 1, store.state.value.week.last().let { it.day.day to it.sessions })

        advanceTimeBy(60.minutes)
        runCurrent()

        val s = store.state.value
        assertEquals(16, s.date?.day)
        assertEquals(16 to 0, s.week.last().let { it.day.day to it.sessions })
        assertEquals(15 to 1, s.week[5].let { it.day.day to it.sessions })
        assertEquals(1, s.stats?.sessions) // yesterday is still inside the last 7 days
    }

    @Test
    fun given_theZoneChanged_when_theAppResumes_then_todayIsReadInTheNewZone() = runTest {
        // 13:00 on Friday in Berlin (12:00 UTC) is already Saturday 01:00 in Auckland (UTC+13 in January).
        val d = DashboardTestGraph(this, startMs = StatsFixtures.at(StatsFixtures.BERLIN, 2027, 1, 15, 13))
        val store = started(d)
        assertEquals(15, store.state.value.date?.day)

        d.zone = StatsFixtures.AUCKLAND
        store.onResume()
        runCurrent()

        assertEquals(16, store.state.value.date?.day)
    }

    @Test
    fun given_noProgramsAndNoHistory_when_startTapped_then_anEmptyPushDayOpens() = runTest {
        val d = DashboardTestGraph(this)
        val store = started(d)

        store.startSuggested()
        runCurrent()

        val active = assertNotNull(d.g.db.workoutQueries.activeWorkout().executeAsOneOrNull())
        assertEquals("Push day" to "today_card", active.title to active.source)
    }

    @Test
    fun given_profileExperience_when_mapped_then_programLevel() {
        assertEquals("beginner", TodayStore.programLevel("new"))
        assertEquals("beginner", TodayStore.programLevel("under_1y"))
        assertEquals("intermediate", TodayStore.programLevel("1_3y"))
        assertEquals("intermediate", TodayStore.programLevel("over_3y"))
        assertNull(TodayStore.programLevel(null))
    }

    // ---- dev server card (M01) ----

    @Test
    fun given_serverAnswers_when_storeStarts_then_online() = runTest {
        val d = DashboardTestGraph(this)
        val store = d.today(backgroundScope)
        assertEquals(ServerStatus.Loading, store.state.value.server)

        runCurrent()

        assertEquals(ServerStatus.Online("0.1.0+abc1234", "1.1.0", "1.2.0"), store.state.value.server)
    }

    @Test
    fun given_failures_when_storeStarts_then_offlineWithAProblemKind_neverTheRawMessage() = runTest {
        val cases = mapOf(
            AppError.Offline to ConnectionProblem.NO_CONNECTION,
            AppError.Api(code = "internal", message = "boom", requestId = "r", httpStatus = 500) to
                ConnectionProblem.SERVER_ERROR,
            AppError.Unexpected(IllegalStateException("java.lang.NullPointerException at Foo.kt:12")) to
                ConnectionProblem.UNEXPECTED,
        )
        cases.forEach { (error, problem) ->
            val d = DashboardTestGraph(this).apply { config.next = ApiResult.Failure(error) }
            assertEquals(ServerStatus.Offline(problem), started(d).state.value.server)
        }
    }

    @Test
    fun given_offline_when_refreshAfterServerIsBack_then_online() = runTest {
        val d = DashboardTestGraph(this).apply { config.next = ApiResult.Failure(AppError.Offline) }
        val store = started(d)
        d.config.next = ApiResult.Ok(Fixtures.serverConfig())

        store.refresh()
        assertEquals(ServerStatus.Loading, store.state.value.server)
        runCurrent()

        assertEquals(ServerStatus.Online("0.1.0+abc1234", "1.1.0", "1.2.0"), store.state.value.server)
        assertEquals(2, d.config.calls)
    }

    @Test
    fun given_prodBuild_when_online_then_serverVersionIsHidden() = runTest {
        val d = DashboardTestGraph(this)
        val store =
            TodayStore(
                d.config,
                false,
                d.history,
                d.profile,
                d.units,
                d.active(backgroundScope),
                d.calendar,
                backgroundScope,
            )
        runCurrent()

        assertEquals(
            ServerStatus.Online(serverVersion = null, minAndroid = "1.1.0", minIos = "1.2.0"),
            store.state.value.server,
        )
    }

    @Test
    fun given_slowFirstFetch_when_refreshAnswersFirst_then_newestResultWins() = runTest {
        val d = DashboardTestGraph(this)
        val repo = HeldConfigRepository()
        val store =
            TodayStore(
                repo,
                true,
                d.history,
                d.profile,
                d.units,
                d.active(backgroundScope),
                d.calendar,
                backgroundScope,
            )
        runCurrent() // init's fetch is now waiting on answers[0]

        store.refresh()
        runCurrent() // refresh's fetch is waiting on answers[1]
        repo.answers[1].complete(ApiResult.Ok(Fixtures.serverConfig(serverVersion = "new")))
        runCurrent()
        repo.answers[0].complete(ApiResult.Ok(Fixtures.serverConfig(serverVersion = "old"))) // stale, arrives last
        runCurrent()

        assertEquals(ServerStatus.Online("new", "1.1.0", "1.2.0"), store.state.value.server)
    }

    /** Each fetch waits until the test completes its own answer, so calls can finish in any order. */
    private class HeldConfigRepository : ConfigRepository {
        val answers = List(2) { CompletableDeferred<ApiResult<ServerConfig>>() }
        private var calls = 0

        override suspend fun fetchConfig(): ApiResult<ServerConfig> = answers[calls++].await()
    }

    /** A finished workout from another phone: two 60 kg × 10 bench sets, 250 kcal. */
    private fun pulledWorkout(startedAt: Instant) = PullResult(
        cursor = 1,
        hasMore = false,
        workouts = listOf(
            WorkoutDto(
                "pulled", startedAt,
                startedAt.plus(
                    30.minutes,
                ),
                "empty", null, null, null, 250, startedAt, false, 1,
            ),
        ),
        workoutExercises = listOf(
            WorkoutExerciseDto("pulled-e", "pulled", "bench", 0, null, startedAt, false, 1, "Bench press"),
        ),
        sets = listOf(setDto("ps1", startedAt), setDto("ps2", startedAt)),
        personalRecords = emptyList(),
        userExerciseSettings = emptyList(),
    )

    private fun setDto(id: String, at: Instant) =
        WorkoutSetDto(id, "pulled-e", 0, "working", 10, 60.0, null, null, at, false, at, false, 1)

    private companion object {
        const val HOUR_MS = 3_600_000L
    }
}
