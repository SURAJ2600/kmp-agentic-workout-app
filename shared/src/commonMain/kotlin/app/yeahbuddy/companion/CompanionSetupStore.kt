// State holder for "Create your companion" / "Edit companion" (s-create-companion): name, face, coach style (a persona
// preset) and a live preview line in the chosen style's voice (M10 D6, D7; the tone slider is gone since the coach
// styles follow-up). Defaults: 🦖, the Real coach style, an empty name (required). The name keeps only the characters
// the server allows, at most 24. M17: editing an existing companion adds "Reset companion" last (s-companion-settings),
// which asks first in a 3-choice alert: reset (memory kept), reset and delete memory, or Cancel.
package app.yeahbuddy.companion

import app.yeahbuddy.model.account.CompanionDto
import app.yeahbuddy.model.companion.CompanionRules
import app.yeahbuddy.model.companion.PersonaPresetDto
import app.yeahbuddy.network.ApiResult
import app.yeahbuddy.network.AppError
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

data class CompanionSetupUiState(
    val personas: List<PersonaPresetDto> = emptyList(),
    val name: String = "",
    val emoji: String = CompanionRules.ALLOWED_FACES.first(),
    val personaId: String? = null,
    /** "🦖 Rex: Let's get moving." (empty until the personas loaded). */
    val previewLine: String = "",
    val canSave: Boolean = false,
    val busy: Boolean = false,
    /** A load or save that failed; null = none. */
    val error: String? = null,
    /** Changing an existing companion ("Edit companion") rather than creating one. */
    val isEdit: Boolean = false,
    val title: String = CompanionText.SETUP_TITLE,
    val faces: List<String> = CompanionRules.ALLOWED_FACES,
    /** The personas are loading. */
    val loading: Boolean = true,
    /** "Reset companion" shows: only when editing an existing companion. */
    val canReset: Boolean = false,
    /** The reset alert is open. */
    val confirmingReset: Boolean = false,
    /** The alert's title, "Reset Rex?" (the saved name, not the one being typed). */
    val resetTitle: String = "",
)

sealed interface SetupEvent {
    /** Saved on the server: close the screen (the gate's refresh() then opens the chat). */
    data object Saved : SetupEvent

    /** Reset on the server: close the screen; the Companion tab shows setup again (CompanionRepository.resets). */
    data object Reset : SetupEvent
}

class CompanionSetupStore(
    private val repo: CompanionRepository,
    private val scope: CoroutineScope = MainScope(), // Android passes viewModelScope; iOS calls close()
) {
    private val _state = MutableStateFlow(CompanionSetupUiState())
    val state: StateFlow<CompanionSetupUiState> = _state.asStateFlow()

    private val _events = Channel<SetupEvent>(Channel.BUFFERED)
    val events: Flow<SetupEvent> = _events.receiveAsFlow()

    init {
        scope.launch { load() }
    }

    fun onName(s: String) = edit { it.copy(name = CompanionNames.clean(s)) }

    fun onEmoji(e: String) {
        if (e in CompanionRules.ALLOWED_FACES) edit { it.copy(emoji = e) }
    }

    fun onPersona(id: String) {
        if (_state.value.personas.any { it.id == id }) edit { it.copy(personaId = id) }
    }

    /** "Save companion": ignored while it can't save (also a double tap). */
    fun save() {
        val form = _state.value
        val personaId = form.personaId
        if (!form.canSave || personaId == null) return
        edit { it.copy(busy = true, error = null) }
        scope.launch {
            val result = repo.saveCompanion(CompanionDto(form.name.trim(), form.emoji, personaId))
            edit { it.copy(busy = false, error = (result as? ApiResult.Failure)?.let { CompanionText.SETUP_FAILED }) }
            if (result is ApiResult.Ok) _events.send(SetupEvent.Saved)
        }
    }

    /** "Reset companion" ([open]) or the alert's Cancel. */
    fun onResetAlert(open: Boolean) {
        if (!open || _state.value.canReset) edit { it.copy(confirmingReset = open) }
    }

    /** One of the alert's reset buttons; [deleteMemory] = "Reset and delete memory". Ignored while busy. */
    fun reset(deleteMemory: Boolean) {
        if (!_state.value.canReset) return
        edit { it.copy(confirmingReset = false, busy = true, error = null) }
        scope.launch {
            val result = repo.reset(deleteMemory)
            edit { it.copy(busy = false, error = (result as? ApiResult.Failure)?.let { CompanionText.RESET_FAILED }) }
            if (result is ApiResult.Ok) _events.send(SetupEvent.Reset)
        }
    }

    /** iOS calls this when the screen goes away (Android's viewModelScope cancels itself). */
    fun close() = scope.cancel()

    private suspend fun load() {
        val existing = repo.cachedCompanion() ?: (repo.companion() as? ApiResult.Ok)?.value

        // The user's own coach shows even when the style list fails, so an edit never looks like "Create".
        fun CompanionSetupUiState.withExisting() = existing?.let { e ->
            copy(
                name = e.name,
                emoji = e.emoji,
                isEdit = true,
                title = CompanionText.EDIT_TITLE,
                resetTitle = CompanionText.resetTitle(e.name),
            )
        } ?: copy(isEdit = false, title = CompanionText.SETUP_TITLE)
        when (val personas = repo.personas()) {
            is ApiResult.Ok -> edit { form ->
                val list = personas.value
                form.withExisting().copy(
                    personas = list,
                    personaId = existing?.personaPresetId?.takeIf { id -> list.any { it.id == id } }
                        ?: (list.firstOrNull { it.key == DEFAULT_PERSONA } ?: list.firstOrNull())?.id,
                    loading = false,
                )
            }

            is ApiResult.Failure -> edit {
                it.withExisting().copy(loading = false, error = loadError(personas.error))
            }
        }
    }

    private fun loadError(error: AppError) =
        if (error == AppError.Offline) CompanionText.offline("") else CompanionText.SETUP_LOAD_FAILED

    /** Applies [change], then recomputes the preview and whether Save works. */
    private fun edit(change: (CompanionSetupUiState) -> CompanionSetupUiState) = _state.update { old ->
        val form = change(old)
        val persona = form.personas.firstOrNull { it.id == form.personaId }
        // A server older than the coach styles sends no sampleLine: its middle (balanced) line instead.
        val sample = persona?.let { it.sampleLine.ifEmpty { null } ?: it.sampleLines.getOrNull(1) }
        form.copy(
            previewLine = sample?.let { CompanionText.preview(form.emoji, form.name, it) } ?: "",
            canSave = !form.busy && persona != null && CompanionNames.isValid(form.name),
            canReset = form.isEdit && !form.busy,
        )
    }

    private companion object {
        const val DEFAULT_PERSONA = "coach"
    }
}

/** The name rule the server applies: 1–24 letters, digits, spaces and ' ’ . - (trimmed). */
object CompanionNames {
    private val allowed = Regex("[\\p{L}\\p{N} '’.-]")

    /** Drops characters the server would refuse and anything past 24. */
    fun clean(input: String): String = input.filter { allowed.matches(it.toString()) }.take(CompanionRules.NAME_MAX)

    fun isValid(name: String): Boolean = name.trim().let { it.isNotEmpty() && it.length <= CompanionRules.NAME_MAX } &&
        name.all { allowed.matches(it.toString()) }
}
