// M07 Today stats (docs/plans/M07-today-dashboard.md, "Definitions"): the rolling 7-day window, sessions vs
// target, volume, estimated calories, the training streak and the 7-day strip. Pure: the caller passes the finished
// workouts, the time zone, "now" and the locale's first day of the week, so every number is deterministic.
// Days are LOCAL calendar days built with LocalDate.atStartOfDayIn — never "now − 168 h" — so a 23 h or 25 h DST
// day, travel to another zone or a workout that crosses midnight all land on the day the user expects.
package app.yeahbuddy.rules

import kotlinx.datetime.DatePeriod
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

/** One completed set as the stats see it (deleted and not-completed sets are already left out by the query). */
data class StatSet(
    val exerciseId: String,
    val kind: SetKind = SetKind.WORKING,
    val weightKg: Double? = null, // null = never typed: counts as 0 kg (still a set)
    val reps: Int? = null,
    val durationSec: Int? = null, // time-based sets (planks, cardio)
    val pplTag: String? = null, // catalog ppl_tag; null when the exercise is missing from the catalog
    val primaryMuscles: List<String> = emptyList(),
) {
    /** The same set as the progression/PR/volume rules see it (same mapping as the workout summary). */
    fun loggedSet(): LoggedSet = LoggedSet(
        weightKg = weightKg ?: 0.0,
        reps = reps ?: 0,
        kind = kind,
        completed = true,
        durationSeconds = durationSec,
    )
}

/** A finished, not-deleted workout with its completed sets. */
data class FinishedWorkout(
    val id: String,
    val startedAtMs: Long,
    val endedAtMs: Long,
    val title: String?,
    val programSplit: String?, // the program's split when the program is on the phone
    val caloriesEst: Int?,
    val sets: List<StatSet>,
)

/** One cell of the 7-day strip. [split] is the split of that day's latest workout (null: rest day or no split). */
data class DayCell(val date: LocalDate, val sessions: Int, val split: String?)

/** "Now" as the stats see it: the instant, the phone's current zone and its locale's first day of the week. */
data class LocalNow(val nowMs: Long, val tz: TimeZone, val firstDayOfWeek: DayOfWeek)

data class WeekStats(
    val days: List<DayCell>, // 7 cells, oldest first, today last
    val sessions: Int,
    val target: Int?, // profile daysPerWeek; null → the UI shows no "of N"
    val volumeKg: Double,
    val caloriesEst: Int?, // null when no workout in the window has an estimate (the line is hidden)
    val streakWeeks: Int,
)

object TrainingStats {
    /** D1: today plus the 6 days before. */
    const val WEEK_DAYS = 7

    private const val DAYS_PER_WEEK = 7

    /** The local calendar date of an instant in [tz]: the day a workout belongs to (by its start). */
    fun localDate(epochMs: Long, tz: TimeZone): LocalDate =
        Instant.fromEpochMilliseconds(epochMs).toLocalDateTime(tz).date

    /** Epoch ms of local midnight at the start of [date] in [tz] (DST-safe: some days are 23 h or 25 h long). */
    fun startOfDayMs(date: LocalDate, tz: TimeZone): Long = date.atStartOfDayIn(tz).toEpochMilliseconds()

    /** The first local day of the window that ends today: today − ([days] − 1). */
    fun windowStart(nowMs: Long, tz: TimeZone, days: Int = WEEK_DAYS): LocalDate =
        localDate(nowMs, tz).minus(DatePeriod(days = days - 1))

    /** Epoch ms where the window starts (local midnight); what a "sets since" query should read from. */
    fun windowStartMs(nowMs: Long, tz: TimeZone, days: Int = WEEK_DAYS): Long =
        startOfDayMs(windowStart(nowMs, tz, days), tz)

    /** The workouts that started inside the window, up to now (a future-dated start, e.g. a skewed clock, is out). */
    fun inWindow(
        workouts: List<FinishedWorkout>,
        nowMs: Long,
        tz: TimeZone,
        days: Int = WEEK_DAYS,
    ): List<FinishedWorkout> {
        val fromMs = windowStartMs(nowMs, tz, days)
        return workouts.filter { it.startedAtMs in fromMs..nowMs }
    }

    /** The program's split when known; else the ppl_tag with the most sets (null tags ignored; tie → null). */
    fun workoutSplit(workout: FinishedWorkout): String? = workout.programSplit ?: run {
        val counts = workout.sets.mapNotNull { it.pplTag }.groupingBy { it }.eachCount()
        val most = counts.maxOfOrNull { it.value }
        counts.filterValues { it == most }.keys.singleOrNull()
    }

    /**
     * The Today stats line and strip. [workouts] must hold at least the window's workouts (more is fine);
     * [startTimesMs] are the start times of every finished workout, for the streak.
     */
    fun week(workouts: List<FinishedWorkout>, startTimesMs: List<Long>, target: Int?, now: LocalNow): WeekStats {
        val (nowMs, tz, firstDayOfWeek) = now
        val window = inWindow(workouts, nowMs, tz)
        val calories = window.mapNotNull { it.caloriesEst }
        return WeekStats(
            days = strip(window, nowMs, tz),
            sessions = window.size,
            target = target,
            volumeKg = window.sumOf { workout -> Volume.totalKg(workout.sets.map(StatSet::loggedSet)) },
            caloriesEst = if (calories.isEmpty()) null else calories.sum(),
            streakWeeks = streakWeeks(startTimesMs, target, nowMs, tz, firstDayOfWeek),
        )
    }

    private fun strip(window: List<FinishedWorkout>, nowMs: Long, tz: TimeZone): List<DayCell> {
        val byDay = window.groupBy { localDate(it.startedAtMs, tz) }
        val first = windowStart(nowMs, tz)
        return (0 until WEEK_DAYS).map { offset ->
            val date = first.plus(DatePeriod(days = offset))
            val day = byDay[date].orEmpty()
            DayCell(date = date, sessions = day.size, split = day.maxByOrNull { it.startedAtMs }?.let(::workoutSplit))
        }
    }

    /** The calendar week (starting on [firstDayOfWeek]) that [date] falls in, as its first day. */
    fun weekStart(date: LocalDate, firstDayOfWeek: DayOfWeek): LocalDate {
        val back = (date.dayOfWeek.isoDayNumber - firstDayOfWeek.isoDayNumber + DAYS_PER_WEEK) % DAYS_PER_WEEK
        return date.minus(DatePeriod(days = back))
    }

    /**
     * D2: consecutive calendar weeks with ≥ target sessions (≥ 1 when there is no target), counting back from now.
     * The current week adds 1 once it reaches the target, but never breaks the streak while it is still running.
     */
    fun streakWeeks(
        startTimesMs: List<Long>,
        target: Int?,
        nowMs: Long,
        tz: TimeZone,
        firstDayOfWeek: DayOfWeek,
    ): Int {
        val needed = (target ?: 1).coerceAtLeast(1)
        val perWeek = startTimesMs.filter { it <= nowMs }
            .groupingBy { weekStart(localDate(it, tz), firstDayOfWeek) }
            .eachCount()
        val currentWeek = weekStart(localDate(nowMs, tz), firstDayOfWeek)
        var streak = if ((perWeek[currentWeek] ?: 0) >= needed) 1 else 0
        var week = currentWeek.minus(DatePeriod(days = DAYS_PER_WEEK))
        while ((perWeek[week] ?: 0) >= needed) {
            streak++
            week = week.minus(DatePeriod(days = DAYS_PER_WEEK))
        }
        return streak
    }
}
