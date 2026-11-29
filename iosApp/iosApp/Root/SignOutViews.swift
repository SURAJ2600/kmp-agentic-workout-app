// M06 (D1): what "Sign out" shows while it makes sure nothing is lost. First "Backing up…" (one backup try), then,
// only if something is still only on this phone, the dialog: "2 workouts aren't backed up yet." / "Signing out
// deletes them from this phone." [Try backup again] [Sign out and delete] [Cancel]. A sheet rather than an alert, so
// the dialog has an E2E id like Android's. A workout in progress is never ended silently: "You have a workout in
// progress." [Finish and sign out] [Cancel] (when something isn't backed up either, that dialog wins and adds "Your
// workout in progress will be finished first."). Android twin: ui/profile/SignOutBackup.kt.
import Shared
import SwiftUI

/// The shared SignOutCheck as a Swift value: what is only on this phone (D1).
struct UnsyncedData: Equatable, Identifiable, Sendable {
    let workouts: Int
    let changes: Int
    /// Nothing waits (the shared rule): sign out right away.
    let backedUp: Bool
    /// A workout is being logged: signing out finishes it first.
    var workoutInProgress = false

    var id: String {
        "unsynced"
    }

    /// The extra line under the D1 dialog's body when a workout is in progress.
    var finishesWorkoutLine: String? {
        workoutInProgress ? String(localized: "Your workout in progress will be finished first.") : nil
    }

    /// The D1 dialog's title.
    var title: String {
        switch workouts {
        case 0: String(localized: "Some changes aren’t backed up yet.")
        case 1: String(localized: "1 workout isn’t backed up yet.")
        default: String(localized: "\(workouts) workouts aren’t backed up yet.")
        }
    }
}

extension UnsyncedData {
    init(_ check: SignOutCheck) {
        self.init(
            workouts: Int(check.unsyncedWorkouts),
            changes: Int(check.unsyncedChanges),
            backedUp: check.backedUp,
            workoutInProgress: check.hasActiveWorkout
        )
    }
}

/// Where "Sign out" is (M06, D1).
enum SignOutStep: Equatable {
    case idle
    /// "Backing up…": the shared check runs (one backup try), then the sign-out when everything is backed up.
    case backingUp
    /// The "… aren't backed up yet" dialog.
    case notBackedUp(UnsyncedData)
    /// Everything is backed up but a workout is being logged: "You have a workout in progress."
    case workoutInProgress
}

/// "Backing up…" over the app; taps don't reach the app below while it shows.
struct SignOutProgress: View {
    var body: some View {
        ZStack {
            Color.yb.scrim
                .ignoresSafeArea()
                .accessibilityHidden(true)
            VStack(spacing: Tokens.Space.md) {
                ProgressView()
                    .tint(Color.yb.text)
                Text("Backing up…")
                    .ybTextStyle(.bodyL)
                    .foregroundStyle(Color.yb.text)
            }
            .padding(Tokens.Space.xl2)
            .background(Color.yb.surfaceRaised, in: RoundedRectangle(cornerRadius: Tokens.Radius.md))
            .accessibilityElement(children: .combine)
            .accessibilityAddTraits(.updatesFrequently)
            .accessibilityIdentifier(TestIds.shared.SIGN_OUT_PROGRESS)
        }
    }
}

/// The D1 dialog, presented as a sheet as tall as its content (full height at accessibility text sizes).
struct UnsyncedSignOutDialog: View {
    let unsynced: UnsyncedData
    let onRetry: () -> Void
    let onSignOutAndDelete: () -> Void
    let onCancel: () -> Void

    var body: some View {
        SignOutSheet(
            title: unsynced.title,
            lines: [String(localized: "Signing out deletes them from this phone.")]
                + [unsynced.finishesWorkoutLine].compactMap(\.self),
            dialogId: TestIds.shared.SIGN_OUT_UNSYNCED_DIALOG,
            onCancel: onCancel
        ) {
            Button(action: onRetry) { YBButtonLabel(title: "Try backup again") }
                .buttonStyle(YBButtonStyle())
                .accessibilityIdentifier(TestIds.shared.SIGN_OUT_RETRY_BACKUP)
            Button(action: onSignOutAndDelete) { YBButtonLabel(title: "Sign out and delete") }
                .buttonStyle(YBButtonStyle(kind: .danger))
                .accessibilityIdentifier(TestIds.shared.SIGN_OUT_DELETE)
        }
    }
}

/// Everything is backed up but a workout is being logged: "You have a workout in progress."
struct WorkoutInProgressSignOutDialog: View {
    let onFinishAndSignOut: () -> Void
    let onCancel: () -> Void

