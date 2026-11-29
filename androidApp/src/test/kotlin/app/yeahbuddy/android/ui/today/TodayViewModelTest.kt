// TodayViewModel = thin wrapper over the shared TodayStore (its own tests live in :shared). MockK stands in for the
// store, so these only check that the ViewModel shows the store's state and forwards each intent to it.
package app.yeahbuddy.android.ui.today

import app.yeahbuddy.today.TodayStore
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.test.Test
import kotlin.test.assertSame

class TodayViewModelTest {

    private val state = MutableStateFlow(TodayPreviewData.content)
    private val store = mockk<TodayStore>(relaxed = true) { every { state } returns this@TodayViewModelTest.state }

    @Test
    fun given_store_when_viewModelCreated_then_itShowsTheStoresState() {
        assertSame<Any>(state, TodayViewModel(store).state)
        assertSame(TodayPreviewData.content, TodayViewModel(store).state.value)
    }

    @Test
    fun given_todayCard_when_startTapped_then_storeStartsTheSuggestion() {
        TodayViewModel(store).startSuggested()

        verify(exactly = 1) { store.startSuggested() }
    }

    @Test
    fun given_screen_when_resumedAndRefreshed_then_forwardedToTheStore() {
        val viewModel = TodayViewModel(store)

        viewModel.onResume()
        viewModel.refresh()

        verify(exactly = 1) { store.onResume() }
        verify(exactly = 1) { store.refresh() }
    }
}
