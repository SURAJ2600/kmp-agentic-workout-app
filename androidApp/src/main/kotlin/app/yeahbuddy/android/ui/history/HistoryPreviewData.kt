// Plain history values for previews and tests (no Koin, no DB): the design's push session of Tue 10 Nov, two months
// of rows, and a week of muscle-map numbers.
package app.yeahbuddy.android.ui.history

import app.yeahbuddy.android.ui.today.TodayPreviewData
import app.yeahbuddy.history.HistoryDetail
import app.yeahbuddy.history.HistoryExercise
import app.yeahbuddy.history.HistoryMonth
import app.yeahbuddy.history.HistoryState
import app.yeahbuddy.history.MuscleGroupSets
import app.yeahbuddy.history.MuscleMapState
import app.yeahbuddy.rules.MuscleGroup
import app.yeahbuddy.rules.PrKind
import app.yeahbuddy.workout.StatValue
import app.yeahbuddy.workout.SummaryPr
import app.yeahbuddy.workout.SummarySetLine

@Suppress("MagicNumber") // sample data
internal object HistoryPreviewData {
    val detail = HistoryDetail(
        workoutId = "w1",
        title = "Push day",
        split = "push",
        startedAtMs = 0L,
        duration = StatValue("58", "min"),
        volume = StatValue("8,460", "kg"),
        records = 1,
        counts = StatValue("7", "sets · 2 exercises"),
        calories = StatValue("~410", "kcal"),
        caloriesTip = "Estimated from the exercises and the time — not measured",
        exercises = listOf(
            HistoryExercise(
                "we1",
                "Bench press",
                "push",
                listOf(
                    SummarySetLine("s0", 1, "40 kg × 10", isWarmup = true, isPr = false),
                    SummarySetLine("s1", 2, "70 kg × 8", isWarmup = false, isPr = false),
                    SummarySetLine("s2", 3, "72.5 kg × 8", isWarmup = false, isPr = true),
                    SummarySetLine("s3", 4, "72.5 kg × 7", isWarmup = false, isPr = false),
                ),
            ),
            HistoryExercise(
                "we2",
                "Overhead press",
                "push",
                listOf(
                    SummarySetLine("s4", 1, "42.5 kg × 8", isWarmup = false, isPr = false),
                    SummarySetLine("s5", 2, "42.5 kg × 8", isWarmup = false, isPr = false),
                    SummarySetLine("s6", 3, "40 kg × 9", isWarmup = false, isPr = false),
                ),
            ),
        ),
        prs = listOf(SummaryPr("Bench press", PrKind.MAX_WEIGHT, "Heaviest weight", "72.5 kg × 8", null, null)),
    )

    val list = HistoryState(
        loading = false,
        months = listOf(
            HistoryMonth(2026, 11, TodayPreviewData.recent),
            HistoryMonth(
                2026,
                10,
                TodayPreviewData.recent.map {
                    it.copy(workoutId = "${it.workoutId}-oct", day = it.day.copy(month = 10))
                },
            ),
        ),
        canLoadMore = false,
        isEmpty = false,
    )

    private val sets = mapOf(
        MuscleGroup.CHEST to 12,
        MuscleGroup.QUADS to 9,
        MuscleGroup.SHOULDERS_TRICEPS to 8,
        MuscleGroup.ABS to 4,
        MuscleGroup.CALVES to 2,
        MuscleGroup.GLUTES_HAMSTRINGS to 2,
        MuscleGroup.BACK_BICEPS to 0,
        MuscleGroup.LOWER_BACK to 0,
    )

    val muscleMap = MuscleMapState(
        loading = false,
        groups = sets.map { (group, n) ->
            MuscleGroupSets(group, group.label, group.row!!, n, shade = (n + 2) / 3, fraction = n / 12f)
        },
        front = TodayPreviewData.figure,
        back = TodayPreviewData.back,
    )
}
