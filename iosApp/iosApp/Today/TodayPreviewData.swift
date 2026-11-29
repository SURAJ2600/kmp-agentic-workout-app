// Fixed Today / history data for SwiftUI previews (never starts Koin or reads the database).
#if DEBUG
    import Foundation
    import Shared

    enum TodayPreviewData {
        /// Before the first read: only the server status (Kotlin's default arguments don't reach Swift here).
        static func loading(server: ServerStatus = ServerStatusLoading.shared) -> TodayState {
            TodayState(
                loading: true,
                date: nil,
                week: [],
                stats: nil,
                suggestion: nil,
                balance: [],
                figure: [],
                recent: [],
                isEmpty: false,
                server: server
            )
        }

        static func week() -> [StripDay] {
            let splits: [String?] = ["push", nil, "legs", nil, "cardio", nil, nil]
            return splits.enumerated().map { index, split in
                StripDay(
                    day: CalendarDay(year: 2026, month: 11, day: Int32(10 + index), isoDayOfWeek: Int32(index + 2) % 7),
                    sessions: split == nil ? 0 : 1,
                    split: split,
                    isToday: index == splits.count - 1
                )
            }
        }

        static func figure(_ view: BodyView) -> [ShadedRegion] {
            MuscleMap.shared.regions(view: view).map { region in
                ShadedRegion(region: region, shade: region.group.row == .push ? 4 : region.group.row == .legs ? 2 : 0)
            }
        }

        static func entry(_ title: String, split: String?, day: Int32) -> HistoryEntry {
            HistoryEntry(
                workoutId: "w-\(day)",
                title: title,
                split: split,
                startedAtMs: 1_763_190_000_000 + Int64(day) * 86_400_000,
                day: CalendarDay(year: 2026, month: 11, day: day, isoDayOfWeek: 1),
                durationMinutes: 58,
                volume: StatValue(value: "8,460", label: "kg")
            )
        }

        static func state() -> TodayState {
            TodayState(
                loading: false,
                date: CalendarDay(year: 2026, month: 11, day: 16, isoDayOfWeek: 1),
                week: week(),
                stats: WeekLine(
                    sessions: 3,
                    target: KotlinInt(int: 4),
                    volume: StatValue(value: "12,480", label: "kg"),
                    caloriesKcal: KotlinInt(int: 920),
                    caloriesTip: "Estimated from the exercises and the time — not measured",
                    streakWeeks: 3
                ),
                suggestion: TodayPlan(split: "pull", title: "Pull day", daysSinceTrained: KotlinInt(int: 8)),
                balance: [
                    BalanceRowSets(row: .push, label: "Chest, shoulders", sets: 12),
                    BalanceRowSets(row: .legs, label: "Legs", sets: 9),
                    BalanceRowSets(row: .core, label: "Core", sets: 4),
                    BalanceRowSets(row: .pull, label: "Back, biceps", sets: 0),
                ],
                figure: figure(.front),
                recent: [
                    entry("Push day", split: "push", day: 10),
                    entry("Leg day", split: "legs", day: 12),
                    entry("Workout", split: nil, day: 14),
                ],
                isEmpty: false,
                server: ServerStatusLoading.shared
            )
        }

        static func empty() -> TodayState {
            TodayState(
                loading: false,
                date: CalendarDay(year: 2026, month: 11, day: 16, isoDayOfWeek: 1),
                week: week().map { StripDay(day: $0.day, sessions: 0, split: nil, isToday: $0.isToday) },
                stats: WeekLine(
                    sessions: 0,
                    target: nil,
                    volume: StatValue(value: "0", label: "kg"),
                    caloriesKcal: nil,
                    caloriesTip: "",
                    streakWeeks: 0
                ),
                suggestion: TodayPlan(split: "push", title: "Push day", daysSinceTrained: nil),
                balance: [],
                figure: [],
                recent: [],
                isEmpty: true,
                server: ServerStatusOffline(problem: .noConnection)
            )
        }
    }
#endif
