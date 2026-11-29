// Fixed workout and program states built from the Kotlin data classes, for previews and the model tests. Never starts
// Koin or touches the DB. Values follow the design frames (s-active-session, s-programs, s-program-detail).
#if DEBUG
    import Shared

    @MainActor
    enum WorkoutPreviewData {
        static func setRow(
            _ number: Int,
            previous: String? = "77.5 × 8",
            weight: Double? = 80,
            reps: Int? = 8,
            completed: Bool = false,
            isPr: Bool = false
        ) -> SetRow {
            SetRow(
                setId: "set-\(number)",
                number: Int32(number),
                previous: previous,
                weightKg: weight.map { KotlinDouble(value: $0) },
                weight: weight.map { $0.formatted() } ?? "",
                reps: reps.map { KotlinInt(int: Int32($0)) },
                repsText: reps.map(String.init) ?? "",
                durationSeconds: nil,
                duration: "",
                kind: .working,
                completed: completed,
                isPr: isPr
            )
        }

        static func current(nextSet: Int? = 3) -> CurrentExercise {
            let firstOpen = nextSet ?? 5 // nil = all four done
            let sets = (1 ... 4).map { setRow($0, completed: $0 < firstOpen) }
            return CurrentExercise(
                workoutExerciseId: "we-3",
                exerciseId: "barbell-row",
                name: "Barbell row",
                position: "Exercise 3 of 6 · set \(nextSet ?? 4) of 4",
                hint: "Last time 77.5 × 8 · try 80 × 8",
                timeBased: false,
                restSeconds: 90,
                sets: sets,
                nextSetId: nextSet.map { "set-\($0)" }
            )
        }

        static func session(current: CurrentExercise? = current(), rest: RestState? = nil) -> ActiveSession {
            let names = ["Pull-up", "Lat pulldown", "Barbell row", "Seated cable row", "Face pull", "Hammer curl"]
            return ActiveSession(
                workoutId: "w-1",
                title: "Pull day",
                split: "pull",
                startedAtMs: 0,
                elapsed: "24:18",
                course: names.enumerated().map { index, name in
                    CourseStep(
                        workoutExerciseId: "we-\(index + 1)",
                        number: Int32(index + 1),
                        name: name,
                        done: index < 2,
                        current: index == 2
                    )
                },
                current: current,
                rest: rest,
                miniBar: MiniBar(title: "Pull day 24:18", subtitle: "Barbell row · set 3 of 4"),
                completedSets: 10,
                unitSymbol: "kg"
            )
        }

        static func rest(endsAtMs: Int64 = 0) -> RestState {
            RestState(
                setId: "set-3",
                endsAtMs: endsAtMs,
                totalSeconds: 90,
                remainingSeconds: 72,
                remaining: "1:12",
                title: "Rest · set 4 of 4 next",
                next: "Next: Barbell row, 80 kg × 8"
            )
        }

        /// s-summary's frame: "Pull day complete", one PR, ~310 kcal on the assumed 70 kg; M10: optional on-device
        /// line.
        static func summary(prs: Bool = true, line: String? = nil) -> WorkoutSummary {
            let names = ["Pull-up", "Lat pulldown", "Barbell row", "Seated cable row", "Face pull", "Hammer curl"]
            return WorkoutSummary(
                workoutId: "w-1",
                title: "Pull day complete",
                startedAtMs: 1_763_280_000_000,
                duration: StatValue(value: "52", label: "min"),
                course: names.enumerated().map { index, name in
                    CourseStep(
                        workoutExerciseId: "we-\(index + 1)",
                        number: Int32(index + 1),
                        name: name,
                        done: true,
                        current: false
                    )
                },
                prs: prs ? [
                    SummaryPr(
                        exerciseName: "Barbell row",
                        kind: .maxWeight,
                        label: "Heaviest weight",
                        value: "82.5 kg × 8",
                        previousBest: "previous best 80 kg × 8",
                        previousAtMs: KotlinLong(value: 1_762_041_600_000)
                    ),
                ] : [],
                volume: StatValue(value: "9,840", label: "kg"),
                counts: StatValue(value: "18", label: "sets · 6 exercises"),
                calories: StatValue(value: "~310", label: "kcal"),
                caloriesTip: "Based on 70 kg — add your weight in Profile for a better estimate",
                summaryLine: line
            )
        }

        static func programGroups() -> [ProgramGroup] {
            [
                ProgramGroup(split: "push", label: "Push", muscles: "Chest, shoulders, triceps", programs: [
                    ProgramCard(
                        id: "push-gym",
                        name: "Push",
                        location: "full_gym",
                        locationLabel: "Gym",
                        summary: "6 ex · 55 min"
                    ),
                    ProgramCard(
                        id: "push-home",
                        name: "Push",
                        location: "home_dumbbells",
                        locationLabel: "Home",
                        summary: "5 ex · 40 min"
                    ),
                ]),
                ProgramGroup(split: "pull", label: "Pull", muscles: "Back, biceps, rear delts", programs: [
                    ProgramCard(
                        id: "pull-gym",
                        name: "Pull",
                        location: "full_gym",
                        locationLabel: "Gym",
                        summary: "6 ex · 55 min"
                    ),
                ]),
            ]
        }

        static func programDetail(unavailable: String? = "1 exercise unavailable") -> ProgramDetail {
            ProgramDetail(
                id: "pull-gym",
                name: "Pull",
                split: "pull",
                splitLabel: "Pull",
                muscles: "Back, biceps, rear delts",
                level: "Intermediate",
                summary: "6 exercises · about 55 min",
                variants: [
                    ProgramVariant(programId: "pull-gym", label: "Gym", selected: true),
                    ProgramVariant(programId: "pull-home", label: "Home", selected: false),
                    ProgramVariant(programId: "pull-bw", label: "Bodyweight", selected: false),
                ],
                items: [
                    ProgramItemRow(
                        number: 1,
                        exerciseId: "barbell-row",
                        name: "Barbell row",
                        weight: "80 kg",
                        setsReps: "4 × 8"
                    ),
                    ProgramItemRow(
                        number: 2,
                        exerciseId: "lat-pulldown",
                        name: "Lat pulldown",
                        weight: nil,
                        setsReps: "3 × 8–12"
                    ),
                ],
                unavailable: unavailable
            )
        }
    }
#endif
