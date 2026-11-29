// M17: state holder for Privacy & data (s-privacy). The four consent switches come from the profile cache (the
// history is read again when the screen opens); the export row follows the newest export request, polling it every
// 3 s only while the screen is visible and the export is still open (reopening the screen resumes it: rule 8); Delete
// account asks first, then the session deletes. Every write runs in the app scope, started at once and not
// cancellable (the M07 lesson): closing the screen right after a tap can't lose it; its answer only updates a screen
// that is still open.
package app.yeahbuddy.privacy

import app.yeahbuddy.memory.MemoryText
import app.yeahbuddy.memory.writeNow
import app.yeahbuddy.model.account.ConsentKinds
import app.yeahbuddy.model.account.DataRequestDto
import app.yeahbuddy.model.account.DataRequestStatus
import app.yeahbuddy.network.ApiResult
import app.yeahbuddy.network.AppError
import app.yeahbuddy.platform.SystemZone
import app.yeahbuddy.platform.ZoneSource
import app.yeahbuddy.profile.ProfileRepository
import app.yeahbuddy.profile.ProfileSnapshot
import app.yeahbuddy.session.SessionState
import app.yeahbuddy.session.SessionStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

sealed interface PrivacyEvent {
    /** The health switch was turned on: open s-consent (it records the grant). */
    data object OpenHealthConsent : PrivacyEvent

    /** iOS ad tracking row: open iOS Settings (ATT decides there). */
    data object OpenAdSettings : PrivacyEvent

    /** Downloaded, but this phone needs the user to choose where it goes: answer with [PrivacyStore.onExportSaved]. */
    class SaveExport(val file: ExportFile) : PrivacyEvent
}

/** How a download ended, decided in the app scope. */
private sealed interface Download {
    data class Saved(val outcome: ExportSaveOutcome, val file: ExportFile) : Download

    data class Failed(val failure: ApiResult.Failure) : Download
}

