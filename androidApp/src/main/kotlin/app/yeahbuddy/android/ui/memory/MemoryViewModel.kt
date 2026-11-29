// Android ViewModel around the shared MemoryStore (Profile › Memory, s-memory, M11). The store comes from Koin (a new
// one per ViewModel, which loads the list itself) and is closed when the ViewModel goes, like iOS's wrapper calls
// close(). It only forwards: every text and show/hide rule is in MemoryUiState.
package app.yeahbuddy.android.ui.memory

import androidx.lifecycle.ViewModel
import app.yeahbuddy.memory.MemoryEvent
import app.yeahbuddy.memory.MemoryStore
import app.yeahbuddy.memory.MemoryUiState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

class MemoryViewModel(private val store: MemoryStore) : ViewModel() {
    val state: StateFlow<MemoryUiState> = store.state
    val events: Flow<MemoryEvent> = store.events

    /** Every viewer intent, for the screen (one object instead of twelve lambdas). */
    val actions = MemoryActions(
        onRetry = store::refresh,
        onReviewConsent = store::onReviewConsent,
        onEdit = store::onEdit,
        onEditText = store::onEditText,
        onEditCategory = store::onEditCategory,
        onSaveEdit = store::onSaveEdit,
        onCancelEdit = store::onCancelEdit,
        onDelete = store::onDelete,
        onClearAll = store::onClearAll,
        onConfirmClearAll = store::onConfirmClearAll,
        onCancelClearAll = store::onCancelClearAll,
    )

    /** Back from the consent screen: read the list again. */
    fun refresh() = store.refresh()

    override fun onCleared() = store.close()
}

/** What the memory viewer, its edit sheet and its dialog can ask for; tests pass recording lambdas. */
data class MemoryActions(
    val onRetry: () -> Unit = {},
    val onReviewConsent: () -> Unit = {},
    val onEdit: (id: String) -> Unit = {},
    val onEditText: (String) -> Unit = {},
    val onEditCategory: (category: String) -> Unit = {},
    val onSaveEdit: () -> Unit = {},
    val onCancelEdit: () -> Unit = {},
    val onDelete: (id: String) -> Unit = {},
    val onClearAll: () -> Unit = {},
    val onConfirmClearAll: () -> Unit = {},
    val onCancelClearAll: () -> Unit = {},
)
