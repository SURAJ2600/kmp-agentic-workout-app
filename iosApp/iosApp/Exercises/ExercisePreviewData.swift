// Plain Kotlin states for the exercise previews and tests (no Koin, no network, no photos).
import Shared

extension ExerciseListState {
    static func make(
        query: String = "",
        filters: ExerciseFilters = .none,
        content: ExerciseListContent = ExerciseListContentLoading.shared,
        totalCount: Int32 = 0,
        options: FilterOptions = FilterOptions(bodyParts: [], equipment: [], levels: [], categories: []),
        refreshing: Bool = false,
        offline: Bool = false
    ) -> ExerciseListState {
        ExerciseListState(
            query: query,
            filters: filters,
            content: content,
            totalCount: totalCount,
            options: options,
            refreshing: refreshing,
            offline: offline
        )
    }

    static var previewList: ExerciseListState {
        make(
            filters: ExerciseFilters(bodyPart: "back", equipment: nil, level: nil, category: nil),
            content: ExerciseListContentContent(exercises: [
                ExerciseCard(
                    id: "row",
                    name: "Barbell row",
                    subtitle: "Barbell · Intermediate",
                    split: "pull",
                    imageUrl: nil
                ),
                ExerciseCard(
                    id: "pull",
                    name: "Pull-up",
                    subtitle: "Body only · Intermediate",
                    split: "pull",
                    imageUrl: nil
                ),
                ExerciseCard(
                    id: "lat",
                    name: "Lat pulldown",
                    subtitle: "Cable · Beginner",
                    split: "pull",
                    imageUrl: nil
                ),
            ]),
            totalCount: 873,
            options: FilterOptions(
                bodyParts: [FilterOption(value: "chest", label: "Chest"), FilterOption(value: "back", label: "Back")],
                equipment: [
                    FilterOption(value: "barbell", label: "Barbell"),
                    FilterOption(value: "cable", label: "Cable"),
                ],
                levels: [FilterOption(value: "beginner", label: "Beginner")],
                categories: [FilterOption(value: "strength", label: "Strength")]
            )
        )
    }
}

extension ExerciseFilters {
    static var none: ExerciseFilters {
        ExerciseFilters(bodyPart: nil, equipment: nil, level: nil, category: nil)
    }
}

extension ExerciseDetail {
    static var preview: ExerciseDetail {
        ExerciseDetail(
            id: "row",
            name: "Barbell row",
            split: "pull",
            splitLabel: "Pull",
            equipment: "Barbell",
            level: "Intermediate",
            primaryMuscles: "lats, middle back",
            secondaryMuscles: "biceps, rear delts",
            instructions: [
                "Hinge to 45°, bar under your shoulders, back flat.",
                "Pull the bar to your lower ribs, elbows close.",
                "Lower under control. Keep your hips still.",
            ],
            imageUrls: []
        )
    }
}

extension ExerciseHistory {
    /// Logged before (s-exercise-detail's "Last time … · Best …").
    static var preview: ExerciseHistory {
        ExerciseHistory(lastTime: "77.5 kg × 8, 8, 7", best: "80 kg × 6")
    }
}
