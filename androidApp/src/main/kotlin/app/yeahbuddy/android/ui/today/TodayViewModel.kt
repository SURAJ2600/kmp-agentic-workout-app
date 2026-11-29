// Android ViewModel = lifecycle wrapper around the shared TodayStore (s-today). All logic lives in :shared; the store
// comes from Koin (a factory: one per Today screen), and onCleared closes it, so its DB observation stops when the
// screen is gone — the same job viewModelScope does for the stores this ViewModel would otherwise build itself.
package app.yeahbuddy.android.ui.today

import androidx.lifecycle.ViewModel
import app.yeahbuddy.today.TodayState
import app.yeahbuddy.today.TodayStore
import kotlinx.coroutines.flow.StateFlow

class TodayViewModel(private val store: TodayStore) : ViewModel() {
    val state: StateFlow<TodayState> = store.state

    /** The dev server card's Refresh. */
    fun refresh() = store.refresh()

    /** The screen came back: the store rolls the 7-day window if the day changed meanwhile. */
    fun onResume() = store.onResume()

    /** The Today card's Start workout; ActiveWorkoutRoute handles what happens next (open / already active). */
    fun startSuggested() = store.startSuggested()

    override fun onCleared() = store.close()
}
