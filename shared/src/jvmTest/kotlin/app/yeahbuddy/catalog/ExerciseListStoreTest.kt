// The Exercises grid and detail Stores over a real local catalog (in-memory SQLite): debounced search, AND filters,
// the Empty / NoResults states, and refresh keeping the grid when offline.
package app.yeahbuddy.catalog

import app.yeahbuddy.model.catalog.CatalogStatus
import app.yeahbuddy.testing.CatalogFixtures.delta
import app.yeahbuddy.testing.CatalogFixtures.exercise
import app.yeahbuddy.testing.CatalogFixtures.json
import app.yeahbuddy.testing.awaitUntil
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class ExerciseListStoreTest {

    private val library = json(
        delta(
            4,
            exercise("row", name = "Barbell row", bodyPart = "back", equipment = "barbell", featured = true),
            exercise("pull", name = "Pull-up", bodyPart = "back", equipment = "body only"),
            exercise("cable", name = "Cable row", bodyPart = "back", equipment = "cable"),
            exercise("bench", name = "Bench press", bodyPart = "chest", equipment = "barbell", level = "intermediate"),
        ),
    )

    // A local guest by default: no network at all, so every test is deterministic.
    private fun TestScope.store(graph: CatalogTestGraph = CatalogTestGraph(snapshot = library, canSync = false)) =
        ExerciseListStore(graph.repo, scope = backgroundScope).also { runCurrent() }

    private fun ExerciseListStore.names() =
        (state.value.content as? ExerciseListContent.Content)?.exercises?.map { it.name }.orEmpty()

    @Test
    fun given_bundledLibrary_when_started_then_contentFeaturedFirst_withTotalAndOptions() = runTest {
        val store = store()

        assertEquals(listOf("Barbell row", "Bench press", "Cable row", "Pull-up"), store.names())
        assertEquals(4, store.state.value.totalCount)
        assertEquals(listOf("chest", "back"), store.state.value.options.bodyParts.map { it.value }) // library order
        assertFalse(store.state.value.offline) // a guest's bundled catalog is not an offline problem
    }

    @Test
    fun given_typing_when_paused_then_searchRunsOnce_afterTheDebounce() = runTest {
        val store = store()

        store.onQueryChange("ro")
        store.onQueryChange("row")
        advanceTimeBy(100)
        runCurrent()
        assertEquals("row", store.state.value.query) // the field shows the text at once
        assertEquals(4, store.names().size) // but the grid hasn't searched yet

        advanceTimeBy(300)
        runCurrent()
        assertEquals(listOf("Barbell row", "Cable row"), store.names())
    }

    @Test
    fun given_clearedSearch_when_changed_then_appliesWithoutWaiting() = runTest {
        val store = store()
        store.onQueryChange("bench")
        advanceUntilIdle()

        store.onQueryChange("")
        runCurrent()

        assertEquals(4, store.names().size)
    }

    @Test
    fun given_bodyPartAndEquipment_when_selected_then_bothApply_andClearingRestores() = runTest {
        val store = store()

        store.onBodyPartSelected("back")
        store.onEquipmentSelected("barbell")
        runCurrent()
        assertEquals(listOf("Barbell row"), store.names())
        assertEquals(ExerciseFilters(bodyPart = "back", equipment = "barbell"), store.state.value.filters)

        store.onEquipmentSelected(null)
        runCurrent()
        assertEquals(listOf("Barbell row", "Cable row", "Pull-up"), store.names())

        store.onLevelSelected("intermediate")
        store.onClearFilters()
        runCurrent()
        assertEquals(4, store.names().size)
        assertTrue(store.state.value.filters.isEmpty)
    }

    @Test
    fun given_noMatch_when_searched_then_noResults_notEmpty() = runTest {
        val store = store()

        store.onCategorySelected("stretching")
        runCurrent()

        assertEquals(ExerciseListContent.NoResults, store.state.value.content)
    }

    @Test
    fun given_noSnapshotAndNoSync_when_started_then_empty() = runTest {
        val store = store(CatalogTestGraph(snapshot = null, canSync = false))

        assertEquals(ExerciseListContent.Empty, store.state.value.content)
        assertEquals(0, store.state.value.totalCount)
    }

    @Test
    fun given_offline_when_pulledToRefresh_then_offlineHint_andGridKept() = runTest {
        val graph = CatalogTestGraph(snapshot = library, canSync = true).apply { answerOffline() }
        val store = store(graph)
        awaitUntil { store.state.value.offline } // the quiet refresh on start

        store.refresh()
        assertTrue(store.state.value.refreshing)
        awaitUntil { !store.state.value.refreshing }

        assertTrue(store.state.value.offline)
        assertEquals(4, store.names().size)
    }

    @Test
    fun given_adminRenameArrives_when_refreshed_then_gridShowsNewName_andOfflineClears() = runTest {
        val graph = CatalogTestGraph(snapshot = library, canSync = true).apply { answerOffline() }
        val store = store(graph)
        awaitUntil { store.state.value.offline }
        graph.answerDelta(delta(5, exercise("pull", name = "Strict pull-up", bodyPart = "back")))

        store.refresh()
        awaitUntil { !store.state.value.refreshing && "Strict pull-up" in store.names() }

        assertFalse(store.state.value.offline)
    }

    // ---- detail ----

    @Test
    fun given_exercise_when_shown_then_content_andHidingItLaterGivesNotFound() = runTest {
        val graph = CatalogTestGraph(snapshot = library, canSync = false)
        graph.repo.seedIfNeeded()
        val detail = ExerciseDetailStore(graph.repo, scope = backgroundScope)

        detail.show("row")
        runCurrent()
        val content = assertIs<ExerciseDetailState.Content>(detail.state.value)
        assertEquals("Barbell row", content.exercise.name)

        graph.repo.apply(delta(5, exercise("row", status = CatalogStatus.HIDDEN)), since = 4, etag = null)
        runCurrent()
        assertEquals(ExerciseDetailState.NotFound, detail.state.value)
    }

    @Test
    fun given_detailPane_when_anotherExerciseShown_then_switches() = runTest {
        val graph = CatalogTestGraph(snapshot = library, canSync = false)
        graph.repo.seedIfNeeded()
        val detail = ExerciseDetailStore(graph.repo, scope = backgroundScope)

        detail.show("row")
        runCurrent()
        detail.show("bench")
        runCurrent()

        assertEquals("Bench press", assertIs<ExerciseDetailState.Content>(detail.state.value).exercise.name)
    }
}
