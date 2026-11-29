// The 4-tab shell (Today, Workouts, Companion, Profile).
// iOS 18+: the Tab API with .sidebarAdaptable (tab bar on iPhone, sidebar on iPad / wide windows).
// iOS 17 (our minimum): a plain tab bar. Both use the same tabs, screens and selection.
// A guest who taps Companion stays on their tab and gets the save-progress sheet instead (companionLocked).
import Shared
import SwiftUI

struct AppShell: View {
    /// Owned by RootModel (reset to Today on sign-out); RootView keeps the @SceneStorage copy.
    @Binding var selection: AppTab
    let today: TodayModel
    var profile: ProfileView?
    /// Makes the Workouts tab's models the first time it opens; nil (previews, tests) shows the placeholder.
    var makeExercises: (@MainActor () -> ExerciseModels)?
    /// M10: makes the Companion tab's models the first time it opens; nil (previews, tests) shows the placeholder.
    var makeCompanion: (@MainActor () -> CompanionModels)?
    var companionLocked = false
    var onCompanionLocked: @MainActor () -> Void = {}
    /// Today's "Browse programs" asked for Workouts › Programs; the Workouts tab clears it once it shows Programs.
    @State private var showPrograms = false

    var body: some View {
        let routes = TabRoutes(showPrograms: $showPrograms) {
            showPrograms = true
            self.selection = .workouts
        }
        let selection = TabSelection.binding(
            $selection,
            companionLocked: companionLocked,
            onCompanionLocked: onCompanionLocked
        )
        Group {
            if #available(iOS 18, *) {
                SidebarAdaptableShell(
                    selection: selection,
                    today: today,
                    profile: profile,
                    makeExercises: makeExercises,
                    makeCompanion: makeCompanion,
                    routes: routes
                )
            } else {
                TabBarShell(
                    selection: selection,
                    today: today,
                    profile: profile,
                    makeExercises: makeExercises,
                    makeCompanion: makeCompanion,
                    routes: routes
                )
            }
        }
        // Neutral tint for the whole app (tabs, buttons): orange is reserved for Start/Complete, which will opt in
        // with their own accent style.
        .tint(Color.yb.text)
        .activeWorkoutHost() // M05: the open workout's full-screen session and dialogs over the tabs
        .onChange(of: companionLocked, initial: true) { _, locked in
            if locked, self.selection == .companion {
                self.selection = .today // e.g. a saved selection from before signing out
            }
        }
    }
}

/// Links between tabs: Today's "Browse programs" opens Workouts › Programs.
struct TabRoutes {
    var showPrograms: Binding<Bool> = .constant(false)
    var openPrograms: () -> Void = {}
}

/// The tab selection, except that while Companion is locked a tap on it calls `onCompanionLocked` and the selected
/// tab stays as it was.
@MainActor
enum TabSelection {
    static func binding(
        _ selection: Binding<AppTab>,
        companionLocked: Bool,
        onCompanionLocked: @escaping @MainActor () -> Void
    ) -> Binding<AppTab> {
        Binding(
            get: { selection.wrappedValue },
            set: { tab in
                if tab == .companion, companionLocked {
                    MainActor.assumeIsolated { onCompanionLocked() } // SwiftUI sets bindings on the main thread
                } else {
                    selection.wrappedValue = tab
                }
            }
        )
    }
}

/// iOS 18+ shell.
@available(iOS 18, *)
struct SidebarAdaptableShell: View {
    @Binding var selection: AppTab
    let today: TodayModel
    var profile: ProfileView?
    var makeExercises: (@MainActor () -> ExerciseModels)?
    var makeCompanion: (@MainActor () -> CompanionModels)?
    var routes = TabRoutes()

    var body: some View {
        TabView(selection: $selection) {
            ForEach(AppTab.allCases) { tab in
                Tab(value: tab) {
                    TabScreen(
                        tab: tab,
                        today: today,
                        profile: profile,
                        makeExercises: makeExercises,
                        makeCompanion: makeCompanion,
                        routes: routes
                    )
                } label: {
                    tab.label
                }
            }
        }
        .tabViewStyle(.sidebarAdaptable)
    }
}

/// iOS 17 shell: the classic tab bar.
struct TabBarShell: View {
    @Binding var selection: AppTab
    let today: TodayModel
    var profile: ProfileView?
    var makeExercises: (@MainActor () -> ExerciseModels)?
    var makeCompanion: (@MainActor () -> CompanionModels)?
    var routes = TabRoutes()

    var body: some View {
        TabView(selection: $selection) {
            ForEach(AppTab.allCases) { tab in
                TabScreen(
                    tab: tab,
                    today: today,
                    profile: profile,
                    makeExercises: makeExercises,
                    makeCompanion: makeCompanion,
                    routes: routes
                )
                .tabItem { tab.label }
                .tag(tab)
            }
        }
    }
}

/// One tab's root screen, each with its own navigation (so every tab keeps its own back stack). Today and Workouts
/// bring their own: a NavigationSplitView on regular width, a NavigationStack on compact.
struct TabScreen: View {
    let tab: AppTab
    let today: TodayModel
    /// Nil only in previews and tests: the tab then shows the placeholder.
    var profile: ProfileView?
    var makeExercises: (@MainActor () -> ExerciseModels)?
    var makeCompanion: (@MainActor () -> CompanionModels)?
    var routes = TabRoutes()

    var body: some View {
        Group {
            if tab == .today {
                TodayTab(model: today, onBrowsePrograms: routes.openPrograms) // M07: its own stack / split view
            } else if tab == .workouts, let makeExercises {
                WorkoutsTab(makeModels: makeExercises, showPrograms: routes.showPrograms)
            } else if tab == .companion, let makeCompanion {
                CompanionTab(makeModels: makeCompanion) // M10: its own stack
            } else if tab == .profile, let profile, profile.ownsNavigation {
                profile // M04: a NavigationSplitView on regular width, its own stack on compact
            } else {
                NavigationStack {
                    switch tab {
                    case .profile:
                        if let profile {
                            profile
                        } else {
                            PlaceholderView(tab: tab)
                        }
                    case .today, .workouts, .companion: PlaceholderView(tab: tab)
                    }
                }
            }
        }
        .activeWorkoutMiniBar() // M05: above the tab bar on every tab while a workout is collapsed
        .accessibilityIdentifier(tab.testId)
    }
}

#if DEBUG
    /// A Today source with fixed data, for previews (never starts Koin or hits the network).
    @MainActor
    final class PreviewTodaySource: TodayStateSource {
        let currentState: TodayState
        init(_ state: TodayState) {
            currentState = state
        }

        func observeStates(_: (TodayState) -> Void) async {}
        func refresh() {}
        func onResume() {}
        func startSuggested() {}
        func close() {}
    }

    extension TodayModel {
        static func preview(_ server: ServerStatus) -> TodayModel {
            TodayModel(store: PreviewTodaySource(TodayPreviewData.loading(server: server)))
        }
    }

    #Preview("iOS 18+ · sidebar adaptable") {
        if #available(iOS 18, *) {
            SidebarAdaptableShell(
                selection: .constant(.today),
                today: .preview(ServerStatusOnline(serverVersion: "0.1.0+abc1234", minAndroid: "1.0", minIos: "17.0"))
            )
        }
    }

    #Preview("iOS 17 · tab bar") {
        TabBarShell(selection: .constant(.workouts), today: .preview(ServerStatusLoading.shared))
    }
#endif
