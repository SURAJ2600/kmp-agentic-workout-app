// One exercise (s-exercise-detail; the detail column of s-ad-exercises): photo pager, split / equipment / level
// chips, muscles, numbered steps, "Last time 77.5 kg × 8, 8, 7 · Best 80 kg × 6" once it has been logged, and
// "Add to workout" (adds it to the open workout, or starts one; the session then opens). No coach yet (M10, M11).
// Android twin: ui/exercises/ExerciseDetailScreen.kt.
import Shared
import SwiftUI

struct ExerciseDetailView: View {
    let model: ExerciseDetailModel
    let exerciseId: String
    @Environment(ActiveWorkoutModel.self) private var activeWorkout: ActiveWorkoutModel?

    var body: some View {
        ExerciseDetailContent(
            display: model.display,
            onAddToWorkout: activeWorkout.map { workout in { workout.addExercise(exerciseId) } }
        )
        .task(id: exerciseId) { await model.show(exerciseId) }
    }
}

struct ExerciseDetailContent: View {
    let display: ExerciseDetailDisplay
    /// Nil (previews, no workout model) hides the button.
    var onAddToWorkout: (() -> Void)?

    var body: some View {
        ScrollView {
            switch display {
            case .loading:
                EmptyView()
            case .notFound:
                Text("This exercise is no longer in the library.")
                    .ybTextStyle(.bodyL)
                    .foregroundStyle(Color.yb.text)
                    .padding(Tokens.Space.xl)
                    .frame(maxWidth: .infinity, alignment: .leading)
            case let .exercise(exercise, history):
                ExerciseDetailBody(exercise: exercise, history: history)
                    .id(exercise.id)
            }
        }
        .safeAreaInset(edge: .bottom, spacing: 0) {
            if case .exercise = display, let onAddToWorkout {
                Button(action: onAddToWorkout) { YBButtonLabel(title: "Add to workout") }
                    .buttonStyle(YBButtonStyle(kind: .filled, minHeight: Tokens.Size.buttonSecondary))
                    .accessibilityIdentifier(TestIds.shared.EXERCISE_DETAIL_ADD)
                    .padding(.horizontal, Tokens.Space.xl)
                    .padding(.vertical, Tokens.Space.md)
                    .frame(maxWidth: Tokens.Layout.MaxWidth.reading)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .background(Color.yb.background)
            }
        }
        .background(Color.yb.background)
        .navigationBarTitleDisplayMode(.inline)
        .accessibilityIdentifier(TestIds.shared.EXERCISE_DETAIL)
    }
}

private struct ExerciseDetailBody: View {
    let exercise: ExerciseDetail
    let history: ExerciseHistory

    var body: some View {
        VStack(alignment: .leading, spacing: Tokens.Space.md) {
            PhotoPager(urls: exercise.imageUrls, name: exercise.name)
            VStack(alignment: .leading, spacing: Tokens.Space.md) {
                // Wraps to a column at large text sizes.
                ViewThatFits(in: .horizontal) {
                    HStack(spacing: Tokens.Space.sm) { chips }
                    VStack(alignment: .leading, spacing: Tokens.Space.sm) { chips }
                }
                Text(verbatim: exercise.name)
                    .ybTextStyle(.headlineM)
                    .foregroundStyle(Color.yb.text)
                    .accessibilityAddTraits(.isHeader)
                    .accessibilityIdentifier(TestIds.shared.EXERCISE_DETAIL_NAME)
                muscles
                Text("How to")
                    .ybTextStyle(.titleM)
                    .foregroundStyle(Color.yb.text)
                    .accessibilityAddTraits(.isHeader)
                    .padding(.top, Tokens.Space.xs)
                Steps(steps: exercise.instructions)
                if let line = historyLine {
                    Text(verbatim: line)
                        .ybTextStyle(.caption)
                        .foregroundStyle(Color.yb.textSecondary)
                        .padding(.top, Tokens.Space.xs)
                        .accessibilityIdentifier(TestIds.shared.EXERCISE_DETAIL_HISTORY)
                }
            }
            .padding(.horizontal, Tokens.Space.xl)
            .padding(.bottom, Tokens.Space.xl2)
        }
        .frame(maxWidth: Tokens.Layout.MaxWidth.reading, alignment: .leading)
    }

