// The active session (s-active-session), shown full screen over the tabs (`.fullScreenCover` from the shell). Top:
// collapse (or swipe down) to the mini bar, the session clock, the title and Finish. Then the numbered course, the
// current exercise with its "Last time … · try …" hint, the two big steppers for the next set, the set table and one
// orange "Complete set". Tapping a stepper's number opens a keypad. Strings arrive display-ready from shared code.
// Over it: the rest panel while a rest runs (s-rest-timer), the PR medal for a few seconds after a record, and the
// s-finish sheet. On a wide window (≥ 840 pt, regular width) the course moves to a supporting pane (SessionLayouts).
// SessionView wires the model; SessionContent is plain state + closures (previews). Android twin: SessionScreen.kt.
import Shared
import SwiftUI

struct SessionView: View {
    @Bindable var model: ActiveWorkoutModel
    @State private var keypad: KeypadTarget?
    @State private var keypadText = ""
    @State private var addSwap: AddSwapMode?
    @State private var width: CGFloat = 0
    @Environment(\.horizontalSizeClass) private var horizontalSizeClass
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        Group {
            if let session = model.session {
                SessionContent(session: session, actions: actions, isWide: isWide)
            } else {
                Color.yb.background.ignoresSafeArea()
            }
        }
        .onGeometryChange(for: CGFloat.self, of: \.size.width) { width = $0 }
        .overlay(alignment: .top) {
            if let record = model.lastPr {
                PrCelebration(record: record, onDismiss: { model.prShown() })
                    .padding(.horizontal, Tokens.Space.xl)
                    .padding(.top, Tokens.Space.sm)
                    .frame(maxWidth: Tokens.Layout.MaxWidth.reading)
                    .transition(reduceMotion ? .identity : .move(edge: .top).combined(with: .opacity))
                    .task(id: record.setId) {
                        do {
                            try await Task.sleep(for: PrCelebration.shownFor)
                            model.prShown()
                        } catch {
                            // cancelled: a newer record replaced it, or the session closed
                        }
                    }
            }
        }
        .animation(reduceMotion ? nil : .easeOut(duration: Tokens.Motion.slow), value: model.lastPr?.setId)
        .sensoryFeedback(.success, trigger: model.lastPr?.setId) { _, setId in setId != nil }
        .sheet(item: $addSwap) { mode in
            AddSwapSheet(
                initialMode: mode,
                makeSearch: model.makeExerciseSearch,
                onAdd: { model.addExercise($0) },
                onSwap: { model.swapExercise($0, to: $1) }
            )
        }
        .alert(
            Text(keypad?.field.title ?? "Weight"),
            isPresented: Binding(get: { keypad != nil }, set: {
                if !$0 {
                    keypad = nil
                }
            }),
            presenting: keypad
        ) { target in
            TextField(text: $keypadText) { Text(target.field.title) }
                .keyboardType(target.field == .weight ? .decimalPad : .numberPad)
            Button("Cancel", role: .cancel) {}
            Button("Done") { submit(target) }
        }
        .sheet(item: Binding(get: { model.finishConfirm.map(FinishPrompt.init) }, set: {
            if $0 == nil {
                model.keepGoing() // swiped away
            }
        })) { prompt in
            FinishSheet(
                confirm: prompt.confirm,
                onFinish: { model.finishConfirmed() },
                onKeepGoing: { model.keepGoing() },
                onDiscard: { model.discard() }
            )
            .presentationDetents([.medium, .large])
            .presentationDragIndicator(.visible)
            .presentationBackground(Color.yb.surfaceRaised)
            .presentationCornerRadius(Tokens.Radius.lg)
        }
    }

    /// Supporting pane only when the window is really wide: Split View can make an iPad compact.
    private var isWide: Bool {
        horizontalSizeClass == .regular && width >= Tokens.Layout.WindowClass.expanded
    }

    private var actions: SessionActions {
        SessionActions(
            collapse: { model.collapseSession() },
            finish: { model.finishClicked() },
            selectExercise: { model.selectExercise($0) },
            completeSet: { model.completeSet() },
            toggleSet: { model.toggleSet($0) },
            removeSet: { model.removeSet($0) },
            stepWeight: { model.stepWeight($0, by: $1) },
            stepReps: { model.stepReps($0, by: $1) },
            stepDuration: { model.stepDuration($0, by: $1) },
            typeValue: { row, field in
                keypadText = field == .weight ? row.weight : row.repsText
                keypad = KeypadTarget(setId: row.setId, field: field)
            },
            addSet: { model.addSet($0) },
            addExercise: { addSwap = .add },
            swapExercise: { addSwap = .swap(workoutExerciseId: $0.workoutExerciseId, name: $0.name) },
            restMinus: { model.restMinus() },
            restPlus: { model.restPlus() },
            skipRest: { model.skipRest() }
        )
    }

    private func submit(_ target: KeypadTarget) {
        switch target.field {
        case .weight: model.enterWeight(target.setId, text: keypadText)
        case .reps: model.enterReps(target.setId, text: keypadText)
        }
    }
}

