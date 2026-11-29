// Plain states for the exercise previews (no Koin, no network, no images).
package app.yeahbuddy.android.ui.exercises

import app.yeahbuddy.catalog.ExerciseCard
import app.yeahbuddy.catalog.ExerciseDetail
import app.yeahbuddy.catalog.ExerciseFilters
import app.yeahbuddy.catalog.ExerciseListContent
import app.yeahbuddy.catalog.ExerciseListState
import app.yeahbuddy.catalog.FilterOption
import app.yeahbuddy.catalog.FilterOptions

internal object ExercisePreviewData {
    private val cards = listOf(
        ExerciseCard("row", "Barbell row", "Barbell · Intermediate", "pull", imageUrl = null),
        ExerciseCard("pull", "Pull-up", "Body only · Intermediate", "pull", imageUrl = null),
        ExerciseCard("lat", "Lat pulldown", "Cable · Beginner", "pull", imageUrl = null),
        ExerciseCard("seated", "Seated cable row", "Cable · Beginner", "pull", imageUrl = null),
    )

    private val options = FilterOptions(
        bodyParts = listOf(FilterOption("chest", "Chest"), FilterOption("back", "Back")),
        equipment = listOf(FilterOption("barbell", "Barbell"), FilterOption("cable", "Cable")),
        levels = listOf(FilterOption("beginner", "Beginner"), FilterOption("intermediate", "Intermediate")),
        categories = listOf(FilterOption("strength", "Strength"), FilterOption("stretching", "Stretching")),
    )

    val list = ExerciseListState(
        filters = ExerciseFilters(bodyPart = "back"),
        content = ExerciseListContent.Content(cards),
        totalCount = 873,
        options = options,
    )

    val noResults = list.copy(query = "zercher", content = ExerciseListContent.NoResults)

    val noActions = ExerciseListActions({}, {}, {}, {}, {}, {}, {}, {})

    val detail = ExerciseDetail(
        id = "row",
        name = "Barbell row",
        split = "pull",
        splitLabel = "Pull",
        equipment = "Barbell",
        level = "Intermediate",
        primaryMuscles = "lats, middle back",
        secondaryMuscles = "biceps, rear delts",
        instructions = listOf(
            "Hinge to 45°, bar under your shoulders, back flat.",
            "Pull the bar to your lower ribs, elbows close.",
            "Lower under control. Keep your hips still.",
        ),
        imageUrls = emptyList(),
    )
}
