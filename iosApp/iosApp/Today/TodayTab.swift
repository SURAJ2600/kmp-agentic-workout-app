// The Today tab's navigation: Today → History (See all) → one workout, and Today → Muscle balance. Compact width
// (iPhone, Split View): one NavigationStack that pushes each screen. Regular width (iPad, wide windows): a
// NavigationSplitView with Today beside a detail column ("Pick a workout to see its sets." until something is opened)
// that shows History, a workout or the muscle map, and pushes a workout over History (list-detail, like Workouts).
// Android twin: the Today tab's NavHost + ListDetailPaneScaffold.
import Shared
import SwiftUI

enum TodayRoute: Hashable {
    case history
    case workout(id: String)
    case muscleMap
}

struct TodayTab: View {
    let model: TodayModel
    var onBrowsePrograms: () -> Void = {}
    @Environment(\.horizontalSizeClass) private var sizeClass
    @State private var path: [TodayRoute] = []

    var body: some View {
        if sizeClass == .regular {
            NavigationSplitView {
                today { path = [$0] }
                    .navigationSplitViewColumnWidth(min: Tokens.Layout.Pane.list, ideal: Tokens.Layout.MaxWidth.form)
            } detail: {
                NavigationStack(path: $path) {
                    DetailHint(text: "Pick a workout to see its sets.")
                        .navigationDestination(for: TodayRoute.self) { destination($0) }
                }
            }
        } else {
            NavigationStack(path: $path) {
                today { path.append($0) }
                    .navigationDestination(for: TodayRoute.self) { destination($0) }
            }
        }
    }

    private func today(open: @escaping (TodayRoute) -> Void) -> some View {
        TodayView(model: model, actions: TodayActions(
            onOpenWorkout: { open(.workout(id: $0)) },
            onSeeAll: { open(.history) },
            onOpenMuscleMap: { open(.muscleMap) },
            onBrowsePrograms: onBrowsePrograms
        ))
    }

    @ViewBuilder private func destination(_ route: TodayRoute) -> some View {
        switch route {
        case .history:
            LazyModel(make: model.history?.list) { list in
                HistoryListView(
                    model: list,
                    onOpen: { path.append(.workout(id: $0)) },
                    onBrowsePrograms: onBrowsePrograms
                )
            }
        case let .workout(id):
            LazyModel(make: model.history?.detail) { detail in
                HistoryDetailView(model: detail, workoutId: id, onClosed: { close(workoutId: id) })
            }
        case .muscleMap:
            LazyModel(make: model.history?.muscleMap) { MuscleMapView(model: $0) }
        }
    }

    /// The workout was deleted (here or by a sync pull): drop it, and anything above it, from the stack.
    private func close(workoutId: String) {
        if let index = path.lastIndex(of: .workout(id: workoutId)) {
            path.removeSubrange(index...)
        }
    }
}

/// The empty detail column on a wide window before anything is opened.
private struct DetailHint: View {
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

/// Makes a screen's model the first time the screen appears and keeps it for the screen's life (its Store closes
/// with it). Without a factory (previews, tests) it shows the plain background.
struct LazyModel<Model: AnyObject, Content: View>: View {
    let make: (@MainActor () -> Model)?
    @ViewBuilder let content: (Model) -> Content
    @State private var model: Model?

    var body: some View {
        Group {
            if let model {
                content(model)
            } else {
                Color.yb.background.ignoresSafeArea()
            }
        }
        .onAppear {
            if model == nil {
                model = make?()
            }
        }
    }
}
