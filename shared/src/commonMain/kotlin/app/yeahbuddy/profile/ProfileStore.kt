// State holder for the Profile tab (s-profile) and its Account (units, body stats), Training and Privacy & data
// details. Reads the cached profile from ProfileRepository, so it opens offline; every save is kept on the phone and
// uploaded later if needed. Body stats need a current health consent: without one the UI is asked to show s-consent.
// M11: the Memory row ("8 items") is shown to everyone (guests too, Q12); the count is read while consent is current,
// after a consent given on this phone reached the server (else the server answers 403 and the row stays blank).
// M10 follow-up: the Coach row ("🦖 Rex · Friend") shows once the user has a coach (never for a guest) and opens
// "Edit companion"; like body stats, it asks for s-consent first without a current health consent. A fresh install
// doesn't know the style's name yet ("🦖 Rex"): the style list is read once when Profile opens.
package app.yeahbuddy.profile

import app.yeahbuddy.companion.CompanionText
import app.yeahbuddy.memory.MemoryRepository
import app.yeahbuddy.memory.MemoryText
import app.yeahbuddy.model.account.CompanionDto
import app.yeahbuddy.model.account.ProfileDto
import app.yeahbuddy.model.account.Units
import app.yeahbuddy.model.account.UpdateProfileRequest
import app.yeahbuddy.network.ApiResult
import app.yeahbuddy.platform.CurrentYear
import app.yeahbuddy.session.SessionState
import app.yeahbuddy.session.SessionStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ProfileUiState(
    /** Answers, and body stats while the health consent is current (never injuries). */
    val profile: ProfileDto = ProfileDto(),
    /** From the stored birth year; goes up on 1 January. */
    val age: Int? = null,
    /** One of Units / HeightUnits. */
    val weightUnit: String = Units.KG,
    val heightUnit: String = HeightUnits.CM,
    val healthConsent: HealthConsentState = HealthConsentState.NOT_ASKED,
    val busy: Boolean = false,
    /** M11: Profile › Memory. */
    val memoryRow: ProfileMemoryRow = ProfileMemoryRow(show = false, value = null),
    /** The user's coach, for the Privacy footer; null/blank = none yet. */
    val coachName: String? = null,
    /** M10 follow-up: Profile › Coach. */
    val coachRow: ProfileCoachRow = ProfileCoachRow(show = false, value = ""),
) {
    /** Privacy & data › Consent footer: "…; Bolt stops storing health details." ("your coach" without one). */
    val privacyFooter: String get() = MemoryText.privacyFooter(coachName)

    /** Body stats can be opened and edited; otherwise tapping them shows s-consent first. */
    val canEditBodyStats: Boolean get() = healthConsent.isCurrent
}

/** Profile › Memory (MemoryText.PROFILE_ROW). [value]: "8 items" / "1 item"; null = unknown (no consent, offline). */
data class ProfileMemoryRow(val show: Boolean, val value: String?)

/**
 * Profile › Coach (CompanionText.PROFILE_COACH_ROW). [value]: "🦖 Rex · Friend" ("🦖 Rex" before the style's name is
 * known). Hidden without a coach, and for a guest.
 */
data class ProfileCoachRow(val show: Boolean, val value: String)

/**
 * The Training detail's answers (s-profile › Training). Null leaves a field as it is; [trainingDays] (ISO weekdays)
 * must have [daysPerWeek] entries when both are set.
 */
data class TrainingSettings(
    val goal: String?,
    val experience: String?,
    val daysPerWeek: Int?,
    val sessionMinutes: Int?,
    val trainingDays: List<Int>?,
    val locationType: String?,
)

sealed interface ProfileEvent {
    data object Saved : ProfileEvent

    /** The change needs a current health consent: show s-consent (nothing was saved). */
    data object ShowHealthConsent : ProfileEvent

    /** [field] isn't allowed (ProfileRules); nothing was saved. */
    data class Invalid(val field: String) : ProfileEvent

    /** Privacy › AI use turned off: health data is gone from this phone and the server wipes its copy. */
    data object HealthConsentWithdrawn : ProfileEvent
}

