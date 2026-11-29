// Everything the Exercises grid sends up, in one holder (the Route fills it with the ViewModel's functions).
package app.yeahbuddy.android.ui.exercises

/** What the grid sends up. One holder instead of nine lambdas; method references keep it stable across frames. */
data class ExerciseListActions(
    val onQueryChange: (String) -> Unit,
    val onBodyPartSelected: (String?) -> Unit,
    val onEquipmentSelected: (String?) -> Unit,
    val onLevelSelected: (String?) -> Unit,
    val onCategorySelected: (String?) -> Unit,
    val onClearFilters: () -> Unit,
    val onRefresh: () -> Unit,
    val onOpenExercise: (String) -> Unit,
)
