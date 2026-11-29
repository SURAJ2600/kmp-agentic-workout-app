// The bridge between the chat's plan cards and the workout log (M10 D1, D12): the weight each card row shows comes
// from the phone's own progression rule, and an app-wide listener hears how each card's start ended, tells the server
// (best effort) and passes it on to whichever chat screen is open.
package app.yeahbuddy.companion

import app.yeahbuddy.model.companion.PlanCardDto
import app.yeahbuddy.model.companion.PlanExerciseDto
import app.yeahbuddy.rules.NextTarget
import app.yeahbuddy.units.UnitsSource
import app.yeahbuddy.units.WeightFormat
import app.yeahbuddy.workout.CompanionPlan
import app.yeahbuddy.workout.CompanionPlanExercise
import app.yeahbuddy.workout.CompanionStartListener
import app.yeahbuddy.workout.CompanionStartResult
import app.yeahbuddy.workout.WorkoutRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch

/** "60 kg": what the next session of an exercise should lift in this rep range; null = unknown (first time). */
fun interface PlanWeights {
    suspend fun weightText(exerciseId: String, repRange: IntRange): String?
}

/** [PlanWeights] from the progression rule (the same target a started workout pre-fills), in the user's unit. */
class ProgressionPlanWeights(private val workouts: WorkoutRepository, private val units: UnitsSource) : PlanWeights {
    override suspend fun weightText(exerciseId: String, repRange: IntRange): String? =
        workouts.nextTarget(exerciseId, repRange).takeIf { it.reason != NextTarget.Reason.BODYWEIGHT }
            ?.weightKg?.let { WeightFormat.withUnit(it, units.unit.value) } // bodyweight: "0 kg" is not a weight
}

/** How a card's start ended: [cardId] and the result. */
data class CardStart(val cardId: String, val result: CompanionStartResult)

/**
 * App-wide (Koin single), so a start confirmed in the "Discard and start new?" dialog after the chat closed still
 * reaches the server: a started card is confirmed with its workout id (best effort; the card just stays "proposed" on
 * the server when it fails). [starts] tells an open chat.
 */
class CompanionCardStarts(private val repo: CompanionRepository, private val scope: CoroutineScope) :
    CompanionStartListener {
    private val _starts = MutableSharedFlow<CardStart>(extraBufferCapacity = BUFFER)
    val starts: SharedFlow<CardStart> = _starts.asSharedFlow()

    override suspend fun onCompanionStart(cardId: String, result: CompanionStartResult) {
        _starts.emit(CardStart(cardId, result))
        if (result is CompanionStartResult.Started) scope.launch { repo.confirmCard(cardId, result.workoutId) }
    }

    private companion object {
        const val BUFFER = 8
    }
}

/** The card as the start machinery needs it: a swapped row (D25) starts as its safer alternative. */
internal fun PlanCardDto.toPlan() = CompanionPlan(
    cardId = id,
    title = title,
    exercises = exercises.map {
        val swap = it.swap
        CompanionPlanExercise(
            swap?.id ?: it.exerciseId,
            swap?.name ?: it.name,
            it.sets,
            it.repMin,
            it.repMax,
            it.restSeconds,
        )
    },
)

/** A safer exercise the server picked for an injured area (D25): shown on the card, started instead of the row's. */
internal data class PlanSwap(val id: String, val name: String)

/** Only when the server sent both the id and the name (older cards have the id alone: no swap). */
internal val PlanExerciseDto.swap: PlanSwap?
    get() = alternativeExerciseId?.let { id -> alternativeName?.let { PlanSwap(id, it) } }
