// The Programs list (s-programs): programs grouped by split (Push, Pull, Legs, …), each group led by its muscles,
// each program a card "Gym · 6 ex · 55 min". One store per list screen. Zero programs is a normal state (Empty).
package app.yeahbuddy.program

import app.yeahbuddy.catalog.CatalogRepository
import app.yeahbuddy.catalog.CatalogText
import app.yeahbuddy.rules.RestPolicy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

sealed interface ProgramListState {
    data object Loading : ProgramListState

    /** No programs on this phone yet: "No programs yet". */
    data object Empty : ProgramListState

    data class Content(val groups: List<ProgramGroup>) : ProgramListState
}

data class ProgramGroup(
    /** push | pull | legs | upper | lower | full_body | core | cardio (pictogram and colour). */
    val split: String,
    /** "Pull". */
    val label: String,
    /** "Back, biceps, rear delts"; null for a split the app doesn't know yet. */
    val muscles: String?,
    val programs: List<ProgramCard>,
)

data class ProgramCard(
    val id: String,
    val name: String,
    /** full_gym | home_dumbbells | bodyweight. */
    val location: String,
    /** "Gym" / "Home" / "Bodyweight". */
    val locationLabel: String,
    /** "6 ex · 55 min" (only the exercises still in the catalog count). */
    val summary: String,
)

class ProgramListStore(
    private val repo: ProgramRepository,
    private val scope: CoroutineScope = MainScope(), // Android passes viewModelScope; iOS uses the default
    /** Workouts opens on this list, so it asks the server for new programs itself (null = no refresh, tests). */
    private val catalog: CatalogRepository? = null,
) {
    private val _state = MutableStateFlow<ProgramListState>(ProgramListState.Loading)
    val state: StateFlow<ProgramListState> = _state.asStateFlow()

    init {
        catalog?.let { scope.launch { it.refresh() } } // quietly; offline or a local guest keeps what's on the phone
        scope.launch {
            repo.observePrograms().collect { programs ->
                val groups = ProgramText.groups(programs)
                _state.value = if (groups.isEmpty()) ProgramListState.Empty else ProgramListState.Content(groups)
            }
        }
    }

    /** iOS calls this when the screen goes away (Android's viewModelScope cancels itself). */
    fun close() = scope.cancel()
}

internal object ProgramText {
    private const val SECONDS_PER_SET = 40 // time under the bar per set, before its rest
    private const val SECONDS_PER_MINUTE = 60
    private const val ROUND_MINUTES = 5
    private const val CATALOG_DEFAULT_REST = 90

    private val SPLIT_ORDER = listOf("push", "pull", "legs", "upper", "lower", "full_body", "core", "cardio")
    private val LOCATION_ORDER = listOf("full_gym", "home_dumbbells", "bodyweight")
    private val LOCATION_LABEL = mapOf("full_gym" to "Gym", "home_dumbbells" to "Home", "bodyweight" to "Bodyweight")
    private val MUSCLES = mapOf(
        "push" to "Chest, shoulders, triceps",
        "pull" to "Back, biceps, rear delts",
        "legs" to "Quads, hamstrings, glutes, calves",
        "upper" to "Chest, back, shoulders, arms",
        "lower" to "Quads, hamstrings, glutes, calves",
        "full_body" to "Whole body",
        "core" to "Abs, obliques, lower back",
        "cardio" to "Conditioning",
    )

    fun groups(programs: List<ProgramWithItems>): List<ProgramGroup> = programs
        .filter { p -> p.items.any { it.exercise_hidden == 0L } } // nothing left to do in it
        .groupBy { it.program.split }
        .entries
        .sortedBy { (split, _) -> SPLIT_ORDER.indexOf(split).let { if (it < 0) SPLIT_ORDER.size else it } }
        .map { (split, list) ->
            ProgramGroup(
                split = split,
                label = CatalogText.label(split),
                muscles = MUSCLES[split],
                programs = list.sortedWith(compareBy({ locationRank(it.program.location_type) }, { it.program.name }))
                    .map(::card),
            )
        }

    fun locationLabel(location: String): String = LOCATION_LABEL[location] ?: CatalogText.label(location)

    fun locationRank(location: String): Int = LOCATION_ORDER.indexOf(location).let {
        if (it <
            0
        ) {
            LOCATION_ORDER.size
        } else {
            it
        }
    }

    fun muscles(split: String): String? = MUSCLES[split]

    /** Rough length: each set ~40 s plus its rest, rounded to 5 minutes (at least 5). */
    fun minutes(program: ProgramWithItems): Int {
        val seconds = program.items.filter { it.exercise_hidden == 0L }.sumOf { item ->
            val rest = RestPolicy.restSeconds(null, item.rest_seconds?.toInt(), item.mechanic, CATALOG_DEFAULT_REST)
            item.sets * (SECONDS_PER_SET + rest)
        }
        val minutes = (seconds + SECONDS_PER_MINUTE / 2) / SECONDS_PER_MINUTE
        return (((minutes + ROUND_MINUTES / 2) / ROUND_MINUTES) * ROUND_MINUTES).toInt().coerceAtLeast(ROUND_MINUTES)
    }

    private fun card(p: ProgramWithItems) = ProgramCard(
        id = p.program.id,
        name = p.program.name,
        location = p.program.location_type,
        locationLabel = locationLabel(p.program.location_type),
        summary = "${p.items.count { it.exercise_hidden == 0L }} ex · ${minutes(p)} min",
    )
}
