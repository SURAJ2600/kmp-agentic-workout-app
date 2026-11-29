// Row builders for the workout tables with defaults, so each DB test names only what it cares about.
package app.yeahbuddy.db

object TrainingRows {

    fun workout(
        id: String,
        startedAt: Long = 1_000,
        endedAt: Long? = startedAt + 3_600_000,
        source: String = "empty",
        deleted: Boolean = false,
    ) = Workout(
        id = id,
        started_at = startedAt,
        ended_at = endedAt,
        source = source,
        program_id = null,
        title = null,
        notes = null,
        calories_est = null,
        created_at = startedAt,
        updated_at = startedAt,
        server_version = 0,
        deleted = deleted,
    )

    fun workoutExercise(
        id: String,
        workoutId: String,
        exerciseId: String = "bench",
        position: Long = 0,
        name: String = "Bench press",
        deleted: Boolean = false,
    ) = Workout_exercise(
        id = id,
        workout_id = workoutId,
        exercise_id = exerciseId,
        exercise_name = name,
        position = position,
        notes = null,
        rep_min = null,
        rep_max = null,
        rest_seconds = null,
        created_at = 0,
        updated_at = 0,
        server_version = 0,
        deleted = deleted,
    )

    fun set(
        id: String,
        workoutExerciseId: String,
        position: Long = 0,
        reps: Long? = 8,
        weightKg: Double? = 60.0,
        kind: String = "working",
        completedAt: Long? = 2_000,
        deleted: Boolean = false,
    ) = Workout_set(
        id = id,
        workout_exercise_id = workoutExerciseId,
        position = position,
        kind = kind,
        reps = reps,
        weight_kg = weightKg,
        duration_seconds = null,
        distance_m = null,
        completed_at = completedAt,
        is_pr = false,
        created_at = 0,
        updated_at = 0,
        server_version = 0,
        deleted = deleted,
    )

    /** One finished workout with one exercise and [sets] of (weight, reps). */
    fun YeahBuddyDatabase.logSession(
        workoutId: String,
        startedAt: Long,
        exerciseId: String = "bench",
        sets: List<Pair<Double, Long>>,
        endedAt: Long? = startedAt + 3_600_000,
    ) {
        workoutQueries.upsertWorkout(workout(workoutId, startedAt = startedAt, endedAt = endedAt))
        workoutQueries.upsertWorkoutExercise(workoutExercise("$workoutId-e", workoutId, exerciseId))
        sets.forEachIndexed { i, (w, r) ->
            workoutQueries.upsertSet(set("$workoutId-s$i", "$workoutId-e", i.toLong(), reps = r, weightKg = w))
        }
    }
}
