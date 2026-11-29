// What the Today screen can ask for: Start, the dev card's Refresh, and where each tap leads (History, a workout,
// the muscle map, Workouts › Programs). TodayRoute builds it from the ViewModel and TodayTab's links.
package app.yeahbuddy.android.ui.today

/** Everything Today can ask for (one object instead of six callbacks). */
data class TodayActions(
    val onStart: () -> Unit,
    val onRefresh: () -> Unit,
    val onOpenHistory: () -> Unit,
    val onOpenWorkout: (workoutId: String) -> Unit,
    val onOpenMuscleMap: () -> Unit,
    val onBrowsePrograms: () -> Unit,
) {
    companion object {
        /** Previews and tests that don't care about a callback. */
        val None = TodayActions({}, {}, {}, {}, {}, {})
    }
}

/** Where the dashboard's taps lead (TodayTab passes them to the dashboard slot). */
data class TodayLinks(
    val onOpenHistory: () -> Unit,
    val onOpenWorkout: (workoutId: String) -> Unit,
    val onOpenMuscleMap: () -> Unit,
)
