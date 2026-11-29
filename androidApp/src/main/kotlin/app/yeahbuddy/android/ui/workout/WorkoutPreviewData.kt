// Plain values for previews and tests of the workout screens, matching the design frames (s-active-session: Pull day,
// exercise 3 of 6, barbell row 80 kg × 8; s-programs; s-program-detail; s-finish; s-summary). Never Koin or the DB.
package app.yeahbuddy.android.ui.workout

import app.yeahbuddy.program.ProgramCard
import app.yeahbuddy.program.ProgramDetail
import app.yeahbuddy.program.ProgramGroup
import app.yeahbuddy.program.ProgramItemRow
import app.yeahbuddy.program.ProgramVariant
import app.yeahbuddy.rules.PrKind
import app.yeahbuddy.rules.SetKind
import app.yeahbuddy.workout.ActiveSession
import app.yeahbuddy.workout.ActiveWorkoutEvent
import app.yeahbuddy.workout.CourseStep
import app.yeahbuddy.workout.CurrentExercise
import app.yeahbuddy.workout.FinishConfirm
import app.yeahbuddy.workout.MiniBar
import app.yeahbuddy.workout.RestState
import app.yeahbuddy.workout.SetRow
import app.yeahbuddy.workout.StatValue
import app.yeahbuddy.workout.SummaryPr
import app.yeahbuddy.workout.WorkoutSummary

internal object WorkoutPreviewData {
    private val names = listOf("Deadlift", "Pull-up", "Barbell row", "Lat pulldown", "Face pull", "Hammer curl")

    private fun set(n: Int, previous: String, done: Boolean) = SetRow(
        setId = "set$n",
        number = n,
        previous = previous,
        weightKg = 80.0,
        weight = "80",
        reps = 8,
        repsText = "8",
        durationSeconds = null,
        duration = "",
        kind = SetKind.WORKING,
        completed = done,
        isPr = false,
    )

    val current = CurrentExercise(
        workoutExerciseId = "we3",
        exerciseId = "barbell-row",
        name = "Barbell row",
        position = "Exercise 3 of 6 · set 3 of 4",
        hint = "Last time 77.5 × 8 · try 80 × 8",
        timeBased = false,
        restSeconds = 90,
        sets = listOf(
            set(1, "77.5 × 8", true),
            set(2, "77.5 × 8", true),
            set(3, "77.5 × 7", false),
            set(4, "75 × 8", false),
        ),
        nextSetId = "set3",
    )

    val session = ActiveSession(
        workoutId = "w1",
        title = "Pull day",
        split = "pull",
        startedAtMs = 0L,
        elapsed = "24:18",
        course = names.mapIndexed { i, name -> CourseStep("we${i + 1}", i + 1, name, done = i < 2, current = i == 2) },
        current = current,
        rest = null,
        miniBar = MiniBar("Pull day 24:18", "Barbell row · set 3 of 4"),
        completedSets = 8,
        unitSymbol = "kg",
    )

    val resting = session.copy(
        rest = RestState(
            setId = "set3",
            endsAtMs = 48_000L,
            totalSeconds = 90,
            remainingSeconds = 48,
            remaining = "0:48",
            title = "Rest · set 4 of 4 next",
            next = "Next: Barbell row, 80 kg × 8",
        ),
        miniBar = MiniBar("Rest 0:48", "Barbell row · set 4 of 4 next"),
    )

    /** An empty workout (the Workouts tab's +) before any exercise is added. */
    val empty = session.copy(
        title = "Workout",
        split = null,
        elapsed = "0:12",
        course = emptyList(),
        current = null,
        miniBar = MiniBar("Workout 0:12", "Workout"),
        completedSets = 0,
    )

    val plank = session.copy(
        current = current.copy(
            name = "Plank",
            hint = "Last time 1:00",
            timeBased = true,
            sets = current.sets.map { it.copy(weight = "", repsText = "", durationSeconds = 60, duration = "1:00") },
        ),
    )