/// The finish sheet's item (FinishConfirm is a Kotlin class, so it gets its identity here).
private struct FinishPrompt: Identifiable {
    let confirm: FinishConfirm

    var id: Int {
        confirm.hash
    }
}

/// The value the keypad is typing into.
struct KeypadTarget: Identifiable, Equatable {
    enum Field {
        case weight, reps

        var title: LocalizedStringResource {
            switch self {
            case .weight: "Weight"
            case .reps: "Reps"
            }
        }
    }

    let setId: String
    let field: Field

    var id: String {
        "\(setId)-\(field)"
    }
}

/// What the session sends up (closures, not method references: Swift 6.2.1 crashes on `model.method` references).
struct SessionActions {
    var collapse: () -> Void = {}
    var finish: () -> Void = {}
    var selectExercise: (String) -> Void = { _ in }
    var completeSet: () -> Void = {}
    var toggleSet: (String) -> Void = { _ in }
    var removeSet: (String) -> Void = { _ in }
    var stepWeight: (String, Int) -> Void = { _, _ in }
    var stepReps: (String, Int) -> Void = { _, _ in }
    var stepDuration: (String, Int) -> Void = { _, _ in }
    var typeValue: (SetRow, KeypadTarget.Field) -> Void = { _, _ in }
    var addSet: (String) -> Void = { _ in }
    var addExercise: () -> Void = {}
    var swapExercise: (CurrentExercise) -> Void = { _ in }
    var restMinus: () -> Void = {}
    var restPlus: () -> Void = {}
    var skipRest: () -> Void = {}
}

struct SessionContent: View {
    let session: ActiveSession
    var actions = SessionActions()
    /// The course as a supporting pane on the left (s-ad-session) instead of the strip.
    var isWide = false
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        VStack(spacing: 0) {
            SessionTopBar(session: session, actions: actions)
            if isWide {
                HStack(spacing: 0) {
                    SessionCoursePane(
                        session: session,
                        onSelect: actions.selectExercise,
                        onAddExercise: actions.addExercise
                    )
                    .frame(width: Tokens.Layout.Pane.supporting)
                    Rectangle()
                        .fill(Color.yb.outline)
                        .frame(width: Tokens.Border.hairline)
                        .accessibilityHidden(true)
                    SessionLogging(session: session, actions: actions, showsAddExercise: false)
                }
            } else {
                CourseStrip(course: session.course, split: session.split, onSelect: actions.selectExercise)
                SessionLogging(session: session, actions: actions, showsAddExercise: true)
            }
        }
        .overlay {
            if let rest = session.rest {
                ZStack(alignment: .bottom) {
                    Color.yb.scrim
                        .ignoresSafeArea()
                        .accessibilityHidden(true)
                    RestPanel(
                        rest: rest,
                        defaultSeconds: session.current.map { Int($0.restSeconds) },
                        split: session.split,
                        onMinus: actions.restMinus,
                        onPlus: actions.restPlus,
                        onSkip: actions.skipRest,
                        onCollapse: actions.collapse
                    )
                }
                .transition(reduceMotion ? .identity : .move(edge: .bottom).combined(with: .opacity))
            }
        }
        .animation(reduceMotion ? nil : .easeOut(duration: Tokens.Motion.slow), value: session.rest == nil)
        .background(Color.yb.background)
        .accessibilityIdentifier(TestIds.shared.SESSION_SCREEN)
    }
}

/// The current exercise, its steppers and rows, and the one orange "Complete set" pinned at the bottom.
private struct SessionLogging: View {
    let session: ActiveSession
    let actions: SessionActions
    let showsAddExercise: Bool

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: Tokens.Space.lg) {
                if let current = session.current {
                    CurrentExerciseView(current: current, unit: session.unitSymbol, actions: actions)
                } else {
                    Text("Add an exercise to start logging.")
                        .ybTextStyle(.bodyL)
                        .foregroundStyle(Color.yb.textSecondary)
                        .padding(.vertical, Tokens.Space.xl3)
                        .frame(maxWidth: .infinity)
                }
                if showsAddExercise {
                    Button(action: actions.addExercise) {
                        YBButtonLabel(title: "Add exercise", systemImage: "plus")
                    }
                    .buttonStyle(YBButtonStyle(kind: .tonal))
                    .accessibilityIdentifier(TestIds.shared.SESSION_ADD_EXERCISE)
                }
            }
            .padding(.horizontal, Tokens.Space.xl)
            .padding(.vertical, Tokens.Space.lg)
            .frame(maxWidth: Tokens.Layout.MaxWidth.reading)
            .frame(maxWidth: .infinity)
        }
        .safeAreaInset(edge: .bottom, spacing: 0) {
            if session.current?.next != nil {
                Button(action: actions.completeSet) {
                    YBButtonLabel(title: "Complete set", systemImage: "checkmark")
                }
                .buttonStyle(YBButtonStyle(kind: .accent))
                .accessibilityIdentifier(TestIds.shared.SESSION_COMPLETE_SET)
                .padding(.horizontal, Tokens.Space.xl)
                .padding(.vertical, Tokens.Space.md)
                .frame(maxWidth: Tokens.Layout.MaxWidth.reading)
                .frame(maxWidth: .infinity)
                .background(Color.yb.background)
            }
        }
    }
}