class ProfileStore(
    private val session: SessionStore,
    private val profiles: ProfileRepository,
    private val currentYear: CurrentYear,
    private val scope: CoroutineScope = MainScope(), // Android passes viewModelScope; iOS calls close()
    /** M11: the Memory row's count; null = no Memory row (an app that doesn't show the viewer yet). */
    private val memory: MemoryRepository? = null,
    /** The coach on this phone (CompanionRepository's cached one); null = none yet. */
    private val coach: () -> CompanionDto? = { null },
    /** Its style's name (CompanionRepository.cachedPersonaName); null = not known yet. */
    private val coachStyle: () -> String? = { null },
    /** Reads the style list once (CompanionRepository.personas), so [coachStyle] knows the name on a fresh install. */
    private val loadCoachStyle: suspend () -> Unit = {},
) {
    private val _state = MutableStateFlow(
        coachState(ProfileUiState(memoryRow = ProfileMemoryRow(memory != null, value = null))),
    )
    val state: StateFlow<ProfileUiState> = _state.asStateFlow()

    private val _events = Channel<ProfileEvent>(Channel.BUFFERED)
    val events: Flow<ProfileEvent> = _events.receiveAsFlow()

    private var countJob: Job? = null
    private var styleJob: Job? = null

    init {
        scope.launch {
            combine(profiles.snapshot, profiles.weightUnit, profiles.heightUnit) { snap, weight, height ->
                Triple(snap, weight, height)
            }.collect { (snap, weight, height) ->
                _state.update {
                    it.copy(
                        profile = snap.profile,
                        age = snap.profile.birthYear?.let { year -> ProfileRules.ageFor(year, currentYear.get()) },
                        weightUnit = weight,
                        heightUnit = height,
                        healthConsent = snap.healthConsent,
                    )
                }
            }
        }
        if (memory != null) {
            scope.launch {
                profiles.snapshot.map { it.healthConsent.isCurrent }.distinctUntilChanged().collect(::loadMemoryCount)
            }
            scope.launch { profiles.healthConsentSent.collect { refreshMemory() } }
        }
        loadCoachStyleIfMissing()
    }

    /**
     * M11: the Profile tab is shown (again): the coach row (name + style) and the Memory row's count are read
     * afresh (a chat may have made the coach or saved a memory meanwhile). One count at a time: a show while one
     * loads asks nothing more.
     */
    fun onShown() {
        refreshCoach()
        loadCoachStyleIfMissing()
        if (memory == null || countJob?.isActive == true) return
        countJob = scope.launch { loadMemoryCount(profiles.snapshot.value.healthConsent.isCurrent) }
    }

    /** M11: the Memory row's count again, even while one loads (back from the viewer, which may have deleted some). */
    fun refreshMemory() {
        refreshCoach()
        countJob = scope.launch { loadMemoryCount(profiles.snapshot.value.healthConsent.isCurrent) }
    }

    /** The coach row and the Privacy footer's name again (back on Profile, or after "Edit companion" saved). */
    fun refreshCoach() = _state.update(::coachState)

    /** Account › Units: kg or lb (also how M05 shows set weights). */
    fun onWeightUnitChange(units: String) {
        scope.launch { profiles.setWeightUnit(uid(), units) }
    }

    /** Account › Height: cm or ft-in (HeightUnits); a display choice on this phone. */
    fun onHeightUnitChange(unit: String) = profiles.setHeightUnit(unit)

    /** Profile › Body stats or Coach row: [ProfileEvent.ShowHealthConsent] first when there is no current consent. */
    fun onBodyStatsOpened() {
        if (!_state.value.canEditBodyStats) scope.launch { _events.send(ProfileEvent.ShowHealthConsent) }
    }

    /** Training detail: only the set fields change. */
    fun saveTraining(training: TrainingSettings) = save(
        UpdateProfileRequest(
            goal = training.goal,
            experience = training.experience,
            daysPerWeek = training.daysPerWeek,
            sessionMinutes = training.sessionMinutes,
            trainingDays = training.trainingDays,
            locationType = training.locationType,
        ),
    )

    /** Body stats in cm and kg (convert with BodyUnits first). Null leaves a value as it is (no clearing in M04). */
    fun saveBodyStats(heightCm: Double?, weightKg: Double?, age: Int?, sex: String?) = save(
        UpdateProfileRequest(
            heightCm = heightCm,
            weightKg = weightKg,
            birthYear = age?.let { ProfileRules.birthYearForAge(it, currentYear.get()) },
            sex = sex,
        ),
    )

    /**
     * Privacy & data › AI use off, after the confirm dialog: records health_ai=false. Body stats leave this phone at
     * once; the server deletes them and the onboarding injuries when it gets the answer (offline: on the next sync).
     */
    fun withdrawHealthConsent() = runBusy {
        profiles.recordHealthConsent(uid(), granted = false, confirmAge = false)
        ProfileEvent.HealthConsentWithdrawn
    }

    /** iOS calls this when the screen goes away (Android's viewModelScope cancels itself). */
    fun close() = scope.cancel()

    private fun save(request: UpdateProfileRequest) = runBusy {
        when (val result = profiles.saveProfile(uid(), request)) {
            ProfileSaveResult.Saved -> ProfileEvent.Saved
            ProfileSaveResult.NeedsHealthConsent -> ProfileEvent.ShowHealthConsent
            is ProfileSaveResult.Invalid -> ProfileEvent.Invalid(result.field)
        }
    }

    // Not busy any more before the event goes out: a screen that saves again as soon as it sees "Saved" isn't
    // mistaken for a double tap.
    private fun runBusy(work: suspend () -> ProfileEvent) {
        if (_state.value.busy) return // a double tap saves once
        _state.update { it.copy(busy = true) }
        scope.launch {
            val event = try {
                work()
            } finally {
                _state.update { it.copy(busy = false) }
            }
            _events.send(event)
        }
    }

    /**
     * Without a current consent the server hides the list (403): no count, the row stays. A consent given on this phone
     * may still wait for its upload: sent first (like the companion gate), so the list isn't asked for too early.
     */
    private suspend fun loadMemoryCount(consentCurrent: Boolean) {
        val repo = memory ?: return
        if (consentCurrent) uid()?.let { profiles.flush(it) }
        val count = if (consentCurrent) (repo.list() as? ApiResult.Ok)?.value?.count else null
        _state.update { it.copy(memoryRow = it.memoryRow.copy(value = count?.let(MemoryText::itemCount))) }
    }

    /** A coach is shown but its style's name isn't cached (fresh install): read the style list once, then the row. */
    private fun loadCoachStyleIfMissing() {
        if (!_state.value.coachRow.show || coachStyle() != null || styleJob?.isActive == true) return
        styleJob = scope.launch {
            loadCoachStyle()
            refreshCoach()
        }
    }

    private fun coachState(state: ProfileUiState): ProfileUiState {
        val current = coach()
        val shown = current?.takeUnless { (session.state.value as? SessionState.Ready)?.isGuest == true }
        val value = shown?.let { CompanionText.coachRowValue(it.emoji, it.name, coachStyle()) }
        return state.copy(
            coachName = current?.name,
            coachRow = ProfileCoachRow(show = shown != null, value = value ?: ""),
        )
    }

    private fun uid(): String? = (session.state.value as? SessionState.Ready)?.uid
}
