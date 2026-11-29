// Everything the open workout puts over the tabs, applied once to the shell (`.activeWorkoutHost()`): the one
// observation of ActiveWorkoutStore (state + one-shot events), one full-screen cover (session → summary →
// notification prompt, so finishing never closes and reopens it), the "A workout is already open" question, and the
// in-app "rest done" haptic + sound. The mini bar sits inside each tab (`.activeWorkoutMiniBar()`), so it lands
// above the tab bar. Like wrapping the Android shell in ActiveWorkoutHost. Without a model in the environment
// (previews, tests) it does nothing.
import Shared
import SwiftUI

extension View {
    func activeWorkoutHost() -> some View {
        modifier(ActiveWorkoutHost())
    }
}

private struct ActiveWorkoutHost: ViewModifier {
    @Environment(ActiveWorkoutModel.self) private var model: ActiveWorkoutModel?

    func body(content: Content) -> some View {
        if let model {
            content.modifier(ActiveWorkoutPresenter(model: model))
        } else {
            content
        }
    }
}

private struct ActiveWorkoutPresenter: ViewModifier {
    @Bindable var model: ActiveWorkoutModel

    func body(content: Content) -> some View {
        content
            .task { await model.observeState() }
            .task { await model.observeEvents() }
            .fullScreenCover(isPresented: Binding(get: { model.cover != nil }, set: {
                if !$0 {
                    model.collapseSession()
                }
            })) {
                WorkoutCover(model: model)
            }
            .onChange(of: model.restDoneCount) {
                // Rest ran out with the app open. With notification permission the alert's banner and sound already
                // played (IosRestAlarm.willPresent); without it iOS fires nothing, so this is the only signal.
                AccessibilityNotification.Announcement(String(localized: "Rest done")).post()
                Task { await IosRestAlarm.restDoneInApp() }
            }
            .confirmationDialog(
                "A workout is already open",
                isPresented: $model.isAskingResumeOrDiscard,
                titleVisibility: .visible
            ) {
                Button("Resume workout") { model.resume() }
                    .accessibilityIdentifier(TestIds.shared.ALREADY_ACTIVE_RESUME)
                Button("Discard it and start new", role: .destructive) { model.discardAndStartNew() }
                    .accessibilityIdentifier(TestIds.shared.ALREADY_ACTIVE_DISCARD)
                Button("Cancel", role: .cancel) {}
            } message: {
                Text("Pick up where you left off, or throw that workout away and start this one.")
            }
            .alert("This isn’t on this phone any more.", isPresented: $model.isShowingNotFound) {
                Button("OK", role: .cancel) {}
            }
    }
}

/// The cover's content. Keeps the last screen while the cover slides away, so it never flashes blank.
private struct WorkoutCover: View {
    let model: ActiveWorkoutModel
    @State private var shown: ActiveWorkoutModel.Cover = .session

    var body: some View {
        Group {
            switch model.cover ?? shown {
            case .session:
                SessionView(model: model)
                    .tint(Color.yb.text)
            case let .summary(workoutId):
                SummaryView(workoutId: workoutId, makeModel: model.makeSummary, onDone: { model.summaryClosed() })
                    .id(workoutId)
            case .notificationPrompt:
                NotificationPromptView(
                    onAllow: { Task { await model.allowNotifications() } },
                    onNotNow: { model.notificationPromptClosed() }
                )
            }
        }
        .onChange(of: model.cover, initial: true) { _, cover in
            if let cover {
                shown = cover
            }
        }
    }
}
