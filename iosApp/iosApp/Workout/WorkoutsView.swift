// The Workouts tab (s-programs, s-exercises, s-ad-exercises): a "Programs | Exercises" switch under the title and
// + (start an empty workout) in the toolbar. Regular width (iPad, iPhone Duo open): NavigationSplitView with the list
// beside the detail and the open card ringed. Compact (iPhone, Split View): a NavigationStack that pushes the detail.
// Android twin: ui/workout/WorkoutsTab.kt.
import Shared
import SwiftUI

/// The models behind the tab. Made when the tab is first opened (like the Android ViewModels), so the Stores' first
/// quiet refresh runs once the session is settled. (Named for M03's exercise library; M05 added the programs.)
struct ExerciseModels {
    let list: ExerciseListModel
    let detail: ExerciseDetailModel
    let programs: ProgramListModel
    let programDetail: ProgramDetailModel
}

struct WorkoutsTab: View {
    let makeModels: @MainActor () -> ExerciseModels
    /// Set by Today's "Browse programs": switch to Programs, then clear it.
    var showPrograms: Binding<Bool> = .constant(false)
    @State private var models: ExerciseModels?

    var body: some View {
        Group {
            if let models {
                WorkoutsView(models: models, showPrograms: showPrograms)
            } else {
                Color.yb.background.ignoresSafeArea()
            }
        }
        .onAppear {
            if models == nil {
                models = makeModels()
            }
        }
    }
}

/// Which list the switch shows. The raw value is saved per scene, so the choice survives a relaunch.
enum WorkoutsSection: String, CaseIterable, Identifiable {
    case programs, exercises

    var id: Self {
        self
    }

    var title: LocalizedStringResource {
        switch self {
        case .programs: "Programs"
        case .exercises: "Exercises"
        }
    }

    var testId: String {
        switch self {
        case .programs: TestIds.shared.WORKOUTS_PROGRAMS
        case .exercises: TestIds.shared.WORKOUTS_EXERCISES
        }
    }
}

struct WorkoutsView: View {
    let models: ExerciseModels
    var showPrograms: Binding<Bool> = .constant(false)
    @Environment(\.horizontalSizeClass) private var sizeClass
    @Environment(ActiveWorkoutModel.self) private var workout: ActiveWorkoutModel?
    @SceneStorage("workoutsSection") private var section: WorkoutsSection = .programs
    @State private var openExerciseId: String?
    @State private var openProgramId: String?

    var body: some View {
        Group {
            if sizeClass == .regular {
                NavigationSplitView {
                    list(selectedExercise: openExerciseId, selectedProgram: openProgramId)
                        .navigationSplitViewColumnWidth(Tokens.Layout.Pane.list)
                } detail: {
                    detail
                }
            } else {
                NavigationStack {
                    list(selectedExercise: nil, selectedProgram: nil)
                        .navigationDestination(item: $openExerciseId) { id in
                            ExerciseDetailView(model: models.detail, exerciseId: id)
                        }
                        .navigationDestination(item: $openProgramId) { id in
                            programDetail(id)
                        }
                }
            }
        }
        .onChange(of: showPrograms.wrappedValue, initial: true) { _, show in
            if show {
                section = .programs
                showPrograms.wrappedValue = false
            }
        }
        // One observation each for the tab, whichever layout and section shows.
        .task { await models.list.observe() }
        .task { await models.programs.observe() }
    }

    private func list(selectedExercise: String?, selectedProgram: String?) -> some View {
        Group {
            switch section {
            case .programs:
                ProgramListView(
                    model: models.programs,
                    selectedId: selectedProgram,
                    onOpen: { openProgramId = $0 },
                    onStartEmpty: workout.map { workout in { workout.startEmpty() } }
                )
            case .exercises:
                ExerciseListView(model: models.list, selectedId: selectedExercise, onOpen: { openExerciseId = $0 })
            }
        }
        .safeAreaInset(edge: .top, spacing: 0) {
            Picker("Show", selection: $section) {
                ForEach(WorkoutsSection.allCases) { section in
                    Text(section.title).tag(section).accessibilityIdentifier(section.testId)
                }
            }
            .pickerStyle(.segmented)
            .padding(.horizontal, Tokens.Space.xl)
            .padding(.vertical, Tokens.Space.sm)
            .background(Color.yb.background)
        }
        .navigationTitle("Workouts")
        .toolbar {
            if let workout {
                ToolbarItem(placement: .primaryAction) {
                    Button {
                        workout.startEmpty()
                    } label: {
                        Label("Start empty workout", systemImage: "plus")
                    }
                    .accessibilityIdentifier(TestIds.shared.WORKOUTS_ADD)
                }
            }
        }
    }

    @ViewBuilder private var detail: some View {
        switch section {
        case .programs:
            if let openProgramId {
                NavigationStack { programDetail(openProgramId) }
            } else {
                PickHint(text: "Pick a program to see its exercises.")
            }
        case .exercises:
            if let openExerciseId {
                ExerciseDetailView(model: models.detail, exerciseId: openExerciseId)
            } else {
                PickHint(text: "Pick an exercise to see how to do it.")
            }
        }
    }

    private func programDetail(_ id: String) -> some View {
        ProgramDetailView(
            model: models.programDetail,
            programId: id,
            onStart: { workout?.startProgram($0) },
            onNotFound: { openProgramId = nil }
        )
    }
}

/// The empty detail column on a wide window before a card is picked.
private struct PickHint: View {
    let text: LocalizedStringResource

    var body: some View {
        Text(text)
            .ybTextStyle(.bodyL)
            .foregroundStyle(Color.yb.textSecondary)
            .multilineTextAlignment(.center)
            .padding(Tokens.Space.xl)
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .background(Color.yb.background)
    }
}