    val programGroups = listOf(
        ProgramGroup(
            split = "push",
            label = "Push",
            muscles = "Chest, shoulders, triceps",
            programs = listOf(
                ProgramCard("push-gym", "Push · Gym", "full_gym", "Gym", "6 ex · 55 min"),
                ProgramCard("push-home", "Push · Home", "home_dumbbells", "Home", "5 ex · 45 min"),
                ProgramCard("push-bw", "Push · Bodyweight", "bodyweight", "Bodyweight", "5 ex · 35 min"),
            ),
        ),
        ProgramGroup(
            split = "pull",
            label = "Pull",
            muscles = "Back, biceps, rear delts",
            programs = listOf(ProgramCard("pull-gym", "Pull · Gym", "full_gym", "Gym", "6 ex · 55 min")),
        ),
    )

    val programDetail = ProgramDetail(
        id = "pull-gym",
        name = "Pull",
        split = "pull",
        splitLabel = "Pull",
        muscles = "Back, biceps, rear delts",
        level = "Intermediate",
        summary = "6 exercises · about 55 min",
        variants = listOf(
            ProgramVariant("pull-gym", "Gym", selected = true),
            ProgramVariant("pull-home", "Home", selected = false),
            ProgramVariant("pull-bw", "Bodyweight", selected = false),
        ),
        items = listOf(
            ProgramItemRow(1, "barbell-row", "Barbell row", "80 kg", "4 × 8"),
            ProgramItemRow(2, "lat-pulldown", "Lat pulldown", "55 kg", "3 × 10"),
            ProgramItemRow(3, "pull-up", "Pull-up", null, "3 × 8–12"),
            ProgramItemRow(4, "face-pull", "Face pull", "20 kg", "3 × 15"),
        ),
        unavailable = null,
    )

    val pr = ActiveWorkoutEvent.PrAchieved(
        setId = "set3",
        exerciseName = "Barbell row",
        kind = PrKind.MAX_WEIGHT,
        label = "Heaviest weight",
        value = "82.5 kg × 8",
    )

    /** s-finish: work left. */
    val finishConfirm = FinishConfirm(
        exercisesDone = "5 of 6 exercises done.",
        lost = "2 sets of hammer curl aren’t logged and won’t be saved.",
        elapsed = "47:20",
        sets = StatValue("16", "sets"),
        volume = StatValue("8,920", "kg"),
        discards = false,
    )

    /** Finish with nothing logged. */
    val finishEmpty = FinishConfirm(
        exercisesDone = "0 of 1 exercises done.",
        lost = "3 sets of barbell row aren’t logged and won’t be saved.",
        elapsed = "3:05",
        sets = StatValue("0", "sets"),
        volume = StatValue("0", "kg"),
        discards = true,
    )

    /** 16 Nov 2026, 09:00 UTC. */
    private const val MONDAY_16_NOV = 1_794_819_600_000L
    private const val TWO_NOV = 1_793_610_000_000L

    val summary = WorkoutSummary(
        workoutId = "w1",
        title = "Pull day complete",
        startedAtMs = MONDAY_16_NOV,
        duration = StatValue("52", "min"),
        course = names.mapIndexed { i, name -> CourseStep("we${i + 1}", i + 1, name, done = true, current = false) },
        prs = listOf(
            SummaryPr(
                exerciseName = "Barbell row",
                kind = PrKind.MAX_WEIGHT,
                label = "Heaviest weight",
                value = "82.5 kg × 8",
                previousBest = "previous best 80 kg × 8",
                previousAtMs = TWO_NOV,
            ),
        ),
        volume = StatValue("9,840", "kg"),
        counts = StatValue("18", "sets · 6 exercises"),
        calories = StatValue("~310", "kcal"),
        caloriesTip = "Based on 70 kg — add your weight in Profile for a better estimate",
    )
}
