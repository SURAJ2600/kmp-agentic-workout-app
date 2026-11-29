// Unit tests for the Today stats (M07 plan, "Definitions"): the rolling 7-local-day window (DST, zones, midnight,
// future-dated), sessions / target / volume / calories, the workout split, the strip and the D2 streak.
package app.yeahbuddy.rules

import app.yeahbuddy.testing.StatsFixtures.AUCKLAND
import app.yeahbuddy.testing.StatsFixtures.BERLIN
import app.yeahbuddy.testing.StatsFixtures.HOUR_MS
import app.yeahbuddy.testing.StatsFixtures.LOS_ANGELES
import app.yeahbuddy.testing.StatsFixtures.at
import app.yeahbuddy.testing.StatsFixtures.set
import app.yeahbuddy.testing.StatsFixtures.workout
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class TrainingStatsTest {

    // Wednesday 25 Nov 2026, noon in Berlin.
    private val now = at(BERLIN, 2026, 11, 25)

    private fun week(
        workouts: List<FinishedWorkout>,
        nowMs: Long = now,
        tz: TimeZone = BERLIN,
        target: Int? = 4,
        startTimes: List<Long> = workouts.map { it.startedAtMs },
        firstDay: DayOfWeek = DayOfWeek.MONDAY,
    ) = TrainingStats.week(workouts, startTimes, target, LocalNow(nowMs, tz, firstDay))

    // ---- window ----

    @Test
    fun given_workoutsAroundTheWindowStart_when_computed_then_todayPlusSixDaysCount() {
        val inside = workout(at(BERLIN, 2026, 11, 19, hour = 0, minute = 0)) // 6 days back, at local midnight
        val outside = workout(at(BERLIN, 2026, 11, 18, hour = 23, minute = 59))

        val stats = week(listOf(inside, outside))

        assertEquals(1, stats.sessions)
        assertEquals(
            (19..25).map { LocalDate(2026, 11, it) },
            stats.days.map { it.date },
        )
    }

    @Test
    fun given_springForwardInTheWindow_when_computed_then_windowStartsAtLocalMidnight() {
        // Berlin skips 02:00→03:00 on Sun 29 Mar 2026 (a 23 h day). Now = Mon 30 Mar → window is 24–30 Mar.
        // A naive "start of today − 6 × 24 h" would start at 23 Mar 23:00 and wrongly count the 23:30 workout.
        val nowMs = at(BERLIN, 2026, 3, 30)
        val lateBefore = workout(at(BERLIN, 2026, 3, 23, hour = 23, minute = 30))
        val firstDay = workout(at(BERLIN, 2026, 3, 24, hour = 0, minute = 30))
        val dstDay = workout(at(BERLIN, 2026, 3, 29, hour = 3, minute = 30))

        val stats = week(listOf(lateBefore, firstDay, dstDay), nowMs = nowMs)

        assertEquals(2, stats.sessions)
        assertEquals(LocalDate(2026, 3, 24), stats.days.first().date)
        assertEquals(1, stats.days.single { it.date == LocalDate(2026, 3, 29) }.sessions)
    }

    @Test
    fun given_fallBackInTheWindow_when_computed_then_windowStartsAtLocalMidnight() {
        // Berlin repeats 02:00→03:00 on Sun 25 Oct 2026 (a 25 h day). Now = Mon 26 Oct → window is 20–26 Oct.
        // A naive "start of today − 6 × 24 h" would start at 20 Oct 01:00 and wrongly drop the 00:30 workout.
        val nowMs = at(BERLIN, 2026, 10, 26)
        val lateBefore = workout(at(BERLIN, 2026, 10, 19, hour = 23, minute = 30))
        val firstDay = workout(at(BERLIN, 2026, 10, 20, hour = 0, minute = 30))
        val repeatedHour = workout(at(BERLIN, 2026, 10, 25, hour = 2, minute = 30))

        val stats = week(listOf(lateBefore, firstDay, repeatedHour), nowMs = nowMs)

        assertEquals(2, stats.sessions)
        assertEquals(LocalDate(2026, 10, 20), stats.days.first().date)
        assertEquals(1, stats.days.single { it.date == LocalDate(2026, 10, 25) }.sessions)
    }

    @Test
    fun given_sameInstants_when_computedInLosAngelesAndAuckland_then_eachZoneUsesItsOwnDays() {
        // 10 Jun 2026 06:00 UTC = 9 Jun 23:00 in Los Angeles but 10 Jun 18:00 in Auckland.
        // Now = 16 Jun 10:00 UTC = 16 Jun 03:00 LA / 16 Jun 22:00 Auckland → both windows are 10–16 Jun.
        val nowMs = at(TimeZone.UTC, 2026, 6, 16, hour = 10)
        val workouts = listOf(workout(at(TimeZone.UTC, 2026, 6, 10, hour = 6)))

        val la = week(workouts, nowMs = nowMs, tz = LOS_ANGELES)
        val auckland = week(workouts, nowMs = nowMs, tz = AUCKLAND)

        assertEquals(0, la.sessions)
        assertEquals(1, auckland.sessions)
        assertEquals(1, auckland.days.single { it.date == LocalDate(2026, 6, 10) }.sessions)
    }

    @Test
    fun given_workoutCrossingMidnight_when_computed_then_itCountsOnItsStartDay() {
        val crossing = workout(
            at(BERLIN, 2026, 11, 23, hour = 23, minute = 30),
            endedAtMs = at(BERLIN, 2026, 11, 24, hour = 1),
        )
        val crossingIntoWindow = workout(
            at(BERLIN, 2026, 11, 18, hour = 23, minute = 30), // starts the day before the window
            endedAtMs = at(BERLIN, 2026, 11, 19, hour = 0, minute = 30),
        )

        val stats = week(listOf(crossing, crossingIntoWindow))

        assertEquals(1, stats.sessions)
        assertEquals(1, stats.days.single { it.date == LocalDate(2026, 11, 23) }.sessions)
        assertEquals(0, stats.days.single { it.date == LocalDate(2026, 11, 24) }.sessions)
    }

    @Test
    fun given_futureDatedWorkouts_when_computed_then_excluded() {
        val laterToday = workout(now + HOUR_MS)
        val tomorrow = workout(at(BERLIN, 2026, 11, 26))
        val atNow = workout(now)

        val stats = week(listOf(laterToday, tomorrow, atNow))

        assertEquals(1, stats.sessions)
        assertEquals(1, stats.days.last().sessions)
    }

    @Test
    fun given_now_when_windowStartMs_then_localMidnightSixDaysBack() {
        assertEquals(at(BERLIN, 2026, 11, 19, hour = 0), TrainingStats.windowStartMs(now, BERLIN))
        assertEquals(at(BERLIN, 2026, 10, 27, hour = 0), TrainingStats.windowStartMs(now, BERLIN, days = 30))
    }

    // ---- numbers ----

    @Test
    fun given_setsOfEveryKind_when_computed_then_volumeCountsWorkingWeightTimesReps() {
        val sets = listOf(
            set(weightKg = 60.0, reps = 12), // 720
            set(weightKg = 60.0, reps = 12, kind = SetKind.DROP), // 720
            set(weightKg = 40.0, reps = 10, kind = SetKind.WARMUP), // warm-up: 0
            set(weightKg = null, reps = 12), // weight never typed: 0
            set(weightKg = null, reps = null, durationSec = 60), // time-based: 0
        )

        val stats = week(listOf(workout(now - HOUR_MS * 2, sets = sets)))

        assertEquals(1440.0, stats.volumeKg)
    }

    @Test
    fun given_someCaloriesMissing_when_computed_then_knownOnesSummed() {
        val workouts = listOf(
            workout(at(BERLIN, 2026, 11, 20), caloriesEst = 300),
            workout(at(BERLIN, 2026, 11, 21), caloriesEst = null),
            workout(at(BERLIN, 2026, 11, 22), caloriesEst = 250),
            workout(at(BERLIN, 2026, 11, 1), caloriesEst = 999), // outside the window
        )

        assertEquals(550, week(workouts).caloriesEst)
    }

    @Test
    fun given_noCalorieEstimates_when_computed_then_caloriesNull() {
        assertNull(week(listOf(workout(at(BERLIN, 2026, 11, 20), caloriesEst = null))).caloriesEst)
        assertNull(week(emptyList()).caloriesEst)
    }

    @Test
    fun given_target_when_computed_then_passedThrough_andNullStaysNull() {
        assertEquals(4, week(emptyList(), target = 4).target)
        assertNull(week(emptyList(), target = null).target)
    }

    @Test
    fun given_noWorkouts_when_computed_then_sevenEmptyDays() {
        val stats = week(emptyList())

        assertEquals(0, stats.sessions)
        assertEquals(0.0, stats.volumeKg)
        assertEquals(7, stats.days.size)
        assertEquals(listOf(0), stats.days.map { it.sessions }.distinct())
        assertEquals(LocalDate(2026, 11, 25), stats.days.last().date)
    }

    @Test
    fun given_twoWorkoutsInADay_when_computed_then_cellShowsBothAndTheLatestSplit() {
        val morning = workout(at(BERLIN, 2026, 11, 24, hour = 7), programSplit = "pull")
        val evening = workout(at(BERLIN, 2026, 11, 24, hour = 19), programSplit = "legs")

        val cell = week(listOf(evening, morning)).days.single { it.date == LocalDate(2026, 11, 24) }

        assertEquals(DayCell(LocalDate(2026, 11, 24), sessions = 2, split = "legs"), cell)
    }

    // ---- workout split ----

    @Test
    fun given_programSplit_when_workoutSplit_then_programWins() {
        val w = workout(now, programSplit = "legs", sets = listOf(set(pplTag = "push"), set(pplTag = "push")))

        assertEquals("legs", TrainingStats.workoutSplit(w))
    }

    @Test
    fun given_noProgram_when_workoutSplit_then_tagWithMostSets_nullTagsIgnored() {
        val w = workout(
            now,
            sets = listOf("pull", "pull", "core", null, null, null).map { set(pplTag = it) },
        )

        assertEquals("pull", TrainingStats.workoutSplit(w))
    }

    @Test
    fun given_tieOrNoTags_when_workoutSplit_then_null() {
        assertNull(TrainingStats.workoutSplit(workout(now, sets = listOf(set(pplTag = "push"), set(pplTag = "pull")))))
        assertNull(TrainingStats.workoutSplit(workout(now, sets = listOf(set(pplTag = null)))))
        assertNull(TrainingStats.workoutSplit(workout(now, sets = emptyList())))
    }

    // ---- streak (D2) ----

    @Test
    fun given_currentWeekReachedTarget_when_streak_then_itCounts() {
        // Mon-start weeks: 23–29 Nov (current), 16–22, 9–15. Target 2.
        val starts = listOf(
            at(BERLIN, 2026, 11, 23),
            at(BERLIN, 2026, 11, 24), // current: 2
            at(BERLIN, 2026, 11, 17),
            at(BERLIN, 2026, 11, 20), // last week: 2
        )

        assertEquals(2, streak(starts, target = 2))
    }

    @Test
    fun given_currentWeekBelowTarget_when_streak_then_notBrokenYet() {
        val starts = listOf(
            at(BERLIN, 2026, 11, 23), // current: 1 of 2 — still running
            at(BERLIN, 2026, 11, 17),
            at(BERLIN, 2026, 11, 20),
            at(BERLIN, 2026, 11, 10),
            at(BERLIN, 2026, 11, 12),
        )

        assertEquals(2, streak(starts, target = 2))
    }

    @Test
    fun given_aPastWeekBelowTarget_when_streak_then_brokenThere() {
        val starts = listOf(
            at(BERLIN, 2026, 11, 17),
            at(BERLIN, 2026, 11, 20), // last week: 2
            at(BERLIN, 2026, 11, 10), // 9–15 Nov: 1 of 2 → breaks
            at(BERLIN, 2026, 11, 3),
            at(BERLIN, 2026, 11, 4), // older weeks no longer count
        )

        assertEquals(1, streak(starts, target = 2))
    }

    @Test
    fun given_emptyPastWeek_when_streak_then_onlyTheCurrentWeekCounts() {
        val starts = listOf(at(BERLIN, 2026, 11, 23), at(BERLIN, 2026, 11, 10))

        assertEquals(1, streak(starts, target = null)) // no target → ≥ 1 session; 16–22 Nov is empty
        assertEquals(0, streak(emptyList(), target = null))
    }

    @Test
    fun given_sameWorkouts_when_weekStartsSundayOrMonday_then_streakDiffers() {
        // Sun 22 Nov and Sat 14 Nov. Monday weeks: 23–29 (0, running), 16–22 (1), 9–15 (1) → 2.
        // Sunday weeks: 22–28 (1), 15–21 (0) → 1.
        val starts = listOf(at(BERLIN, 2026, 11, 22), at(BERLIN, 2026, 11, 14))

        assertEquals(2, streak(starts, target = null, firstDay = DayOfWeek.MONDAY))
        assertEquals(1, streak(starts, target = null, firstDay = DayOfWeek.SUNDAY))
    }

    @Test
    fun given_futureDatedStart_when_streak_then_ignored() {
        assertEquals(0, streak(listOf(at(BERLIN, 2026, 11, 26)), target = null))
    }

    @Test
    fun given_streakInWeekStats_when_computed_then_usesAllStartTimes() {
        // The window holds no workout, but past start times still carry the streak.
        val past = listOf(at(BERLIN, 2026, 11, 17), at(BERLIN, 2026, 11, 10))

        val stats = week(emptyList(), target = null, startTimes = past)

        assertEquals(2, stats.streakWeeks)
    }

    @Test
    fun given_dates_when_weekStart_then_backToTheLocaleFirstDay() {
        val wednesday = LocalDate(2026, 11, 25)

        assertEquals(LocalDate(2026, 11, 23), TrainingStats.weekStart(wednesday, DayOfWeek.MONDAY))
        assertEquals(LocalDate(2026, 11, 22), TrainingStats.weekStart(wednesday, DayOfWeek.SUNDAY))
        assertEquals(LocalDate(2026, 11, 21), TrainingStats.weekStart(wednesday, DayOfWeek.SATURDAY))
        assertEquals(wednesday, TrainingStats.weekStart(wednesday, DayOfWeek.WEDNESDAY))
    }

    private fun streak(starts: List<Long>, target: Int?, firstDay: DayOfWeek = DayOfWeek.MONDAY) =
        TrainingStats.streakWeeks(starts, target, now, BERLIN, firstDay)
}
