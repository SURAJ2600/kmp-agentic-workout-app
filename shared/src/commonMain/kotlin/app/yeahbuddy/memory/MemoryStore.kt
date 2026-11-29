// State holder for the memory viewer (Profile → Memory, s-memory). Loads GET /v1/memories each time it opens (no phone
// cache): the list in 6 groups, or a gate (consent, offline, an older server). Edit opens a sheet; delete is at once
// (Q10); "Delete all memory" asks first. Every write runs in the app scope, started at once and not cancellable (the
// M07 lesson), so a screen closed right after the tap can't lose it; its answer only updates a screen still open.
package app.yeahbuddy.memory

import app.yeahbuddy.companion.CompanionRepository
import app.yeahbuddy.model.memory.MemoryCategory
import app.yeahbuddy.model.memory.MemoryDto
import app.yeahbuddy.model.memory.MemoryLimits
import app.yeahbuddy.model.memory.MemoryPatchRequest
import app.yeahbuddy.network.ApiResult
import app.yeahbuddy.network.AppError
import app.yeahbuddy.network.apiCode
import app.yeahbuddy.platform.SystemZone
import app.yeahbuddy.platform.ZoneSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Clock

@Suppress("TooManyFunctions") // one intent per control on the viewer, its sheet and its dialog
class MemoryStore(
    private val repo: MemoryRepository,
    /** For the coach's name in the intro. */
    private val companion: CompanionRepository,
    /** App-wide: writes run here so closing the screen doesn't cancel them. */
    private val appScope: CoroutineScope,
    private val zones: ZoneSource = SystemZone,
    /** For "Until Fri" vs "Until 12 Dec". */
    private val clock: Clock = Clock.System,
    private val scope: CoroutineScope = MainScope(), // Android passes viewModelScope; iOS calls close()
) {
    private val _state = MutableStateFlow(MemoryUiState())
    val state: StateFlow<MemoryUiState> = _state.asStateFlow()

    private val _events = Channel<MemoryEvent>(Channel.BUFFERED)
    val events: Flow<MemoryEvent> = _events.receiveAsFlow()

    /** What the server last listed, minus what was deleted here since. */
    private var memories: List<MemoryDto> = emptyList()

    /** The list the state's groups were last built from. */
    private var rendered: List<MemoryDto>? = null

    init {
        refresh()
    }

    /** Opening the screen and Retry: reads the list again. */
    fun refresh() {
        update { it.copy(loading = true) }
        scope.launch { load() }
    }

    /** A row's edit button: opens the sheet with its text and group. */
    fun onEdit(id: String) {
        val m = memory(id) ?: return
        update { it.copy(editing = MemoryEditUi(m.id, m.text, MemoryViewer.groupOf(m.category), canSave = false)) }
    }

    fun onEditText(s: String) = updateEditing { it.copy(text = s, error = null) }

    /** [c] is one of [MemoryCategory.GROUP_ORDER]. */
    fun onEditCategory(c: String) {
        if (c in MemoryCategory.GROUP_ORDER) updateEditing { it.copy(category = c, error = null) }
    }

    /** Save: sends only what changed, with the revision it was read at (a stale one gets 409). */
    fun onSaveEdit() {
        val edit = _state.value.editing?.takeIf { it.canSave } ?: return
        val m = memory(edit.id) ?: return
        val text = edit.text.trim()
        val request = MemoryPatchRequest(
            revision = m.revision,
            text = text.takeIf { it != m.text },
            category = edit.category.takeIf { it != MemoryViewer.groupOf(m.category) },
        )
        update { it.copy(busy = true) }
        write({ repo.edit(m.id, request) }) { onEdited(m.id, it) }
    }

    fun onCancelEdit() = update { it.copy(editing = null) }

    /** A row's (or the sheet's) Delete: gone at once (Q10). A failure reads the list again. */
    fun onDelete(id: String) {
        if (memory(id) == null) return
        memories = memories.filterNot { it.id == id }
        update { it.copy(editing = it.editing?.takeUnless { e -> e.id == id }) }
        write({ repo.delete(id) }) { if (it is ApiResult.Failure) load() }
    }

    /** "Delete all memory": asks first. */
    fun onClearAll() {
        if (_state.value.showClearAll) update { it.copy(confirmClearAll = true) }
    }

    fun onConfirmClearAll() {
        if (!_state.value.confirmClearAll) return
        memories = emptyList()
        update { it.copy(confirmClearAll = false, editing = null) }
        write({ repo.clearAll() }) { if (it is ApiResult.Failure) load() }
    }

    fun onCancelClearAll() = update { it.copy(confirmClearAll = false) }

    /** "Review consent" on the gate. */
    fun onReviewConsent() {
        scope.launch { _events.send(MemoryEvent.OpenConsent) }
    }

    /** iOS calls this when the screen goes away (Android's viewModelScope cancels itself). */
    fun close() = scope.cancel()

    private suspend fun load() {
        when (val result = repo.list()) {
            is ApiResult.Ok -> {
                memories = result.value.items
                update { it.copy(loading = false, gate = MemoryGate.READY) }
            }

            is ApiResult.Failure -> {
                memories = emptyList()
                update { it.copy(loading = false, gate = gateOf(result), editing = null, confirmClearAll = false) }
            }
        }
    }

    private suspend fun onEdited(id: String, result: ApiResult<MemoryDto>) {
        update { it.copy(busy = false) }
        when (result) {
            is ApiResult.Ok -> {
                memories = memories.map { if (it.id == id) result.value else it }
                update { it.copy(editing = null) }
            }

            is ApiResult.Failure -> if (result.error == AppError.Offline) {
                updateEditing { it.copy(error = MemoryText.OFFLINE) }
            } else {
                update { it.copy(editing = null) }
                when (result.apiCode()) {
                    MemoryErrorCode.NOT_FOUND -> _events.send(MemoryEvent.Toast(MemoryText.DELETED))
                    MemoryErrorCode.CONFLICT -> _events.send(MemoryEvent.Toast(MemoryText.CHANGED_ELSEWHERE))
                }
                load() // the server's latest (or its gate: consent, …)
            }
        }
    }

    /** Sends [call] in the app scope right away; [then] runs here only while the screen is open. */
    private fun <T> write(call: suspend () -> ApiResult<T>, then: suspend (ApiResult<T>) -> Unit) {
        val sent = appScope.writeNow(call)
        scope.launch { then(sent.await()) }
    }

    private fun gateOf(failure: ApiResult.Failure): MemoryGate = when {
        failure.error == AppError.Offline -> MemoryGate.OFFLINE

        failure.apiCode() == AppError.Api.CONSENT_REQUIRED -> MemoryGate.NEEDS_CONSENT

        (failure.error as? AppError.Api)?.httpStatus == AppError.Api.HTTP_NOT_FOUND -> MemoryGate.UNAVAILABLE

        // older server
        else -> MemoryGate.ERROR
    }

    private fun memory(id: String): MemoryDto? = memories.firstOrNull { it.id == id }

    private fun updateEditing(change: (MemoryEditUi) -> MemoryEditUi) =
        update { s -> s.copy(editing = s.editing?.let(change)) }

    /**
     * Applies [change], then what follows from it: the list's fields only when the list, the gate or loading changed
     * (not on every keystroke in the edit sheet), and always the sheet's Save.
     */
    private fun update(change: (MemoryUiState) -> MemoryUiState) {
        val listChanged = memories !== rendered
        rendered = memories
        _state.update { old ->
            val s = change(old)
            val fresh = listChanged || s.gate != old.gate || s.loading != old.loading
            (if (fresh) withList(s) else s).let { it.copy(editing = it.editing?.copy(canSave = canSave(it))) }
        }
    }

    private fun withList(s: MemoryUiState): MemoryUiState {
        val ready = s.gate == MemoryGate.READY && !s.loading
        val shown = if (ready) memories else emptyList()
        return s.copy(
            intro = MemoryText.intro(companion.cachedCompanion()?.name.orEmpty()),
            countText = shown.size.takeIf { it > 0 }?.let(MemoryText::itemCount),
            groups = zones.zone().let { MemoryViewer.groups(shown, clock.now().toLocalDateTime(it).date, it) },
            emptyText = MemoryText.EMPTY.takeIf { ready && memories.isEmpty() },
            showClearAll = shown.isNotEmpty() || s.gate == MemoryGate.NEEDS_CONSENT,
        )
    }

    private fun canSave(s: MemoryUiState): Boolean {
        val e = s.editing
        val m = e?.let { memory(it.id) } ?: return false
        val text = e.text.trim()
        val changed = text != m.text || e.category != MemoryViewer.groupOf(m.category)
        return !s.busy && changed && text.isNotEmpty() && text.length <= MemoryLimits.TEXT_MAX
    }
}
