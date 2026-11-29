// One program (s-program-detail): its exercises with sets × reps and the weight the user should lift next, and the
// Gym / Home / Bodyweight switch to its sibling programs (same split and level). "Start workout" goes to
// ActiveWorkoutStore.startProgram(id) — this store only shows. One store per detail screen.
package app.yeahbuddy.program

import app.yeahbuddy.catalog.CatalogText
import app.yeahbuddy.db.Catalog_program
import app.yeahbuddy.units.UnitsSource
import app.yeahbuddy.units.WeightFormat
import app.yeahbuddy.workout.WorkoutRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

sealed interface ProgramDetailState {
    data object Loading : ProgramDetailState

    /** Hidden by an admin or gone: the UI goes back to the list. */
    data object NotFound : ProgramDetailState

    data class Content(val program: ProgramDetail) : ProgramDetailState
}

data class ProgramDetail(
    val id: String,
    val name: String,
    val split: String,
    /** "Pull". */
    val splitLabel: String,
    /** "Back, biceps, rear delts"; null when unknown. */
    val muscles: String?,
    /** "Intermediate". */
    val level: String,
    /** "6 exercises · about 55 min". */
    val summary: String,
    /** Gym / Home / Bodyweight, in that order; only the ones that exist. A single one = no switch. */
    val variants: List<ProgramVariant>,
    val items: List<ProgramItemRow>,
    /** "1 exercise unavailable" when the catalog hid some; null otherwise. */
    val unavailable: String?,
)

data class ProgramVariant(val programId: String, val label: String, val selected: Boolean)

data class ProgramItemRow(
    val number: Int,
    val exerciseId: String,
    val name: String,
    /** The weight to lift next time ("80 kg"); null the first time or for bodyweight. */
    val weight: String?,
    /** "4 × 8" or "3 × 8–12". */
    val setsReps: String,
)

class ProgramDetailStore(
    private val repo: ProgramRepository,
    private val workouts: WorkoutRepository,
    private val units: UnitsSource,
    private val scope: CoroutineScope = MainScope(), // Android passes viewModelScope; iOS uses the default
) {
    private val _state = MutableStateFlow<ProgramDetailState>(ProgramDetailState.Loading)
    val state: StateFlow<ProgramDetailState> = _state.asStateFlow()

    private var shownId: String? = null
    private var job: Job? = null

    /** Shows [programId]; also how the variant switch flips to a sibling. */
    fun show(programId: String) {
        if (programId == shownId) return
        shownId = programId
        job?.cancel()
        _state.value = ProgramDetailState.Loading
        job = scope.launch {
            repo.observeProgram(programId).collect { (program, all) ->
                _state.value =
                    program?.let { ProgramDetailState.Content(detail(it, all)) } ?: ProgramDetailState.NotFound
            }
        }
    }

    /** iOS calls this when the screen goes away (Android's viewModelScope cancels itself). */
    fun close() = scope.cancel()

    private suspend fun detail(p: ProgramWithItems, all: List<Catalog_program>): ProgramDetail {
        val program = p.program
        val visible = p.items.filter { it.exercise_hidden == 0L }
        val hidden = p.items.size - visible.size
        val unit = units.unit.value
        val siblings = all.filter { it.split == program.split && it.level == program.level }
            .groupBy { it.location_type }
            .map { (_, sameLocation) ->
                sameLocation.firstOrNull { it.id == program.id }
                    ?: sameLocation.minBy { it.name }
            }
            .sortedBy { ProgramText.locationRank(it.location_type) }
        return ProgramDetail(
            id = program.id,
            name = program.name,
            split = program.split,
            splitLabel = CatalogText.label(program.split),
            muscles = ProgramText.muscles(program.split),
            level = CatalogText.label(program.level),
            summary = "${visible.size} ${if (visible.size == 1) "exercise" else "exercises"} · " +
                "about ${ProgramText.minutes(p)} min",
            variants = siblings.map {
                ProgramVariant(it.id, ProgramText.locationLabel(it.location_type), it.id == program.id)
            },
            items = visible.mapIndexed { i, item ->
                val range = item.rep_min.toInt()..item.rep_max.toInt()
                val weight = workouts.nextTarget(item.exercise_id, range).weightKg?.takeIf { it > 0 }
                ProgramItemRow(
                    number = i + 1,
                    exerciseId = item.exercise_id,
                    name = item.exercise_name,
                    weight = weight?.let { WeightFormat.withUnit(it, unit) },
                    setsReps = "${item.sets} × " +
                        if (item.rep_min == item.rep_max) "${item.rep_min}" else "${item.rep_min}–${item.rep_max}",
                )
            },
            unavailable = if (hidden ==
                0
            ) {
                null
            } else {
                "$hidden ${if (hidden == 1) "exercise" else "exercises"} unavailable"
            },
        )
    }
}
