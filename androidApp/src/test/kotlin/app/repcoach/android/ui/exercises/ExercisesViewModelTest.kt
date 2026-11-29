// The exercise ViewModels are thin wrappers over the shared Stores: MockK stands in for the catalog repository, and
// we check state flows through and intents reach the repository.
package app.repcoach.android.ui.exercises

import app.repcoach.catalog.CatalogRefresh
import app.repcoach.catalog.CatalogRepository
import app.repcoach.catalog.ExerciseCard
import app.repcoach.catalog.ExerciseDetailState
import app.repcoach.catalog.ExerciseFilters
import app.repcoach.catalog.ExerciseListContent
import app.repcoach.catalog.ExerciseQuery
import app.repcoach.catalog.FilterOptions
import app.repcoach.workout.ActiveWorkoutStore
import app.repcoach.workout.ExerciseHistory
import app.repcoach.workout.WorkoutRepository
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

class ExercisesViewModelTest {

    private val dispatcher = StandardTestDispatcher()
    private val repo = mockk<CatalogRepository>(relaxed = true)
    private val workouts = mockk<WorkoutRepository>()
    private val activeWorkout = mockk<ActiveWorkoutStore>(relaxed = true)
    private val row = ExerciseCard("row", "Barbell row", "Barbell · Intermediate", "pull", imageUrl = null)

    // viewModelScope runs on Dispatchers.Main; a test dispatcher stands in for the Android main thread.
    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        coEvery { repo.refresh() } returns CatalogRefresh.UP_TO_DATE
        every { repo.observeExercises(any()) } returns flowOf(listOf(row))
        every { repo.observeVisibleCount() } returns flowOf(1L)
        every { repo.observeFilterOptions() } returns flowOf(FilterOptions())
    }

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun given_catalog_when_created_then_seedsShowsContent_andQuietlyRefreshes() = runTest(dispatcher) {
        val viewModel = ExercisesViewModel(repo)
        advanceUntilIdle()

        assertEquals(ExerciseListContent.Content(listOf(row)), viewModel.state.value.content)
        coVerify { repo.seedIfNeeded() }
        coVerify(exactly = 1) { repo.refresh() }
    }

    @Test
    fun given_filterSelected_when_applied_then_repositoryQueriedWithIt() = runTest(dispatcher) {
        val viewModel = ExercisesViewModel(repo)
        advanceUntilIdle()

        viewModel.onBodyPartSelected("back")
        advanceUntilIdle()

        verify { repo.observeExercises(ExerciseQuery(filters = ExerciseFilters(bodyPart = "back"))) }
    }

    @Test
    fun given_pullToRefresh_when_offline_then_offlineHint() = runTest(dispatcher) {
        val viewModel = ExercisesViewModel(repo)
        advanceUntilIdle()
        coEvery { repo.refresh() } returns CatalogRefresh.OFFLINE

        viewModel.refresh()
        advanceUntilIdle()

        assertEquals(true, viewModel.state.value.offline)
        assertEquals(false, viewModel.state.value.refreshing)
    }

    @Test
    fun given_detailViewModel_when_shown_then_contentAndHistoryForThatExercise() = runTest(dispatcher) {
        val history = ExerciseHistory(lastTime = "77.5 kg × 8, 8, 7", best = "80 kg × 6")
        every { repo.observeExercise("row") } returns flowOf(ExercisePreviewData.detail)
        every { workouts.observeHistory("row") } returns flowOf(history)
        val viewModel = ExerciseDetailViewModel(repo, workouts, activeWorkout)

        viewModel.show("row")
        advanceUntilIdle()

        assertEquals(ExerciseDetailState.Content(ExercisePreviewData.detail, history), viewModel.state.value)
    }

    @Test
    fun given_shownExercise_when_addToWorkout_then_addedToTheOpenWorkout() = runTest(dispatcher) {
        every { repo.observeExercise("row") } returns flowOf(ExercisePreviewData.detail)
        every { workouts.observeHistory("row") } returns flowOf(ExerciseHistory(null, null))
        val viewModel = ExerciseDetailViewModel(repo, workouts, activeWorkout)
        viewModel.show("row")
        advanceUntilIdle()

        viewModel.onAddToWorkout()

        verify { activeWorkout.addExercise(ExercisePreviewData.detail.id) }
    }
}
