// AppStartup on a fresh install (M07 QA bug 1): a phone signs in, sync pulls a workout, and the person stays on Today.
// History joins the catalog for each exercise's split and muscles, so until the bundled catalog is seeded the workout
// is an untitled "Workout" with no muscles. Seeding at app start (not only when Workouts opens) fixes Today.
package app.yeahbuddy.startup

import app.yeahbuddy.catalog.CatalogRepository
import app.yeahbuddy.catalog.MediaUrlResolver
import app.yeahbuddy.history.DashboardTestGraph
import app.yeahbuddy.network.ApiClient
import app.yeahbuddy.rules.BalanceRow
import app.yeahbuddy.testing.CatalogFixtures
import app.yeahbuddy.today.BalanceRowSets
import io.ktor.client.engine.mock.MockEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class AppStartupTest {

    @Test
    fun given_aPulledWorkoutAndNoCatalogYet_when_theAppStarts_then_TodayShowsItsSplitAndMuscles() = runTest {
        val d = DashboardTestGraph(this, withCatalog = false)
        d.seed("pulled", DashboardTestGraph.FRIDAY_10_00 - HOUR_MS) // as a sync pull writes it: bench, 3 × 60 × 12
        val today = d.today(backgroundScope).also { runCurrent() }
        assertEquals("Workout", today.state.value.recent.single().title) // the bug: no catalog row to join

        AppStartup(catalog(d), backgroundScope).start()
        runCurrent()

        val s = today.state.value
        assertEquals("Push day", s.recent.single().title)
        assertEquals("push", s.recent.single().split)
        assertEquals(BalanceRowSets(BalanceRow.PUSH, "Chest, shoulders", 3), s.balance.first())
        assertEquals("pull", s.suggestion?.split) // push was trained today
    }

    /** The real repository over the dashboard's DB, with a bundled snapshot that knows the bench press. */
    private fun catalog(d: DashboardTestGraph) = CatalogRepository(
        db = d.g.db,
        api = ApiClient(MockEngine { error("app start must not call the server") }, baseUrl = { "http://server/" }),
        snapshot = {
            CatalogFixtures.json(
                CatalogFixtures.delta(
                    1,
                    CatalogFixtures.exercise("bench", primaryMuscles = listOf("chest"), pplTag = "push"),
                ),
            )
        },
        access = { false },
        media = MediaUrlResolver { "http://server/" },
        io = Dispatchers.Unconfined,
    )

    private companion object {
        const val HOUR_MS = 3_600_000L
    }
}
