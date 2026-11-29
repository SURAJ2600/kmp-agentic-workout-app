// State holder for the Today tab (s-today), shared by Android (wrapped in a ViewModel) and iOS (via SKIE). One
// StateFlow<TodayState>: the date, the last 7 days strip, the stats line (sessions of target · volume · ~kcal
// estimated · streak), the Today card's suggested split and its Start, the muscle balance rows and figure, the newest
// 3 workouts, and (dev/staging) the server status from M01. Every number is DERIVED from the finished workouts on the
// phone (HistoryRepository + the pure rules), so it re-computes on a finish, a delete, a sync pull, a sign-out wipe,
// a unit switch, a profile change and at local midnight. The body weight is never read here.
package app.yeahbuddy.today

import app.yeahbuddy.history.CalendarDay
import app.yeahbuddy.history.HistoryEntries
import app.yeahbuddy.history.HistoryEntry
import app.yeahbuddy.history.HistoryRepository
import app.yeahbuddy.history.MuscleMaps
import app.yeahbuddy.history.ShadedRegion
import app.yeahbuddy.network.ApiResult
import app.yeahbuddy.network.AppError
import app.yeahbuddy.platform.LocalCalendar
import app.yeahbuddy.profile.BodyView
import app.yeahbuddy.profile.ProfileSnapshot
import app.yeahbuddy.repository.ConfigRepository
import app.yeahbuddy.rules.BalanceRow
import app.yeahbuddy.rules.FinishedWorkout
import app.yeahbuddy.rules.LocalNow
import app.yeahbuddy.rules.MuscleBalance
import app.yeahbuddy.rules.TodaySuggestion
import app.yeahbuddy.rules.TrainingStats
import app.yeahbuddy.units.UnitsSource
import app.yeahbuddy.units.WeightUnit
import app.yeahbuddy.workout.ActiveWorkoutStore
import app.yeahbuddy.workout.StatValue
import app.yeahbuddy.workout.SummaryMapper
import app.yeahbuddy.workout.splitDayTitle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

sealed interface ServerStatus {
    data object Loading : ServerStatus

    /** [serverVersion] is null in builds that must not show it (prod). */
    data class Online(val serverVersion: String?, val minAndroid: String, val minIos: String) : ServerStatus
    data class Offline(val problem: ConnectionProblem) : ServerStatus
}

/** Why the server isn't reachable. Each app turns this into its own localized, friendly text. */
enum class ConnectionProblem { NO_CONNECTION, SERVER_ERROR, UNEXPECTED }

data class TodayState(
    /** True until the first read of the workouts on the phone. */
    val loading: Boolean = true,
    /** Today in the phone's zone ("Monday 16 November"; the platform formats it). */
    val date: CalendarDay? = null,
    /** The last 7 days, oldest first, today last. */
    val week: List<StripDay> = emptyList(),
    val stats: WeekLine? = null,
    /** The Today card; Start calls [TodayStore.startSuggested]. */
    val suggestion: TodayPlan? = null,
    /** The 4 balance rows (7 days), most sets first (ties: push, pull, core, legs). */
    val balance: List<BalanceRowSets> = emptyList(),
    /** The small front figure beside the rows, shaded per muscle (7 days). */
    val figure: List<ShadedRegion> = emptyList(),
    /** The newest 3 finished workouts (History, "See all"). */
    val recent: List<HistoryEntry> = emptyList(),
    /** No finished workout on this phone at all: the s-states "No workouts yet" history block. */
    val isEmpty: Boolean = false,
    /** Dev/staging server card (M01); prod shows nothing. */
    val server: ServerStatus = ServerStatus.Loading,
)

/** One strip cell: [sessions] that day; [split] of its latest workout (null: rest day or no clear split). */
data class StripDay(val day: CalendarDay, val sessions: Int, val split: String?, val isToday: Boolean)

/**
 * The stats line parts: "[sessions] of [target] sessions · [volume] · ~[caloriesKcal] kcal estimated ⓘ ·
 * [streakWeeks]-week streak". [target] null → no "of N"; [caloriesKcal] null → that part is hidden.
 */
data class WeekLine(
    val sessions: Int,
    val target: Int?,
    /** "12,480" + "kg" (live unit). */
    val volume: StatValue,
    val caloriesKcal: Int?,
    /** The generic info tip next to the calories. */
    val caloriesTip: String,
    val streakWeeks: Int,
)

/**
 * The Today card: "Pull day" ([title]) for [split]; [daysSinceTrained] 0 = today, null = not in the last
 * [TodayStore.SUGGESTION_LOOKBACK_DAYS] days (or never).
 */
data class TodayPlan(val split: String, val title: String, val daysSinceTrained: Int?)

/** One Today balance row: "Chest, shoulders" + sets; [row] picks the split hue and pictogram. */
data class BalanceRowSets(val row: BalanceRow, val label: String, val sets: Int)