/// Collapse · clock · title · Finish. A swipe down on it collapses too (like the design's "swipe the session down").
private struct SessionTopBar: View {
    let session: ActiveSession
    let actions: SessionActions

    var body: some View {
        HStack(spacing: Tokens.Space.sm) {
            Button(action: actions.collapse) {
                Image(systemName: "chevron.down")
                    .font(.title3.weight(.semibold))
                    .foregroundStyle(Color.yb.text)
                    .frame(width: Tokens.Size.touchMin, height: Tokens.Size.touchMin)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityLabel(Text("Minimise workout"))
            .accessibilityIdentifier(TestIds.shared.SESSION_COLLAPSE)
            Text(verbatim: session.elapsed)
                .ybTextStyle(.titleM)
                .monospacedDigit()
                .foregroundStyle(Color.yb.text)
                .accessibilityLabel(Text("Time \(session.elapsed)"))
                .accessibilityIdentifier(TestIds.shared.SESSION_CLOCK)
            Text(verbatim: session.title)
                .ybTextStyle(.bodyM)
                .foregroundStyle(Color.yb.textSecondary)
                .lineLimit(1)
                .frame(maxWidth: .infinity)
            Button(action: actions.finish) {
                Text("Finish")
                    .ybTextStyle(.labelL)
                    .foregroundStyle(Color.yb.text)
                    .padding(.horizontal, Tokens.Space.md)
                    .frame(minHeight: Tokens.Size.touchMin)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityIdentifier(TestIds.shared.SESSION_FINISH)
        }
        .padding(.horizontal, Tokens.Space.sm)
        .contentShape(Rectangle())
        .gesture(
            DragGesture(minimumDistance: Self.swipeDistance).onEnded { drag in
                if drag.translation.height > Self.swipeDistance {
                    actions.collapse()
                }
            }
        )
    }

    private static let swipeDistance: CGFloat = 60
}

/// The numbered course: done exercises fill with the split hue, the current one is ringed and larger. Tap to jump.
private struct CourseStrip: View {
    let course: [CourseStep]
    let split: String?
    let onSelect: (String) -> Void

    var body: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: Tokens.Space.sm) {
                ForEach(course, id: \.workoutExerciseId) { step in
                    Button {
                        onSelect(step.workoutExerciseId)
                    } label: {
                        circle(step)
                            .frame(minWidth: Tokens.Size.touchMin, minHeight: Tokens.Size.touchMin)
                            .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel(Text("Exercise \(step.number), \(step.name)"))
                    .accessibilityValue(step.done ? Text("Done") : Text(verbatim: ""))
                    .accessibilityAddTraits(step.current ? .isSelected : [])
                }
            }
            .padding(.horizontal, Tokens.Space.xl)
        }
        .accessibilityIdentifier(TestIds.shared.SESSION_COURSE)
    }

    private var hue: Color {
        SplitArt.color(split) ?? Color.yb.text
    }

    private func circle(_ step: CourseStep) -> some View {
        let size = step.current ? Tokens.Size.touchMin : Tokens.Size.pictogram * Self.smallScale
        return Text(verbatim: "\(step.number)")
            .ybTextStyle(.labelL)
            .foregroundStyle(step.done ? Color.yb.background : Color.yb.text)
            .frame(width: size, height: size)
            .background(step.done ? hue : Color.yb.surface, in: Circle())
            .overlay {
                Circle().strokeBorder(
                    step.current ? hue : Color.yb.outline,
                    lineWidth: step.current ? Tokens.Border.strong : Tokens.Border.hairline
                )
            }
    }

    private static let smallScale = 0.8
}

#if DEBUG
    #Preview("Session · dark") {
        SessionContent(session: WorkoutPreviewData.session())
            .preferredColorScheme(.dark)
    }

    #Preview("Session · light") {
        SessionContent(session: WorkoutPreviewData.session())
            .preferredColorScheme(.light)
    }

    #Preview("Session · large type") {
        SessionContent(session: WorkoutPreviewData.session())
            .environment(\.dynamicTypeSize, .accessibility3)
    }

    #Preview("Session resting · dark") {
        SessionContent(session: WorkoutPreviewData.session(rest: WorkoutPreviewData.rest()))
            .preferredColorScheme(.dark)
    }
#endif
