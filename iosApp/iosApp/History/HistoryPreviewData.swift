// Fixed history / muscle map states built from the Kotlin data classes, for previews and the model tests. Never
// starts Koin or touches the DB. Values follow the design frames (s-history-detail, s-muscle-map).
#if DEBUG
    import Foundation
    import Shared

    enum HistoryPreviewData {
        static func list() -> HistoryState {
            HistoryState(
                loading: false,
                months: [
                    HistoryMonth(year: 2026, month: 11, entries: [
                        TodayPreviewData.entry("Push day", split: "push", day: 10),
                        TodayPreviewData.entry("Leg day", split: "legs", day: 3),
                    ]),
                    HistoryMonth(year: 2026, month: 10, entries: [
                        TodayPreviewData.entry("Workout", split: nil, day: 28),
                    ]),
                ],
                canLoadMore: false,
                isEmpty: false
            )
        }

        static func detail(workoutId: String = "w-10") -> HistoryDetail {
            HistoryDetail(
                workoutId: workoutId,
                title: "Push day",
                split: "push",
                startedAtMs: 1_762_755_120_000,
                duration: StatValue(value: "58", label: "min"),
                volume: StatValue(value: "8,460", label: "kg"),
                records: 1,
                counts: StatValue(value: "7", label: "sets · 2 exercises"),
                calories: StatValue(value: "~310", label: "kcal"),
                caloriesTip: "Estimated from the exercises and the time — not measured",
                exercises: [
                    HistoryExercise(workoutExerciseId: "we-1", name: "Bench press", split: "push", sets: [
                        SummarySetLine(setId: "s-1", number: 1, text: "70 kg × 8", isWarmup: false, isPr: false),
                        SummarySetLine(setId: "s-2", number: 2, text: "72.5 kg × 8", isWarmup: false, isPr: true),
                        SummarySetLine(setId: "s-3", number: 3, text: "72.5 kg × 7", isWarmup: false, isPr: false),
                        SummarySetLine(setId: "s-4", number: 4, text: "70 kg × 8", isWarmup: false, isPr: false),
                    ]),
                    HistoryExercise(workoutExerciseId: "we-2", name: "Overhead press", split: "push", sets: [
                        SummarySetLine(setId: "s-5", number: 1, text: "42.5 kg × 8", isWarmup: false, isPr: false),
                        SummarySetLine(setId: "s-6", number: 2, text: "42.5 kg × 8", isWarmup: false, isPr: false),
                        SummarySetLine(setId: "s-7", number: 3, text: "40 kg × 9", isWarmup: false, isPr: false),
                    ]),
                ],
                prs: []
            )
        }

        static func muscleMap(period: MuscleMapPeriod = .week) -> MuscleMapState {
            let groups: [(MuscleGroup, Int32)] = [
                (.chest, 12), (.shouldersTriceps, 9), (.quads, 6), (.glutesHamstrings, 4),
                (.abs, 3), (.calves, 2), (.lowerBack, 0), (.backBiceps, 0),
            ]
            return MuscleMapState(
                period: period,
                loading: false,
                groups: groups.map { group, sets in
                    MuscleGroupSets(
                        group: group,
                        label: group.label,
                        row: group.row ?? .push,
                        sets: sets,
                        shade: sets == 0 ? 0 : min((sets - 1) / 3 + 1, 4),
                        fraction: Float(sets) / 12
                    )
                },
                front: TodayPreviewData.figure(.front),
                back: TodayPreviewData.figure(.back)
            )
        }
    }
#endif
