// Unit tests for the Today split suggestion: never trained wins, then the oldest "last trained" day, ties → fewer
// working sets this week → push, pull, legs; plus the program ranking by the profile's location and level.
package app.yeahbuddy.rules

import app.yeahbuddy.testing.StatsFixtures.BERLIN
import app.yeahbuddy.testing.StatsFixtures.LOS_ANGELES
import app.yeahbuddy.testing.StatsFixtures.at
import app.yeahbuddy.testing.StatsFixtures.set
import app.yeahbuddy.testing.StatsFixtures.workout
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals

class TodaySuggestionTest {

    private val now = at(BERLIN, 2026, 11, 25) // Wednesday

    private fun trained(split: String, day: Int, sets: Int = 1, hour: Int = 12, month: Int = 11) = workout(
        at(BERLIN, 2026, month, day, hour = hour),
        programSplit = split,
        sets = List(sets) { set(pplTag = split) },
    )

    private fun suggest(vararg workouts: FinishedWorkout) = TodaySuggestion.suggest(workouts.toList(), now, BERLIN)

    @Test
    fun given_noHistory_when_suggested_then_push() {
        assertEquals(SplitSuggestion("push", lastTrained = null, daysSince = null), suggest())
    }

    @Test
    fun given_oneSplitNeverTrained_when_suggested_then_itWins() {
        val result = suggest(trained("push", 24), trained("legs", 1, month = 10))

        assertEquals(SplitSuggestion("pull", lastTrained = null, daysSince = null), result)
    }

    @Test
    fun given_allTrained_when_suggested_then_oldestLastTrainedWins() {
        val result = suggest(
            trained("push", 24),
            trained("pull", 20),
            trained("legs", 22),
            trained("pull", 10), // an older pull does not make pull "older": its latest is the 20th
        )

        assertEquals(SplitSuggestion("pull", lastTrained = LocalDate(2026, 11, 20), daysSince = 5), result)
    }

    @Test
    fun given_twoSplitsTrainedTheSameDay_when_suggested_then_fewerSetsThisWeekWins() {
        // pull and legs both last trained on the 22nd (different hours), legs with fewer sets.
        val pull = trained("pull", 22, sets = 5, hour = 8)

        val result = suggest(trained("push", 24), pull, trained("legs", 22, sets = 3))

        assertEquals("legs", result.split)
    }

    @Test
    fun given_sameDayAndSameSets_when_suggested_then_orderPushPullLegs() {
        val result = suggest(trained("push", 24), trained("pull", 22, sets = 3), trained("legs", 22, sets = 3))

        assertEquals("pull", result.split)
    }

    @Test
    fun given_setsTie_when_countedThisWeek_then_warmUpsAndOldSetsAreLeftOut() {
        // Both last trained on the 22nd. Legs has more sets in total, but its extras are warm-ups or older than 7 days.
        val pull = workout(at(BERLIN, 2026, 11, 22), programSplit = "pull", sets = List(3) { set(pplTag = "pull") })
        val legs = workout(
            at(BERLIN, 2026, 11, 22, hour = 18),
            programSplit = "legs",
            sets = List(2) { set(pplTag = "legs") } + List(4) { set(pplTag = "legs", kind = SetKind.WARMUP) },
        )
        val oldLegs = workout(at(BERLIN, 2026, 11, 2), programSplit = "legs", sets = List(9) { set(pplTag = "legs") })

        val result = suggest(trained("push", 24), pull, legs, oldLegs)

        assertEquals("legs", result.split) // legs: 2 working sets this week < pull: 3
    }

    @Test
    fun given_noProgram_when_suggested_then_splitFromSetTags() {
        val pullByTags = workout(at(BERLIN, 2026, 11, 24), sets = List(3) { set(pplTag = "pull") })

        val result = suggest(trained("push", 23), pullByTags, trained("legs", 23))

        assertEquals("push", result.split) // push and legs tie on the 23rd, same sets → push first
    }

    @Test
    fun given_coreOrUnknownSplitWorkouts_when_suggested_then_ignored() {
        val core = workout(at(BERLIN, 2026, 11, 10), programSplit = "core")

        val result = suggest(trained("push", 24), trained("pull", 23), trained("legs", 22), core)

        assertEquals("legs", result.split)
    }

    @Test
    fun given_futureDatedWorkout_when_suggested_then_ignored() {
        val result = suggest(trained("push", 24), trained("pull", 23), trained("legs", 22), trained("legs", 27))

        assertEquals(SplitSuggestion("legs", LocalDate(2026, 11, 22), daysSince = 3), result)
    }

    @Test
    fun given_trainedToday_when_suggested_then_daysSinceZero() {
        val result = suggest(trained("push", 25, hour = 8), trained("pull", 25), trained("legs", 25, hour = 10))

        assertEquals(SplitSuggestion("push", LocalDate(2026, 11, 25), daysSince = 0), result)
    }

    @Test
    fun given_lateEveningWorkout_when_suggestedInAnotherZone_then_lastTrainedDayFollowsTheZone() {
        // 24 Nov 08:00 in Berlin is 23 Nov 23:00 in Los Angeles.
        val push = workout(at(BERLIN, 2026, 11, 24, hour = 8), programSplit = "push")

        val result = TodaySuggestion.suggest(listOf(push, trained("pull", 24), trained("legs", 24)), now, LOS_ANGELES)

        assertEquals(SplitSuggestion("push", LocalDate(2026, 11, 23), daysSince = 2), result) // LA "now" = 25 Nov 03:00
    }

    // ---- programs ----

    private fun program(id: String, split: String = "push", location: String = "gym", level: String = "beginner") =
        ProgramCandidate(id, split, location, level)

    @Test
    fun given_candidates_when_ranked_then_splitOnly_locationAndLevelFirst_restInOrder() {
        val candidates = listOf(
            program("other-split", split = "pull", location = "home", level = "intermediate"),
            program("nothing-matches", location = "gym", level = "advanced"),
            program("level-only", location = "gym", level = "intermediate"),
            program("location-only", location = "home", level = "advanced"),
            program("both", location = "home", level = "intermediate"),
            program("nothing-matches-2", location = "outdoor", level = "beginner"),
        )

        val ranked = TodaySuggestion.rankPrograms(candidates, "push", location = "home", level = "intermediate")

        assertEquals(
            listOf("both", "location-only", "level-only", "nothing-matches", "nothing-matches-2"),
            ranked.map { it.id },
        )
    }

    @Test
    fun given_noProfileValues_when_ranked_then_callerOrderKept() {
        val candidates = listOf(program("a"), program("b", location = "home"), program("c", level = "advanced"))

        val ranked = TodaySuggestion.rankPrograms(candidates, "push", location = null, level = null)

        assertEquals(listOf("a", "b", "c"), ranked.map { it.id })
    }

    @Test
    fun given_noProgramOfTheSplit_when_ranked_then_empty() {
        val ranked = TodaySuggestion.rankPrograms(listOf(program("a", split = "legs")), "push", "gym", null)

        assertEquals(emptyList(), ranked)
    }
}
