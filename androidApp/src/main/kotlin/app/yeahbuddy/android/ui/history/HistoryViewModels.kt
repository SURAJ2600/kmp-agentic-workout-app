// Android ViewModels over the shared history stores (s-history-detail, s-muscle-map and the full History list).
// Each store comes from Koin (a factory: one per screen) and onCleared closes it, so its DB observation stops when
// the screen is gone. All the logic — month grouping, paging, set lines, PR marks, delete, shading — is in :shared.
package app.yeahbuddy.android.ui.history

import androidx.lifecycle.ViewModel
import app.yeahbuddy.history.HistoryDetailState
import app.yeahbuddy.history.HistoryDetailStore
import app.yeahbuddy.history.HistoryState
import app.yeahbuddy.history.HistoryStore
import app.yeahbuddy.history.MuscleMapPeriod
import app.yeahbuddy.history.MuscleMapState
import app.yeahbuddy.history.MuscleMapStore
import kotlinx.coroutines.flow.StateFlow

class HistoryViewModel(private val store: HistoryStore) : ViewModel() {
    val state: StateFlow<HistoryState> = store.state

    /** The list scrolled near its end: read 30 more. */
    fun loadMore() = store.loadMore()

    override fun onCleared() = store.close()
}

class HistoryDetailViewModel(private val store: HistoryDetailStore) : ViewModel() {
    val state: StateFlow<HistoryDetailState> = store.state

    fun show(workoutId: String) = store.show(workoutId)

    /** "Repeat this workout"; ActiveWorkoutRoute handles what happens next (open / already active / not found). */
    fun repeat() = store.repeat()

    fun delete() = store.delete()

    fun cancelDelete() = store.cancelDelete()

    fun confirmDelete() = store.confirmDelete()

    override fun onCleared() = store.close()
}

class MuscleMapViewModel(private val store: MuscleMapStore) : ViewModel() {
    val state: StateFlow<MuscleMapState> = store.state

    fun selectPeriod(period: MuscleMapPeriod) = store.selectPeriod(period)

    override fun onCleared() = store.close()
}