    var body: some View {
        SignOutSheet(
            title: String(localized: "You have a workout in progress."),
            lines: [String(localized: "Signing out will finish it and save what you’ve logged.")],
            dialogId: TestIds.shared.SIGN_OUT_WORKOUT_DIALOG,
            onCancel: onCancel
        ) {
            Button(action: onFinishAndSignOut) { YBButtonLabel(title: "Finish and sign out") }
                .buttonStyle(YBButtonStyle())
                .accessibilityIdentifier(TestIds.shared.SIGN_OUT_FINISH_WORKOUT)
        }
    }
}

/// A sign-out dialog: title, body lines, its buttons and Cancel last, as tall as its content.
private struct SignOutSheet<Buttons: View>: View {
    let title: String
    let lines: [String]
    let dialogId: String
    let onCancel: () -> Void
    @ViewBuilder let buttons: Buttons
    @State private var contentHeight: CGFloat?
    @State private var bottomInset: CGFloat = 0
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: Tokens.Space.sm) {
                Text(verbatim: title)
                    .ybTextStyle(.titleL)
                    .foregroundStyle(Color.yb.text)
                    .accessibilityAddTraits(.isHeader)
                ForEach(lines, id: \.self) { line in
                    Text(verbatim: line)
                        .ybTextStyle(.bodyM)
                        .foregroundStyle(Color.yb.textSecondary)
                }
                VStack(spacing: Tokens.Space.sm) {
                    buttons
                    Button(action: onCancel) {
                        Text("Cancel")
                            .ybTextStyle(.labelL)
                            .foregroundStyle(Color.yb.text)
                            .frame(maxWidth: .infinity, minHeight: Tokens.Size.touchMin)
                            .contentShape(Rectangle())
                    }
                    .accessibilityIdentifier(TestIds.shared.SIGN_OUT_CANCEL)
                }
                .padding(.top, Tokens.Space.lg)
            }
            .padding(.horizontal, Tokens.Space.xl)
            .padding(.top, Tokens.Space.xl2)
            .padding(.bottom, Tokens.Space.lg)
            .frame(maxWidth: Tokens.Layout.MaxWidth.form)
            .frame(maxWidth: .infinity)
            .onGeometryChange(for: CGFloat.self) { $0.size.height } action: { contentHeight = $0 }
        }
        .scrollBounceBehavior(.basedOnSize)
        .accessibilityIdentifier(dialogId)
        .onGeometryChange(for: CGFloat.self) { $0.safeAreaInsets.bottom } action: { bottomInset = $0 }
        .presentationDetents(SaveProgressSheet.detents(
            contentHeight: contentHeight,
            bottomInset: bottomInset,
            largeText: dynamicTypeSize.isAccessibilitySize
        ))
        .presentationDragIndicator(.visible)
        .presentationBackground(Color.yb.surfaceRaised)
    }
}

#if DEBUG
    #Preview("Backing up · dark") {
        Color.yb.background
            .overlay { SignOutProgress() }
            .preferredColorScheme(.dark)
    }

    #Preview("Not backed up · dark") {
        Color.yb.background
            .sheet(isPresented: .constant(true)) {
                UnsyncedSignOutDialog(
                    unsynced: UnsyncedData(workouts: 2, changes: 5, backedUp: false),
                    onRetry: {}, onSignOutAndDelete: {}, onCancel: {}
                )
            }
            .preferredColorScheme(.dark)
    }

    #Preview("Workout in progress · dark") {
        Color.yb.background
            .sheet(isPresented: .constant(true)) {
                WorkoutInProgressSignOutDialog(onFinishAndSignOut: {}, onCancel: {})
            }
            .preferredColorScheme(.dark)
    }

    #Preview("Not backed up, workout in progress · dark") {
        Color.yb.background
            .sheet(isPresented: .constant(true)) {
                UnsyncedSignOutDialog(
                    unsynced: UnsyncedData(workouts: 2, changes: 5, backedUp: false, workoutInProgress: true),
                    onRetry: {}, onSignOutAndDelete: {}, onCancel: {}
                )
            }
            .preferredColorScheme(.dark)
    }

    #Preview("Only changes · light · large type") {
        Color.yb.background
            .sheet(isPresented: .constant(true)) {
                UnsyncedSignOutDialog(
                    unsynced: UnsyncedData(workouts: 0, changes: 1, backedUp: false),
                    onRetry: {}, onSignOutAndDelete: {}, onCancel: {}
                )
            }
            .preferredColorScheme(.light)
            .environment(\.dynamicTypeSize, .accessibility3)
    }
#endif
