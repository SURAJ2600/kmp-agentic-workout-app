// State holder for the onboarding questions (s-goal, s-experience, s-schedule, s-location, then s-consent, s-injuries,
// s-body-stats), like an Android wizard ViewModel over an enum of steps. Answers stay in memory until "Finish",
// which saves them all at once through ProfileRepository (encrypted on the phone, uploaded when possible). After
// process death onboarding starts again at the first question.
package app.yeahbuddy.onboarding

import app.yeahbuddy.model.account.InjuryDto
import app.yeahbuddy.model.account.Units
import app.yeahbuddy.model.account.UpdateProfileRequest
import app.yeahbuddy.platform.CurrentYear
import app.yeahbuddy.profile.BodyMap
import app.yeahbuddy.profile.HeightUnits
import app.yeahbuddy.profile.ProfileRepository
import app.yeahbuddy.profile.ProfileRules
import app.yeahbuddy.profile.ProfileSaveResult
import app.yeahbuddy.session.SessionState
import app.yeahbuddy.session.SessionStore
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
import kotlin.time.Clock

/** In order. CONSENT is skipped when the health consent is already current; a "no" there skips the last two. */
enum class OnboardingStep { GOAL, EXPERIENCE, SCHEDULE, LOCATION, CONSENT, INJURIES, BODY_STATS }

/** Every answer so far (null / empty = not answered or skipped). Weights in kg, heights in cm. */
data class OnboardingAnswers(
    val goal: String? = null,
    val experience: String? = null,
    val daysPerWeek: Int? = null,
    /** ISO weekdays 1 = Monday … 7 = Sunday; optional, at most [daysPerWeek]. */
    val trainingDays: List<Int> = emptyList(),
    val sessionMinutes: Int? = null,
    val locationType: String? = null,
    val injuries: List<InjuryDto> = emptyList(),
    val heightCm: Double? = null,
    val weightKg: Double? = null,
    /** Only the birth year is stored (current year − age). */
    val age: Int? = null,
    val sex: String? = null,
)

data class OnboardingUiState(
    val step: OnboardingStep = OnboardingStep.GOAL,
    val answers: OnboardingAnswers = OnboardingAnswers(),
    /** How to show body stats (one of Units / HeightUnits); the answers stay in kg and cm. */
    val weightUnit: String = Units.KG,
    val heightUnit: String = HeightUnits.CM,
    val busy: Boolean = false,
    /** The field ProfileRules refused on Finish (nothing was saved), e.g. "trainingDays". */
    val invalidField: String? = null,
) {
    /** The back arrow is hidden on the first question. */
    val canGoBack: Boolean get() = step != OnboardingStep.GOAL

    /** "Continue" is enabled once the question is answered (Skip is always there). */
    val canContinue: Boolean
        get() = !busy && when (step) {
            OnboardingStep.GOAL -> answers.goal != null

            OnboardingStep.EXPERIENCE -> answers.experience != null

            // Weekdays are optional, but once picked there must be as many as the stepper says.
            OnboardingStep.SCHEDULE ->
                answers.daysPerWeek != null && answers.sessionMinutes != null &&
                    (answers.trainingDays.isEmpty() || answers.trainingDays.size == answers.daysPerWeek)

            OnboardingStep.LOCATION -> answers.locationType != null

            OnboardingStep.CONSENT -> false

            // the consent screen has its own buttons
            OnboardingStep.INJURIES, OnboardingStep.BODY_STATS -> true
        }

    /** The last screen: its button reads "Finish". */
    val isLastStep: Boolean get() = step == OnboardingStep.BODY_STATS
}

sealed interface OnboardingEvent {
    /** Saved: show the app (the gate also turns false). */
    data object Finished : OnboardingEvent
}