    /// "Last time 77.5 kg × 8, 8, 7 · Best 80 kg × 6"; nil before the first logged set.
    private var historyLine: String? {
        let parts = [
            history.lastTime.map { String(localized: "Last time \($0)") },
            history.best.map { String(localized: "Best \($0)") },
        ].compactMap(\.self)
        return parts.isEmpty ? nil : parts.joined(separator: " · ")
    }

    @ViewBuilder private var chips: some View {
        if let splitLabel = exercise.splitLabel {
            InfoChip(label: splitLabel, split: exercise.split)
        }
        InfoChip(label: exercise.equipment)
        InfoChip(label: exercise.level)
    }

    private var muscles: some View {
        let primary = Text("Primary").bold().foregroundStyle(Color.yb.text)
        var line = Text("\(primary) \(exercise.primaryMuscles)")
        if let secondary = exercise.secondaryMuscles {
            let label = Text("Secondary").bold().foregroundStyle(Color.yb.text)
            line = Text("\(line) · \(label) \(secondary)")
        }
        return line
            .ybTextStyle(.bodyM)
            .foregroundStyle(Color.yb.textSecondary)
    }
}

/// Swipe through the photos (free-exercise-db has a 2-frame sequence); page dots when there is more than one.
private struct PhotoPager: View {
    let urls: [String]
    let name: String

    var body: some View {
        let label = String(localized: "Library photo, \(name)")
        Group {
            if urls.count <= 1 {
                ExercisePhoto(url: urls.first, label: label)
            } else {
                TabView {
                    ForEach(urls, id: \.self) { url in
                        ExercisePhoto(url: url, label: label)
                    }
                }
                .tabViewStyle(.page(indexDisplayMode: .always))
            }
        }
        .aspectRatio(16 / 9, contentMode: .fit)
        .frame(maxWidth: .infinity)
        .accessibilityIdentifier(TestIds.shared.EXERCISE_DETAIL_IMAGES)
    }
}

/// A read-only chip (design `.chip`); the split chip carries its symbol and a tint of its hue.
private struct InfoChip: View {
    let label: String
    var split: String?

    var body: some View {
        // Outlined and transparent (design `.chip`); the split chip has no outline but a tint of its hue.
        let hue = SplitArt.color(split)
        let background = hue?.opacity(Tokens.Color.Split.tintAlpha) ?? .clear
        HStack(spacing: Tokens.Space.xs) {
            SplitSymbol(split: split)
            Text(verbatim: label)
        }
        .ybTextStyle(.labelM)
        .foregroundStyle(Color.yb.text)
        .padding(.horizontal, Tokens.Space.md)
        .padding(.vertical, Tokens.Space.xs)
        .background(background, in: RoundedRectangle(cornerRadius: Tokens.Radius.sm))
        .overlay {
            if hue == nil {
                RoundedRectangle(cornerRadius: Tokens.Radius.sm)
                    .strokeBorder(Color.yb.outlineStrong, lineWidth: Tokens.Border.hairline)
            }
        }
    }
}

private struct Steps: View {
    let steps: [String]

    var body: some View {
        VStack(alignment: .leading, spacing: Tokens.Space.sm) {
            ForEach(Array(steps.enumerated()), id: \.offset) { index, step in
                HStack(alignment: .firstTextBaseline, spacing: Tokens.Space.sm) {
                    Text(verbatim: "\(index + 1).")
                        .foregroundStyle(Color.yb.textSecondary)
                        .monospacedDigit()
                    Text(verbatim: step)
                        .foregroundStyle(Color.yb.text)
                        .frame(maxWidth: .infinity, alignment: .leading)
                }
                .ybTextStyle(.bodyM)
                .accessibilityElement(children: .ignore)
                .accessibilityLabel(Text("Step \(index + 1): \(step)"))
            }
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(TestIds.shared.EXERCISE_DETAIL_STEPS)
    }
}

#if DEBUG
    #Preview("Detail · dark") {
        NavigationStack { ExerciseDetailContent(display: .exercise(.preview, history: .preview), onAddToWorkout: {}) }
            .preferredColorScheme(.dark)
    }

    #Preview("Detail · light, large type") {
        NavigationStack { ExerciseDetailContent(display: .exercise(.preview, history: .preview), onAddToWorkout: {}) }
            .preferredColorScheme(.light)
            .environment(\.dynamicTypeSize, .accessibility3)
    }
#endif