@Suppress("LongParameterList") // one source per part of the dashboard
class TodayStore(
    private val config: ConfigRepository,
    private val showServerVersion: Boolean, // AppEnvironment.showsServerVersion: dev/staging only
    private val history: HistoryRepository,
    private val profile: StateFlow<ProfileSnapshot>, // daysPerWeek (target), location and experience (Start)
    private val units: UnitsSource,
    private val activeWorkout: ActiveWorkoutStore,
    private val calendar: LocalCalendar,
    private val scope: CoroutineScope = MainScope(), // Android passes viewModelScope; iOS uses the default
) {
    private val _state = MutableStateFlow(TodayState())
    val state: StateFlow<TodayState> = _state.asStateFlow()

    // The fetch in flight. A new refresh cancels it, so a slow, older answer can't overwrite a newer one.
    private var refreshJob: Job? = null

    /** The app came back to the foreground: re-read "now" (the phone may have slept past midnight or travelled). */
    private val resumes = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    init {
        scope.launch { dashboard().collect { d -> _state.update { d.copy(server = it.server) } } }
        refresh()
    }

    /** Re-checks the server (the dev card's Refresh button). */
    fun refresh() {
        refreshJob?.cancel()
        _state.update { it.copy(server = ServerStatus.Loading) }
        refreshJob = scope.launch {
            val status = when (val result = config.fetchConfig()) {
                is ApiResult.Ok -> ServerStatus.Online(
                    serverVersion = result.value.serverVersion.takeIf { showServerVersion },
                    minAndroid = result.value.config.minAppVersion.android,
                    minIos = result.value.config.minAppVersion.ios,
                )

                is ApiResult.Failure -> ServerStatus.Offline(result.error.toConnectionProblem())
            }
            _state.update { it.copy(server = status) }
        }
    }

    /** The screen came back (app resumed): roll the window if the day changed meanwhile. */
    fun onResume() {
        resumes.tryEmit(Unit)
    }

    /**
     * The Today card's Start: a program of the suggested split (one for the profile's location and level first),
     * else a repeat of its newest workout, else an empty "<Split> day" (D5). ActiveWorkoutStore's events open it.
     */
    fun startSuggested() {
        val split = _state.value.suggestion?.split ?: return
        val answers = profile.value.profile
        activeWorkout.startToday(split, answers.locationType, programLevel(answers.experience))
    }

    /** iOS calls this when the screen goes away (Android's viewModelScope cancels itself). */
    fun close() = scope.cancel()

    // The tick (midnight, resume) only picks the window's first day; each re-compute reads "now" again, so a workout
    // finished at 10:00 isn't "in the future" of a midnight tick.
    @OptIn(ExperimentalCoroutinesApi::class)
    private fun dashboard(): Flow<TodayState> = merge(calendar.midnights(), resumes.map { calendar.now() })
        .flatMapLatest { tick ->
            combine(
                history.observeWindow(TrainingStats.windowStartMs(tick.nowMs, tick.tz, SUGGESTION_LOOKBACK_DAYS)),
                history.observeStartTimes(),
                history.observeHistory(RECENT_ROWS),
                units.unit,
                profile.map { it.profile.daysPerWeek }.distinctUntilChanged(),
            ) { window, starts, recent, unit, target ->
                TodayMapper.map(calendar.now(), window, starts, recent, unit, target)
            }
        }
        .conflate()

    companion object {
        /** How far back the suggestion looks for each split's latest workout. */
        const val SUGGESTION_LOOKBACK_DAYS = 28
        const val RECENT_ROWS = 3

        /** The profile's experience → the catalog program level the Today card prefers (null: any). */
        fun programLevel(experience: String?): String? = when (experience) {
            "new", "under_1y" -> "beginner"
            "1_3y", "over_3y" -> "intermediate"
            else -> null
        }
    }
}

internal object TodayMapper {
    @Suppress("LongParameterList") // the five live inputs and "now"
    fun map(
        now: LocalNow,
        window: List<FinishedWorkout>,
        startTimes: List<Long>,
        recent: List<FinishedWorkout>,
        unit: WeightUnit,
        target: Int?,
    ): TodayState {
        val week = TrainingStats.week(window, startTimes, target, now)
        val balance = MuscleBalance.of(window, now.nowMs, now.tz, TrainingStats.WEEK_DAYS)
        val today = TrainingStats.localDate(now.nowMs, now.tz)
        val suggestion = TodaySuggestion.suggest(window, now.nowMs, now.tz)
        return TodayState(
            loading = false,
            date = CalendarDay.of(today),
            week = week.days.map { StripDay(CalendarDay.of(it.date), it.sessions, it.split, it.date == today) },
            stats = WeekLine(
                sessions = week.sessions,
                target = week.target,
                volume = StatValue.volume(week.volumeKg, unit),
                caloriesKcal = week.caloriesEst,
                caloriesTip = SummaryMapper.GENERIC_TIP, // the Today total never reads the body weight
                streakWeeks = week.streakWeeks,
            ),
            suggestion = TodayPlan(suggestion.split, splitDayTitle(suggestion.split), suggestion.daysSince),
            balance = BalanceRow.entries.sortedByDescending { balance.setsByRow[it] ?: 0 }
                .map { BalanceRowSets(it, it.label, balance.setsByRow[it] ?: 0) },
            figure = MuscleMaps.shaded(BodyView.FRONT, balance),
            recent = recent.map { HistoryEntries.of(it, unit, now.tz) },
            isEmpty = startTimes.isEmpty(),
        )
    }
}

private fun AppError.toConnectionProblem(): ConnectionProblem = when (this) {
    AppError.Offline -> ConnectionProblem.NO_CONNECTION
    is AppError.Api -> ConnectionProblem.SERVER_ERROR
    is AppError.Unexpected -> ConnectionProblem.UNEXPECTED
}
