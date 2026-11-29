// The Programs list is where the Workouts tab opens (M05), so it must ask the server for new programs itself: an admin
// publishes a program and it shows up without the user first visiting the Exercises grid.
package app.repcoach.program

import app.repcoach.catalog.CatalogTestGraph
import app.repcoach.testing.CatalogFixtures.delta
import app.repcoach.testing.CatalogFixtures.exercise
import app.repcoach.testing.CatalogFixtures.json
import app.repcoach.testing.CatalogFixtures.program
import app.repcoach.testing.awaitUntil
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class ProgramListRefreshTest {

    @Test
    fun given_programPublishedOnServer_when_listOpened_then_itArrivesWithoutVisitingExercises() = runTest {
        val graph = CatalogTestGraph(snapshot = json(delta(4, exercise("row"))), canSync = true)
        graph.answerDelta(delta(5, exercise("row"), programs = listOf(program("pull-gym", listOf("row")))))

        val programs = ProgramRepository(graph.db, io = Dispatchers.Unconfined)
        val store = ProgramListStore(programs, backgroundScope, catalog = graph.repo)
        awaitUntil { store.state.value is ProgramListState.Content }

        val groups = (store.state.value as ProgramListState.Content).groups
        assertEquals(listOf("Program pull-gym"), groups.flatMap { g -> g.programs.map { it.name } })
        assertEquals(1, graph.requests.size)
    }
}
