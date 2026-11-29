// Android ViewModel around the shared PrivacyStore (Profile › Privacy & data, s-privacy, M17). The store comes from
// Koin (a new one per ViewModel: Profile drops it when the screen closes, so reopening reads the export afresh) and
// is closed when the ViewModel goes. It only forwards, except for Android's own part of saving an export below API 29:
// writing the file to the place the user picked.
package app.yeahbuddy.android.ui.profile

import android.content.ContentResolver
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.yeahbuddy.privacy.ExportFile
import app.yeahbuddy.privacy.PrivacyEvent
import app.yeahbuddy.privacy.PrivacyStore
import app.yeahbuddy.privacy.PrivacyUiState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

class PrivacyViewModel(private val store: PrivacyStore) : ViewModel() {
    val state: StateFlow<PrivacyUiState> = store.state
    val events: Flow<PrivacyEvent> = store.events

    /** Every screen intent (one object instead of nine lambdas). */
    val actions = PrivacyActions(
        onToggle = store::onToggle,
        onConfirmWithdraw = store::onConfirmWithdraw,
        onCancelWithdraw = store::onCancelWithdraw,
        onExport = store::onExport,
        onDelete = store::onDelete,
        onConfirmDelete = store::onConfirmDelete,
        onCancelDelete = store::onCancelDelete,
    )

    /** The downloaded export waiting for the user to pick a place (API 26–28; kept across rotation). */
    private var pending: ExportFile? = null

    fun onVisible() = store.onVisible()

    fun onHidden() = store.onHidden()

    /** The store handed over [file]; the screen opens the system's "Save as" next. */
    fun awaitPicker(file: ExportFile) {
        pending = file
    }

    /** "Save as" answered: [uri] null = cancelled. Writes the file there and tells the store how it went. */
    fun onPicked(uri: Uri?, resolver: ContentResolver) {
        val file = pending ?: return
        pending = null
        if (uri == null) return store.onExportSaved(saved = false)
        viewModelScope.launch {
            val saved = withContext(Dispatchers.IO) {
                try {
                    resolver.openOutputStream(uri)?.use { it.write(file.bytes) } != null
                } catch (ignored: IOException) {
                    false
                }
            }
            store.onExportSaved(saved)
        }
    }

    override fun onCleared() = store.close()
}

/** What Privacy & data and its dialogs can ask for; tests pass recording lambdas. */
data class PrivacyActions(
    val onToggle: (kind: String, on: Boolean) -> Unit = { _, _ -> },
    val onConfirmWithdraw: () -> Unit = {},
    val onCancelWithdraw: () -> Unit = {},
    val onExport: () -> Unit = {},
    val onDelete: () -> Unit = {},
    val onConfirmDelete: () -> Unit = {},
    val onCancelDelete: () -> Unit = {},
)
