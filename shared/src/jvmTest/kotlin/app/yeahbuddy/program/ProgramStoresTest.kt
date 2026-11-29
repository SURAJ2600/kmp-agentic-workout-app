// Programs list and detail over a real local catalog: zero programs, grouping by split, hidden programs and items,
// the Gym / Home / Bodyweight switch and the suggested weight.
package app.yeahbuddy.program

import app.yeahbuddy.testing.WorkoutFixtures.exercise
import app.yeahbuddy.testing.WorkoutFixtures.item
import app.yeahbuddy.testing.WorkoutFixtures.program
import app.yeahbuddy.workout.WorkoutTestGraph
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

class ProgramStoresTest {

    private val g = WorkoutTestGraph().apply {
        catalog(
            exercise("row", "Barbell row", mechanic = "compound"),
            exercise("curl", "Hammer curl", mechanic = "isolation"),
            exercise("gone", "Gone", hidden = true),
        )
    }
    private val repo = ProgramRepository(g.db, io = Dispatchers.Unconfined)

    private fun TestScope.list() = ProgramListStore(repo, backgroundScope).also { runCurrent() }.state.value

    private fun TestScope.detail(id: String): ProgramDetailState {
        val store = ProgramDetailStore(repo, g.repo, g.units, backgroundScope)
        store.show(id)
        runCurrent()
        return store.state.value
    }

    @Test
    fun given_noPrograms_when_listed_then_empty() = runTest {
        assertEquals(ProgramListState.Empty, list())
    }

    @Test
    fun given_programs_when_listed_then_groupedBySplit_gymHomeBodyweightInOrder_hiddenOnesLeftOut() = runTest {
        g.program(program("legs-gym", "Legs", split = "legs"), item("legs-gym", 0, "row"))
        g.program(program("pull-bw", "Pull", split = "pull", location = "bodyweight"), item("pull-bw", 0, "row"))
        g.program(
            program("pull-gym", "Pull", split = "pull"),
            item("pull-gym", 0, "row", sets = 4),
            item("pull-gym", 1, "curl", sets = 3),
            item("pull-gym", 2, "gone"),
        )
        g.program(program("secret", "Secret", hidden = true), item("secret", 0, "row"))
        g.program(program("all-hidden", "Ghost", split = "core"), item("all-hidden", 0, "gone"))

        val groups = assertIs<ProgramListState.Content>(list()).groups

        assertEquals(listOf("Pull", "Legs"), groups.map { it.label })
        assertEquals("Back, biceps, rear delts", groups.first().muscles)
        val pull = groups.first().programs
        assertEquals(listOf("Gym", "Bodyweight"), pull.map { it.locationLabel })
        // 4 × (40 s + 90 s) + 3 × (40 s + 60 s) = 820 s ≈ 14 min → 15
        assertEquals("2 ex · 15 min", pull.first().summary)
    }

    @Test
    fun given_aProgramWithAHiddenItem_when_shown_then_itIsLeftOutAndCounted_withVariantsAndNextWeight() = runTest {
        g.program(
            program("pull-gym", "Pull", split = "pull", level = "intermediate"),
            item("pull-gym", 0, "row", sets = 4, repMin = 8, repMax = 8),
            item("pull-gym", 1, "gone"),
            item("pull-gym", 2, "curl", sets = 3, repMin = 10, repMax = 12),
        )
        g.program(program("pull-home", "Pull", split = "pull", level = "intermediate", location = "home_dumbbells"))
        g.program(program("pull-easy", "Pull", split = "pull", level = "beginner", location = "bodyweight"))
        g.logSession("row", 80.0 to 12, 80.0 to 12)

        val program = assertIs<ProgramDetailState.Content>(detail("pull-gym")).program

        assertEquals(listOf("Barbell row", "Hammer curl"), program.items.map { it.name })
        assertEquals(listOf(1, 2), program.items.map { it.number })
        assertEquals(listOf("4 × 8", "3 × 10–12"), program.items.map { it.setsReps })
        assertEquals("82.5 kg", program.items.first().weight) // 80 × 12 hit 8: +2.5
        assertNull(program.items.last().weight) // never done
        assertEquals("1 exercise unavailable", program.unavailable)
        assertEquals("Intermediate", program.level)
        assertEquals(listOf("Gym" to true, "Home" to false), program.variants.map { it.label to it.selected })
    }

    @Test
    fun given_aHiddenProgram_when_shown_then_notFound() = runTest {
        g.program(program("secret", "Secret", hidden = true), item("secret", 0, "row"))

        assertEquals(ProgramDetailState.NotFound, detail("secret"))
    }
}
