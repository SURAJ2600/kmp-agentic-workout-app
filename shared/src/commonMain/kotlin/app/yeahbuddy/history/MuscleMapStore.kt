// Muscle balance detail (s-muscle-map): working sets per muscle group over the last 7 or 30 local days (D3: primary
// muscles only, whole sets), the front and back figures shaded per region, and the same numbers as a text list (the
// screen-reader version). Rolls at local midnight; live on every finish, delete and sync pull.
package app.yeahbuddy.history

import app.yeahbuddy.platform.LocalCalendar
import app.yeahbuddy.profile.BodyView
import app.yeahbuddy.profile.MuscleMap
import app.yeahbuddy.profile.MuscleMapRegion
import app.yeahbuddy.rules.BalanceRow
import app.yeahbuddy.rules.MuscleBalance
import app.yeahbuddy.rules.MuscleGroup
import app.yeahbuddy.rules.TrainingStats
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

private const val MONTH_DAYS = 30

/** The segmented control: 7 or 30 days. */
enum class MuscleMapPeriod(val days: Int) {
    WEEK(TrainingStats.WEEK_DAYS),
    MONTH(MONTH_DAYS),
}

data class MuscleMapState(
    val period: MuscleMapPeriod = MuscleMapPeriod.WEEK,
    /** True until the first read. */
    val loading: Boolean = true,
    /** The 8 groups, most sets first (ties in the plan's order); the list under the figures. */
    val groups: List<MuscleGroupSets> = emptyList(),
    val front: List<ShadedRegion> = emptyList(),
    val back: List<ShadedRegion> = emptyList(),
)

/** One group's sets. [shade] 0 (none) … 4 (10+ sets); [fraction] of the busiest group, for the meter (0–1). */
data class MuscleGroupSets(
    val group: MuscleGroup,
    /** "Chest", "Shoulders, triceps" … */
    val label: String,
    /** Which split hue it is drawn in: PUSH, PULL, CORE or LEGS. */
    val row: BalanceRow,
    val sets: Int,
    val shade: Int,
    val fraction: Float,
)

/** A muscle of the figure with how dark to draw it: [shade] 0 (surfaceRaised) … 4, in its group's split hue. */
data class ShadedRegion(val region: MuscleMapRegion, val shade: Int)

class MuscleMapStore(
    private val history: HistoryRepository,
    private val calendar: LocalCalendar,
    private val scope: CoroutineScope = MainScope(), // Android passes viewModelScope; iOS uses the default
) {
    private val period = MutableStateFlow(MuscleMapPeriod.WEEK)

    // The midnight tick picks the window's first day; each re-compute reads "now" again (a later finish counts).
    @OptIn(ExperimentalCoroutinesApi::class)
    val state: StateFlow<MuscleMapState> = combine(period, calendar.midnights()) { p, tick -> p to tick }
        .flatMapLatest { (p, tick) ->
            history.observeWindow(TrainingStats.windowStartMs(tick.nowMs, tick.tz, p.days))
                .map { workouts ->
                    val now = calendar.now()
                    MuscleMaps.state(p, MuscleBalance.of(workouts, now.nowMs, now.tz, p.days))
                }
        }
        .conflate()
        .stateIn(scope, SharingStarted.Eagerly, MuscleMapState())

    fun selectPeriod(period: MuscleMapPeriod) {
        this.period.value = period
    }

    /** iOS calls this when the screen goes away (Android's viewModelScope cancels itself). */
    fun close() = scope.cancel()
}

internal object MuscleMaps {
    /** The groups that show (OTHER is counted by the rule, never drawn). */
    val SHOWN: List<MuscleGroup> = MuscleGroup.entries.filter { it.row != null }

    fun shaded(view: BodyView, balance: MuscleBalance): List<ShadedRegion> =
        MuscleMap.regions(view).map { ShadedRegion(it, balance.shade(it.group).level) }

    fun state(period: MuscleMapPeriod, balance: MuscleBalance): MuscleMapState {
        val sets = SHOWN.associateWith { balance.setsByGroup[it] ?: 0 }
        val most = sets.values.maxOrNull() ?: 0
        return MuscleMapState(
            period = period,
            loading = false,
            groups = SHOWN.sortedByDescending { sets.getValue(it) }.map { g ->
                MuscleGroupSets(
                    group = g,
                    label = g.label,
                    row = requireNotNull(g.row),
                    sets = sets.getValue(g),
                    shade = balance.shade(g).level,
                    fraction = if (most == 0) 0f else sets.getValue(g).toFloat() / most,
                )
            },
            front = shaded(BodyView.FRONT, balance),
            back = shaded(BodyView.BACK, balance),
        )
    }
}
