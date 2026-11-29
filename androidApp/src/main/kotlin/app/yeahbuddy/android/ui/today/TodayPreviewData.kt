// Plain TodayState values for previews and tests (no Koin, no DB): the design's week — push Tue, legs Thu, cardio
// Sat, today Monday 16 November — and the brand-new phone with nothing logged.
package app.yeahbuddy.android.ui.today

import app.yeahbuddy.history.CalendarDay
import app.yeahbuddy.history.HistoryEntry
import app.yeahbuddy.history.ShadedRegion
import app.yeahbuddy.profile.BodyView
import app.yeahbuddy.profile.MuscleMap
import app.yeahbuddy.rules.BalanceRow
import app.yeahbuddy.rules.MuscleGroup
import app.yeahbuddy.today.BalanceRowSets
import app.yeahbuddy.today.ServerStatus
import app.yeahbuddy.today.StripDay
import app.yeahbuddy.today.TodayPlan
import app.yeahbuddy.today.TodayState
import app.yeahbuddy.today.WeekLine
import app.yeahbuddy.workout.StatValue

@Suppress("MagicNumber") // sample data
internal object TodayPreviewData {
    private fun day(day: Int, isoDayOfWeek: Int) = CalendarDay(2026, 11, day, isoDayOfWeek)

    val week = listOf(
        StripDay(day(10, 2), 1, "push", isToday = false),
        StripDay(day(11, 3), 0, null, isToday = false),
        StripDay(day(12, 4), 1, "legs", isToday = false),
        StripDay(day(13, 5), 0, null, isToday = false),
        StripDay(day(14, 6), 1, "cardio", isToday = false),
        StripDay(day(15, 7), 0, null, isToday = false),
        StripDay(day(16, 1), 0, null, isToday = true),
    )

    val stats = WeekLine(
        sessions = 3,
        target = 4,
        volume = StatValue("12,480", "kg"),
        caloriesKcal = 920,
        caloriesTip = "Estimated from the exercises and the time — not measured",
        streakWeeks = 3,
    )

    private val shades = mapOf(
        MuscleGroup.CHEST to 4,
        MuscleGroup.SHOULDERS_TRICEPS to 3,
        MuscleGroup.ABS to 1,
        MuscleGroup.QUADS to 3,
        MuscleGroup.CALVES to 1,
    )

    val figure = MuscleMap.regions(BodyView.FRONT).map { ShadedRegion(it, shades[it.group] ?: 0) }
    val back = MuscleMap.regions(BodyView.BACK).map { ShadedRegion(it, shades[it.group] ?: 0) }

    val recent = listOf(
        HistoryEntry("w3", "Intervals — Outdoor", "cardio", 0L, day(14, 6), 32, StatValue("0", "kg")),
        HistoryEntry("w2", "Leg day", "legs", 0L, day(12, 4), 61, StatValue("9,120", "kg")),
        HistoryEntry("w1", "Push day", "push", 0L, day(10, 2), 58, StatValue("8,460", "kg")),
    )

    val content = TodayState(
        loading = false,
        date = day(16, 1),
        week = week,
        stats = stats,
        suggestion = TodayPlan("pull", "Pull day", daysSinceTrained = 8),
        balance = listOf(
            BalanceRowSets(BalanceRow.PUSH, BalanceRow.PUSH.label, 12),
            BalanceRowSets(BalanceRow.LEGS, BalanceRow.LEGS.label, 9),
            BalanceRowSets(BalanceRow.CORE, BalanceRow.CORE.label, 4),
            BalanceRowSets(BalanceRow.PULL, BalanceRow.PULL.label, 0),
        ),
        figure = figure,
        recent = recent,
        isEmpty = false,
        server = ServerStatus.Online("0.1.0+abc1234", "1.0.0", "1.0.0"),
    )

    val empty = TodayState(
        loading = false,
        date = day(16, 1),
        week = week.map { it.copy(sessions = 0, split = null) },
        stats = stats.copy(sessions = 0, volume = StatValue("0", "kg"), caloriesKcal = null, streakWeeks = 0),
        suggestion = TodayPlan("push", "Push day", daysSinceTrained = null),
        isEmpty = true,
        server = ServerStatus.Loading,
    )
}
