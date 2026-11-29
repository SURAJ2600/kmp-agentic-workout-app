// What History detail can ask for: Repeat, and the ⋯ › Delete › confirm steps (the store holds the confirm state).
package app.yeahbuddy.android.ui.history

/** What the detail screen can ask for. */
data class HistoryDetailActions(
    val onRepeat: () -> Unit,
    val onDelete: () -> Unit,
    val onCancelDelete: () -> Unit,
    val onConfirmDelete: () -> Unit,
) {
    companion object {
        val None = HistoryDetailActions({}, {}, {}, {})
    }
}
