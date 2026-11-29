// What a new workout starts with: a program's items, one exercise, a repeat of a finished workout (M07 D6), the
// Today card's choice (M07 D5) or the companion's plan card (M10). Reads only; WorkoutRepository calls it inside its
// write transaction, so the plan and the rows it writes see the same database.
package app.yeahbuddy.workout

import app.yeahbuddy.db.Catalog_program
import app.yeahbuddy.db.Workout_exercise
import app.yeahbuddy.db.YeahBuddyDatabase

/**
 * What the Today card's Start opens for a split (M07 D5): a visible program of it, else a repeat of the newest
 * finished workout of it, else an empty workout. [title] names a workout whose plan has no title ("Push day").
 */
internal data class TodayStart(val programId: String?, val fromWorkoutId: String?, val title: String)

internal data class StartRequest(
    val source: WorkoutSource,
    val programId: String? = null,
    val exerciseId: String? = null,
    val fromWorkoutId: String? = null,
    val title: String? = null,
    val companionPlan: CompanionPlan? = null,
)

internal data class StartPlan(
    val source: WorkoutSource,
    val programId: String?,
    val title: String?,
    val exercises: List<PlannedExercise>,
)

internal data class PlannedExercise(
    val exerciseId: String,
    val name: String,
    val range: IntRange?,
    val rest: Int?,
    val sets: Int?,
    val available: Boolean,
    /** True = [range] and [rest] win over the user's setting (a repeat); false = the setting wins (a program). */
    val planFirst: Boolean = false,
)

internal class StartPlanner(db: YeahBuddyDatabase) {
    private val workouts = db.workoutQueries
    private val catalog = db.catalogQueries

    /** What a new workout would start with; null = its program, exercise or workout isn't here. */
    fun planOf(request: StartRequest): StartPlan? {
        val source = request.source
        val plan = when (source) {
            WorkoutSource.PROGRAM -> request.programId?.let(::visibleProgram)?.let { programPlan(source, it) }

            WorkoutSource.EXERCISE -> request.exerciseId?.let { catalog.exerciseById(it).executeAsOneOrNull() }
                ?.let { StartPlan(source, null, null, listOf(PlannedExercise(it.id, it.name, null, null, null, true))) }

            WorkoutSource.REPEAT -> request.fromWorkoutId?.let { repeatPlan(source, it) }

            WorkoutSource.TODAY_CARD -> todayPlan(request)

            WorkoutSource.COMPANION -> request.companionPlan?.let { companionPlan(source, it) }

            WorkoutSource.EMPTY -> StartPlan(source, null, null, emptyList())
        }
        return plan?.let { it.copy(title = it.title ?: request.title) }
    }

    /**
     * The Today card's choice for [split] (D5). Programs matching the profile's [location], then its [level], come
     * first; a program or workout whose every exercise is hidden is passed over.
     */
    fun todayStart(split: String, location: String?, level: String?): TodayStart {
        val program = catalog.visiblePrograms().executeAsList()
            .filter { it.split == split }
            .sortedWith(
                compareByDescending<Catalog_program> { it.location_type == location }
                    .thenByDescending { it.level == level },
            )
            .firstOrNull { programPlan(WorkoutSource.TODAY_CARD, it) != null }
        val repeat = if (program == null) {
            workouts.latestFinishedOfSplit(split).executeAsOneOrNull()
                ?.takeIf { repeatPlan(WorkoutSource.TODAY_CARD, it) != null }
        } else {
            null
        }
        return TodayStart(program?.id, repeat, title = splitDayTitle(split))
    }

    /**
     * D5, as [todayStart] chose it: its program, else its repeat, else empty. A program hidden or a workout deleted
     * between drawing the card and the tap falls down the chain to the empty one, titled "<Split> day" by the request.
     */
    private fun todayPlan(request: StartRequest): StartPlan =
        request.programId?.let(::visibleProgram)?.let { programPlan(request.source, it) }
            ?: request.fromWorkoutId?.let { repeatPlan(request.source, it) }
            ?: StartPlan(request.source, null, null, emptyList())

    /**
     * The coach's plan card (M10): its exercises in order with the card's sets, rep range and rest, which win over
     * the user's settings (like a repeat). One missing or hidden here is marked unavailable under the card's name.
     * Null when none of them is here.
     */
    private fun companionPlan(source: WorkoutSource, plan: CompanionPlan): StartPlan? = plan.exercises.map { e ->
        val visible = catalog.exerciseById(e.exerciseId).executeAsOneOrNull()?.takeIf { !it.hidden }
        PlannedExercise(
            exerciseId = e.exerciseId,
            name = visible?.name ?: e.name,
            range = e.repMin..e.repMax,
            rest = e.restSeconds,
            sets = e.sets,
            available = visible != null,
            planFirst = true,
        )
    }.takeIf { items -> items.any { it.available } }?.let { StartPlan(source, null, plan.title, it) }

    private fun visibleProgram(programId: String): Catalog_program? =
        catalog.programById(programId).executeAsOneOrNull()?.takeIf { !it.hidden }

    /** The program's items (hidden ones marked unavailable); null when every item is hidden. */
    private fun programPlan(source: WorkoutSource, program: Catalog_program): StartPlan? =
        catalog.programItems(program.id).executeAsList().map { item ->
            PlannedExercise(
                exerciseId = item.exercise_id,
                name = item.exercise_name,
                range = item.rep_min.toInt()..item.rep_max.toInt(),
                rest = item.rest_seconds?.toInt(),
                sets = item.sets.toInt(),
                available = item.exercise_hidden == 0L,
            )
        }.takeIf { items -> items.any { it.available } }?.let { StartPlan(source, program.id, program.name, it) }

    /**
     * A repeat of a finished workout (D6): its live exercises in order, each with as many sets as it completed there
     * (weights and reps come from the progression rule, like any start). Its rep range and rest win over the user's
     * setting; a workout pulled from another phone has none, so the setting or the defaults apply. Its program is
     * kept only while visible here. Null when the workout is gone, still open, or every exercise is hidden.
     */
    private fun repeatPlan(source: WorkoutSource, workoutId: String): StartPlan? {
        val from = workouts.workoutById(workoutId).executeAsOneOrNull()
            ?.takeIf { !it.deleted && it.ended_at != null } ?: return null
        val done = workouts.setsOf(from.id).executeAsList().filter { it.completed_at != null }
            .groupingBy { it.workout_exercise_id }.eachCount()
        val programId = from.program_id?.let(::visibleProgram)?.id
        return workouts.exercisesOf(from.id).executeAsList().map { row ->
            val visible = catalog.exerciseById(row.exercise_id).executeAsOneOrNull()?.takeIf { !it.hidden }
            PlannedExercise(
                exerciseId = row.exercise_id,
                name = visible?.name ?: row.exercise_name,
                range = row.range(),
                rest = row.rest_seconds?.toInt(),
                sets = done[row.id],
                available = visible != null,
                planFirst = true,
            )
        }.takeIf { items -> items.any { it.available } }?.let { StartPlan(source, programId, from.title, it) }
    }
}

/** The rep range this workout planned for the exercise (null = none stored, e.g. pulled from another phone). */
internal fun Workout_exercise.range(): IntRange? =
    if (rep_min != null && rep_max != null) rep_min.toInt()..rep_max.toInt() else null

/**
 * The Today card's empty-workout title: "Push day", "Pull day", "Leg day"
 * (The owner, 2026-11-25: gym wording, not "Legs day").
 */
internal fun splitDayTitle(split: String): String =
    "${(if (split == "legs") "leg" else split).replaceFirstChar { it.uppercase() }} day"
