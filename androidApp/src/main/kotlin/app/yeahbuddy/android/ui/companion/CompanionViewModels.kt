// Android ViewModels around the shared companion stores (M10 S6): the Companion tab's gate, the setup screen and the
// chat. Each store comes from Koin (a new one per ViewModel) and is closed when the ViewModel goes, like iOS's
// wrappers call close() when their screen goes away. The ViewModels only forward: every decision is in shared.
package app.yeahbuddy.android.ui.companion

import androidx.lifecycle.ViewModel
import app.yeahbuddy.companion.ChatEvent
import app.yeahbuddy.companion.ChatUiState
import app.yeahbuddy.companion.CompanionChatStore
import app.yeahbuddy.companion.CompanionGate
import app.yeahbuddy.companion.CompanionGateStore
import app.yeahbuddy.companion.CompanionSetupStore
import app.yeahbuddy.companion.CompanionSetupUiState
import app.yeahbuddy.companion.SetupEvent
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

class CompanionGateViewModel(private val store: CompanionGateStore) : ViewModel() {
    val state: StateFlow<CompanionGate> = store.state

    fun refresh() = store.refresh()

    override fun onCleared() = store.close()
}

class CompanionSetupViewModel(private val store: CompanionSetupStore) : ViewModel() {
    val state: StateFlow<CompanionSetupUiState> = store.state
    val events: Flow<SetupEvent> = store.events

    fun onName(s: String) = store.onName(s)

    fun onEmoji(e: String) = store.onEmoji(e)

    fun onPersona(id: String) = store.onPersona(id)

    fun save() = store.save()

    fun onResetAlert(open: Boolean) = store.onResetAlert(open)

    fun reset(deleteMemory: Boolean) = store.reset(deleteMemory)

    override fun onCleared() = store.close()
}

class CompanionChatViewModel(private val store: CompanionChatStore) : ViewModel() {
    val state: StateFlow<ChatUiState> = store.state
    val events: Flow<ChatEvent> = store.events

    /** Every chat intent, for the screen (one object instead of ten lambdas). */
    val actions = ChatActions(
        onInput = store::onInput,
        onSend = store::onSend,
        onSuggestion = store::onSuggestion,
        onRetry = store::onRetry,
        onStartPlan = store::onStartPlan,
        onDismissPlan = store::onDismissPlan,
        onReport = store::onReport,
        onLoadOlder = store::onLoadOlder,
        onUndoMemory = store::onUndoMemory,
    )

    /** After "Edit companion" saved. */
    fun refreshHeader() = store.refreshHeader()

    override fun onCleared() = store.close()
}

/** What the chat screen can ask for; tests pass recording lambdas. */
data class ChatActions(
    val onInput: (String) -> Unit = {},
    val onSend: () -> Unit = {},
    val onSuggestion: (Int) -> Unit = {},
    val onRetry: (messageId: String) -> Unit = {},
    val onStartPlan: (cardId: String) -> Unit = {},
    val onDismissPlan: (cardId: String) -> Unit = {},
    val onReport: (messageId: String, reason: String, comment: String?) -> Unit = { _, _, _ -> },
    val onLoadOlder: () -> Unit = {},
    val onEditCompanion: () -> Unit = {},
    val onUndoMemory: (cardId: String) -> Unit = {},
)