@Suppress("TooManyFunctions") // one intent per control on the screen and its two dialogs
class PrivacyStore(
    private val session: SessionStore,
    private val profiles: ProfileRepository,
    private val repo: PrivacyRepository,
    private val saver: ExportFileSaver,
    /** App-wide: writes run here so closing the screen doesn't cancel them. */
    private val appScope: CoroutineScope,
    /** iOS: ad tracking opens Settings, the delete row names the App Store, no "Saved to Downloads". */
    private val ios: Boolean,
    /** For the consent footer ("…; Bolt stops storing health details."). */
    private val coachName: () -> String? = { null },
    private val zones: ZoneSource = SystemZone,
    private val clock: Clock = Clock.System,
    private val pollEvery: Duration = POLL_EVERY,
    private val scope: CoroutineScope = MainScope(), // Android passes viewModelScope; iOS calls close()
) {
    private val _state = MutableStateFlow(
        PrivacyUiState(
            toggles = toggles(profiles.snapshot.value),
            consentFooter = MemoryText.privacyFooter(coachName()),
            deleteSubtitle = PrivacyText.deleteSubtitle(ios),
        ),
    )
    val state: StateFlow<PrivacyUiState> = _state.asStateFlow()

    private val _events = Channel<PrivacyEvent>(Channel.BUFFERED)
    val events: Flow<PrivacyEvent> = _events.receiveAsFlow()

    private var phase = ExportPhase.IDLE
    private var request: DataRequestDto? = null
    private var visible = false
    private var poll: Job? = null

    init {
        scope.launch {
            profiles.snapshot.collect { snapshot -> _state.update { it.copy(toggles = toggles(snapshot)) } }
        }
        scope.launch { profiles.refreshConsents() } // a choice made on another phone shows
    }

    /** The screen is showing (Android: resumed; iOS: onAppear): reads the export's state and polls while it is open. */
    fun onVisible() {
        visible = true
        scope.launch { loadExport() }
    }

    /** The screen went away (or the app to the background): polling stops until [onVisible]. */
    fun onHidden() {
        visible = false
        poll?.cancel()
        poll = null
    }

    // ---- consent switches ----

    /** A switch was flipped to [on]. Health on opens s-consent; health off asks first; the rest record at once. */
    fun onToggle(kind: String, on: Boolean) {
        when {
            kind == ConsentKinds.HEALTH_AI && on -> send(PrivacyEvent.OpenHealthConsent)
            kind == ConsentKinds.HEALTH_AI -> _state.update { it.copy(confirmWithdraw = true) }
            kind == ConsentKinds.AD_TRACKING && ios -> send(PrivacyEvent.OpenAdSettings)
            else -> appScope.writeNow { profiles.recordOptionalConsent(uid(), kind, on) }
        }
    }

    /** "Turn off" in the withdraw dialog: records health_ai = no (the server wipes body stats and memories). */
    fun onConfirmWithdraw() {
        if (!_state.value.confirmWithdraw) return
        _state.update { it.copy(confirmWithdraw = false) }
        appScope.writeNow { profiles.recordHealthConsent(uid(), granted = false, confirmAge = false) }
    }

    fun onCancelWithdraw() = _state.update { it.copy(confirmWithdraw = false) }

    // ---- export ----

    /** The export row: starts an export, or downloads the ready one. Ignored while one is on its way. */
    fun onExport() {
        when (phase) {
            ExportPhase.STARTING, ExportPhase.PREPARING, ExportPhase.DOWNLOADING -> Unit
            ExportPhase.READY, ExportPhase.SAVED -> download()
            ExportPhase.IDLE, ExportPhase.FAILED -> startExport()
        }
    }

    /** The user's answer to [PrivacyEvent.SaveExport]: [saved] = the file was written where they chose. */
    fun onExportSaved(saved: Boolean) {
        if (phase == ExportPhase.DOWNLOADING) setExport(if (saved) ExportPhase.SAVED else ExportPhase.READY)
    }

    private fun startExport() {
        setExport(ExportPhase.STARTING)
        val sent = appScope.writeNow { repo.requestExport() }
        scope.launch {
            when (val result = sent.await()) {
                is ApiResult.Ok -> show(result.value)
                is ApiResult.Failure -> setExport(ExportPhase.FAILED, offline = result.error == AppError.Offline)
            }
        }
    }

    private fun download() {
        val id = request?.id ?: return
        setExport(ExportPhase.DOWNLOADING)
        val done = appScope.writeNow {
            when (val file = repo.download(id)) {
                is ApiResult.Ok -> Download.Saved(saver.save(file.value), file.value)
                is ApiResult.Failure -> Download.Failed(file)
            }
        }
        scope.launch {
            when (val result = done.await()) {
                is Download.Saved -> onDownloaded(result)
                is Download.Failed -> onDownloadFailed(result.failure)
            }
        }
    }

    private suspend fun onDownloaded(result: Download.Saved) {
        when (result.outcome) {
            ExportSaveOutcome.SAVED -> setExport(ExportPhase.SAVED)
            ExportSaveOutcome.NEEDS_PICKER -> _events.send(PrivacyEvent.SaveExport(result.file))
            ExportSaveOutcome.FAILED -> setExport(ExportPhase.FAILED)
        }
    }

    private suspend fun onDownloadFailed(failure: ApiResult.Failure) {
        when {
            failure.error == AppError.Offline -> setExport(ExportPhase.READY, offline = true)

            // Expired (or gone) since the list was read: show what the server has now.
            (failure.error as? AppError.Api)?.httpStatus == AppError.Api.HTTP_NOT_FOUND -> {
                setExport(ExportPhase.IDLE)
                loadExport()
            }

            else -> setExport(ExportPhase.FAILED)
        }
    }

    // Reads the newest export. Offline keeps what is shown; a tap in progress (starting, downloading) is left alone.
    private suspend fun loadExport() {
        val latest = repo.latestExport()
        if (phase == ExportPhase.STARTING || phase == ExportPhase.DOWNLOADING) return
        when (latest) {
            is ApiResult.Ok -> show(latest.value)
            is ApiResult.Failure -> if (latest.error == AppError.Offline) setExport(phase, offline = true)
        }
    }

    private fun show(latest: DataRequestDto?) {
        request = latest
        val until = latest?.downloadUntil
        setExport(
            when (latest?.status) {
                DataRequestStatus.QUEUED, DataRequestStatus.RUNNING -> ExportPhase.PREPARING

                DataRequestStatus.FAILED -> ExportPhase.FAILED

                DataRequestStatus.DONE -> if (until == null ||
                    until > clock.now()
                ) {
                    ExportPhase.READY
                } else {
                    ExportPhase.IDLE
                }

                else -> ExportPhase.IDLE
            },
        )
        if (phase == ExportPhase.PREPARING) startPolling()
    }

    private fun startPolling() {
        if (!visible || poll?.isActive == true) return
        poll = scope.launch {
            while (phase == ExportPhase.PREPARING) {
                delay(pollEvery)
                loadExport()
            }
        }
    }

    private fun setExport(next: ExportPhase, offline: Boolean = false) {
        phase = next
        val row = PrivacyRows.export(next, request?.downloadUntil, zones.zone(), offline, ios)
        _state.update { it.copy(export = row) }
    }

    // ---- delete account ----

    fun onDelete() {
        if (_state.value.deleting) return
        val guestNote = PrivacyText.DELETE_GUEST_NOTE.takeIf { ready()?.isGuest == true }
        _state.update { it.copy(confirmDelete = true, deleteStatus = null, deleteGuestNote = guestNote) }
    }

    fun onCancelDelete() = _state.update { it.copy(confirmDelete = false) }

    /**
     * "Delete account" in the dialog. Accepted → the session shows Welcome with the notice (this screen goes away).
     * Offline → "You're offline…", any other failure → "Couldn't delete…"; nothing changes and the row is enabled.
     */
    fun onConfirmDelete() {
        if (!_state.value.confirmDelete || _state.value.deleting) return
        // A local guest has no account on the server yet: it was offline when it started.
        if (uid() == null) return _state.update { it.copy(confirmDelete = false, deleteStatus = PrivacyText.OFFLINE) }
        _state.update { it.copy(confirmDelete = false, deleting = true) }
        val sent = appScope.writeNow { session.deleteAccount() }
        scope.launch {
            val status = when ((sent.await() as? ApiResult.Failure)?.error) {
                null -> null
                AppError.Offline -> PrivacyText.OFFLINE
                else -> PrivacyText.DELETE_FAILED
            }
            _state.update { it.copy(deleting = false, deleteStatus = status) }
        }
    }

    /** iOS calls this when the screen goes away (Android's viewModelScope cancels itself). */
    fun close() = scope.cancel()

    private fun toggles(snapshot: ProfileSnapshot): List<PrivacyToggle> {
        val on =
            snapshot.optionalConsents +
                listOfNotNull(ConsentKinds.HEALTH_AI.takeIf { snapshot.healthConsent.isCurrent })
        return PrivacyRows.toggles(on, ios)
    }

    private fun send(event: PrivacyEvent) {
        scope.launch { _events.send(event) }
    }

    private fun ready(): SessionState.Ready? = session.state.value as? SessionState.Ready

    private fun uid(): String? = ready()?.uid

    private companion object {
        val POLL_EVERY = 3.seconds
    }
}
