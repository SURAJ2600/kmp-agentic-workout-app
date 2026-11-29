// One finished workout as a history row (Today's last 3, the History list) and the plain calendar day the apps format
// themselves ("Mon 16 Nov", "November 2026"): numbers only, so Swift never sees a kotlinx-datetime type.
package app.yeahbuddy.history

import app.yeahbuddy.rules.FinishedWorkout
import app.yeahbuddy.rules.StatSet
import app.yeahbuddy.rules.TodaySuggestion
import app.yeahbuddy.rules.TrainingStats
import app.yeahbuddy.rules.Volume
import app.yeahbuddy.units.WeightUnit
import app.yeahbuddy.workout.StatValue
import app.yeahbuddy.workout.SummaryMapper
import app.yeahbuddy.workout.splitDayTitle
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.number

/** A local calendar day: [month] 1–12, [isoDayOfWeek] 1 = Monday … 7 = Sunday. */
data class CalendarDay(val year: Int, val month: Int, val day: Int, val isoDayOfWeek: Int) {
    companion object {
        internal fun of(date: LocalDate) =
            CalendarDay(date.year, date.month.number, date.day, date.dayOfWeek.isoDayNumber)
    }
}

data class HistoryEntry(
    val workoutId: String,
    /** The workout's own title (a program's name), else "Push day" / "Pull day" / "Leg day", else "Workout". */
    val title: String,
    /** push | pull | legs | upper | lower | full_body …; null = no clear split (the row shows a neutral icon). */
    val split: String?,
    /** The platform formats the date and time in the user's time zone. */
    val startedAtMs: Long,
    /** The local day it started (for month headers: [CalendarDay.year] + [CalendarDay.month]). */
    val day: CalendarDay,
    val durationMinutes: Int,
    /** "12,480" + "kg" (live unit). */
    val volume: StatValue,
)

internal object HistoryEntries {
    const val UNTITLED = "Workout"

    /** The title a workout shows: its own, else "<Split> day" for push / pull / legs, else "Workout". */
    fun title(title: String?, split: String?): String = title?.takeIf { it.isNotBlank() }
        ?: split?.takeIf { it in TodaySuggestion.SPLITS }?.let(::splitDayTitle)
        ?: UNTITLED

    fun volume(sets: List<StatSet>, unit: WeightUnit): StatValue =
        StatValue.volume(Volume.totalKg(sets.map(StatSet::loggedSet)), unit)

    fun of(workout: FinishedWorkout, unit: WeightUnit, tz: TimeZone): HistoryEntry {
        val split = TrainingStats.workoutSplit(workout)
        return HistoryEntry(
            workoutId = workout.id,
            title = title(workout.title, split),
            split = split,
            startedAtMs = workout.startedAtMs,
            day = CalendarDay.of(TrainingStats.localDate(workout.startedAtMs, tz)),
            durationMinutes = SummaryMapper.minutes(workout.startedAtMs, workout.endedAtMs).toInt(),
            volume = volume(workout.sets, unit),
        )
    }
}