@Suppress("TooManyFunctions") // one small intent per answer, as both apps call them
class OnboardingStore(
    private val session: SessionStore,
    private val profiles: ProfileRepository,
    private val clock: Clock,
    private val currentYear: CurrentYear,
    private val scope: CoroutineScope = MainScope(), // Android passes viewModelScope; iOS calls close()
) {
    private val _state = MutableStateFlow(OnboardingUiState())
    val state: StateFlow<OnboardingUiState> = _state.asStateFlow()

    private val _events = Channel<OnboardingEvent>(Channel.BUFFERED)
    val events: Flow<OnboardingEvent> = _events.receiveAsFlow()

    private var finished = false

    init {
        scope.launch { profiles.weightUnit.collect { unit -> _state.update { it.copy(weightUnit = unit) } } }
        scope.launch { profiles.heightUnit.collect { unit -> _state.update { it.copy(heightUnit = unit) } } }
    }

    fun onGoalSelected(goal: String) = answer { it.copy(goal = goal) }

    fun onExperienceSelected(experience: String) = answer { it.copy(experience = experience) }

    /** The days stepper; training days chosen beyond the new count are dropped (latest first). */
    fun onDaysPerWeekChange(days: Int) = answer {
        val count = days.coerceIn(ProfileRules.daysPerWeekRange)
        it.copy(daysPerWeek = count, trainingDays = it.trainingDays.take(count))
    }

    /** A weekday toggle (1 = Monday … 7 = Sunday). Ignored when it would pick more days than the stepper says. */
    fun onTrainingDayToggle(day: Int) = answer {
        val days = it.trainingDays
        when {
            day in days -> it.copy(trainingDays = days - day)
            day !in ProfileRules.daysPerWeekRange || days.size >= (it.daysPerWeek ?: 0) -> it
            else -> it.copy(trainingDays = days + day)
        }
    }

    /** A session-length chip (30/45/60/75; "75+" is 75). */
    fun onSessionMinutesSelected(minutes: Int) = answer { it.copy(sessionMinutes = minutes) }

    fun onLocationSelected(locationType: String) = answer { it.copy(locationType = locationType) }

    /** A body-map region or chip (ProfileRules sides; null for a centre region like the neck). */
    fun onInjuryToggle(bodyArea: String, side: String?) =
        answer { it.copy(injuries = BodyMap.toggleInjury(it.injuries, bodyArea, side)) }

    /** The free-text note of the injury at [bodyArea]; trimmed and cleaned on Finish. */
    fun onInjuryNoteChange(bodyArea: String, note: String) = answer { answers ->
        answers.copy(
            injuries = answers.injuries.map {
                if (it.bodyArea == bodyArea) it.copy(note = note.take(ProfileRules.MAX_NOTE_LENGTH)) else it
            },
        )
    }

    /** In cm (convert ft-in with BodyUnits first); null clears. */
    fun onHeightChange(heightCm: Double?) = answer { it.copy(heightCm = heightCm) }

    /** In kg (convert lb with BodyUnits first); null clears. */
    fun onWeightChange(weightKg: Double?) = answer { it.copy(weightKg = weightKg) }

    fun onAgeChange(age: Int?) = answer { it.copy(age = age) }

    fun onSexSelected(sex: String?) = answer { it.copy(sex = sex) }

    /** "Continue" (or "Finish" on the last question). */
    fun next() {
        val current = _state.value
        if (!current.canContinue) return
        advance(current.step)
    }

    /** Top-right "Skip": forgets this question's answer and moves on. */
    fun skip() {
        val current = _state.value
        if (current.busy || current.step == OnboardingStep.CONSENT) return
        answer { it.withoutAnswerFor(current.step) }
        advance(current.step)
    }

    fun back() = _state.update {
        val previous = when (it.step) {
            OnboardingStep.GOAL -> OnboardingStep.GOAL

            OnboardingStep.EXPERIENCE -> OnboardingStep.GOAL

            OnboardingStep.SCHEDULE -> OnboardingStep.EXPERIENCE

            OnboardingStep.LOCATION -> OnboardingStep.SCHEDULE

            // After "I agree" the consent screen isn't shown again.
            OnboardingStep.CONSENT, OnboardingStep.INJURIES -> OnboardingStep.LOCATION

            OnboardingStep.BODY_STATS -> OnboardingStep.INJURIES
        }
        if (it.busy) it else it.copy(step = previous, invalidField = null)
    }

    /**
     * The consent screen's outcome (HealthConsentStore's events: Agreed → true, NotNow → false). That store records
     * the answer; here a "yes" opens the injury questions and a "no" finishes without injuries or body stats.
     */
    fun onHealthConsentAnswered(agreed: Boolean) {
        if (_state.value.step != OnboardingStep.CONSENT) return
        if (agreed) _state.update { it.copy(step = OnboardingStep.INJURIES) } else finish()
    }

    /** iOS calls this when the screen goes away (Android's viewModelScope cancels itself). */
    fun close() = scope.cancel()

    private fun advance(from: OnboardingStep) {
        val next = when (from) {
            OnboardingStep.GOAL -> OnboardingStep.EXPERIENCE

            OnboardingStep.EXPERIENCE -> OnboardingStep.SCHEDULE

            OnboardingStep.SCHEDULE -> OnboardingStep.LOCATION

            OnboardingStep.LOCATION ->
                if (healthConsentCurrent()) OnboardingStep.INJURIES else OnboardingStep.CONSENT

            OnboardingStep.CONSENT, OnboardingStep.INJURIES -> OnboardingStep.BODY_STATS

            OnboardingStep.BODY_STATS -> null
        }
        if (next == null) finish() else _state.update { it.copy(step = next, invalidField = null) }
    }

    /** Saves every answer at once; a double tap (or Finish after Finish) saves once. */
    private fun finish() {
        if (finished || _state.value.busy) return
        _state.update { it.copy(busy = true) }
        scope.launch {
            try {
                val uid = (session.state.value as? SessionState.Ready)?.uid
                when (val result = profiles.saveProfile(uid, request(), completesOnboarding = true)) {
                    ProfileSaveResult.Saved -> {
                        finished = true
                        _events.send(OnboardingEvent.Finished)
                    }

                    is ProfileSaveResult.Invalid -> _state.update { it.copy(invalidField = result.field) }

                    // No current consent (declined, or withdrawn while answering): the answers go without health data.
                    ProfileSaveResult.NeedsHealthConsent -> {
                        profiles.saveProfile(uid, ProfileRules.withoutHealthData(request()), completesOnboarding = true)
                        finished = true
                        _events.send(OnboardingEvent.Finished)
                    }
                }
            } finally {
                _state.update { it.copy(busy = false) }
            }
        }
    }

    // Every answer; ProfileRepository refuses the health part without a current consent (see finish()).
    private fun request(): UpdateProfileRequest {
        val a = _state.value.answers
        return UpdateProfileRequest(
            goal = a.goal,
            experience = a.experience,
            daysPerWeek = a.daysPerWeek,
            sessionMinutes = a.sessionMinutes,
            locationType = a.locationType,
            trainingDays = a.trainingDays.takeIf { it.isNotEmpty() },
            heightCm = a.heightCm,
            weightKg = a.weightKg,
            birthYear = a.age?.let { ProfileRules.birthYearForAge(it, currentYear.get()) },
            sex = a.sex,
            injuries = a.injuries.takeIf { it.isNotEmpty() },
            onboardingCompletedAt = clock.now(),
        )
    }

    private fun healthConsentCurrent() = profiles.snapshot.value.healthConsent.isCurrent

    private fun answer(change: (OnboardingAnswers) -> OnboardingAnswers) = _state.update {
        if (it.busy) it else it.copy(answers = change(it.answers), invalidField = null)
    }

    private fun OnboardingAnswers.withoutAnswerFor(step: OnboardingStep) = when (step) {
        OnboardingStep.GOAL -> copy(goal = null)
        OnboardingStep.EXPERIENCE -> copy(experience = null)
        OnboardingStep.SCHEDULE -> copy(daysPerWeek = null, trainingDays = emptyList(), sessionMinutes = null)
        OnboardingStep.LOCATION -> copy(locationType = null)
        OnboardingStep.CONSENT -> this
        OnboardingStep.INJURIES -> copy(injuries = emptyList())
        OnboardingStep.BODY_STATS -> copy(heightCm = null, weightKg = null, age = null, sex = null)
    }
}
