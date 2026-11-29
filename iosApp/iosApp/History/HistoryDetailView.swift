// One finished workout (s-history-detail): the split roundel, title and "Tue 10 Nov · 07:12", the stat tiles (minutes,
// volume, records), every exercise with its sets ("72.5 kg × 8", PR marked in accentInk, never by colour alone), and
// the one orange button, "Repeat this workout". ⋯ › Delete asks "Delete this workout?" first; once deleted (here or
// by a sync pull from another phone) the Store says Closed and the screen goes back. Share and the companion's line
// wait for M16 / M10. Android twin: ui/history/HistoryDetailScreen.kt.
import Shared
import SwiftUI

struct HistoryDetailView: View {
    let model: HistoryDetailModel
    let workoutId: String
    /// The workout is gone: go back.
    let onClosed: () -> Void

    var body: some View {
        @Bindable var model = model
        Group {
            switch model.display {
            case .loading:
                Color.yb.background.ignoresSafeArea()
            case let .content(detail):
                HistoryDetailContent(detail: detail, onRepeat: { model.repeatWorkout() })
                    .toolbar {
                        ToolbarItem(placement: .primaryAction) {
                            Menu {
                                Button(role: .destructive) {
                                    model.askDelete()
                                } label: {
                                    Label("Delete", systemImage: "trash")
                                }
                                .accessibilityIdentifier(TestIds.shared.HISTORY_DETAIL_DELETE)
                            } label: {
                                Label("More", systemImage: "ellipsis.circle")
                            }
                            .accessibilityIdentifier(TestIds.shared.HISTORY_DETAIL_MENU)
                        }
                    }
            case .closed:
                Color.yb.background.ignoresSafeArea()
                    .onAppear { onClosed() }
            }
        }
        .navigationBarTitleDisplayMode(.inline)
        .alert("Delete this workout?", isPresented: $model.isConfirmingDelete) {
            Button("Delete", role: .destructive) { model.confirmDelete() }
                .accessibilityIdentifier(TestIds.shared.HISTORY_DELETE_CONFIRM)
            Button("Cancel", role: .cancel) { model.cancelDelete() }
        } message: {
            Text("It’s removed from your history and stats on all your devices. This can’t be undone.")
        }
        .task(id: workoutId) { await model.show(workoutId) }
    }
}

struct HistoryDetailContent: View {
    let detail: HistoryDetail
    let onRepeat: () -> Void

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: Tokens.Space.lg) {
                HStack(spacing: Tokens.Space.md) {
                    SplitRoundel(split: detail.split ?? "", size: Tokens.Size.buttonPrimary)
                    VStack(alignment: .leading, spacing: Tokens.Space.xxs) {
                        Text(verbatim: detail.title)
                            .ybTextStyle(.headlineM)
                            .foregroundStyle(Color.yb.text)
                            .accessibilityAddTraits(.isHeader)
                        Text(verbatim: Self.when(detail.startedAtMs))
                            .ybTextStyle(.bodyM)
                            .foregroundStyle(Color.yb.textSecondary)
                        Text(verbatim: detail.counts.text)
                            .ybTextStyle(.bodyM)
                            .foregroundStyle(Color.yb.textSecondary)
                    }
                }
                HStack(spacing: Tokens.Space.sm) {
                    StatTile(value: detail.duration.value, caption: String(localized: "minutes"))
                    StatTile(value: detail.volume.value, caption: String(localized: "\(detail.volume.label) volume"))
                    StatTile(
                        value: "\(detail.records)",
                        caption: detail.records == 1 ? String(localized: "record") : String(localized: "records"),
                        isRecord: detail.records > 0
                    )
                }
                if let calories = detail.calories {
                    CaloriesLine(text: Self.caloriesText(calories), tip: detail.caloriesTip)
                }
                ForEach(detail.exercises, id: \.workoutExerciseId) { exercise in
                    ExerciseLog(exercise: exercise)
                }
            }
            .padding(.horizontal, Tokens.Space.xl)
            .padding(.vertical, Tokens.Space.lg)
            .frame(maxWidth: Tokens.Layout.MaxWidth.reading, alignment: .leading)
            .frame(maxWidth: .infinity)
        }
        .safeAreaInset(edge: .bottom, spacing: 0) {
            Button(action: onRepeat) {
                YBButtonLabel(title: "Repeat this workout", systemImage: "arrow.counterclockwise")
            }
            .buttonStyle(YBButtonStyle(kind: .accent))
            .accessibilityIdentifier(TestIds.shared.HISTORY_DETAIL_REPEAT)
            .padding(.horizontal, Tokens.Space.xl)
            .padding(.vertical, Tokens.Space.md)
            .frame(maxWidth: Tokens.Layout.MaxWidth.reading)
            .frame(maxWidth: .infinity)
            .background(Color.yb.background)
        }
        .background(Color.yb.background)
    }

    /// "~410 kcal estimated" (number and unit from the Store).
    static func caloriesText(_ calories: StatValue) -> String {
        String(localized: "\(calories.value) \(calories.label) estimated")
    }

    /// "Tue 10 Nov · 07:12", in the phone's time zone and language.
    static func when(_ epochMs: Int64) -> String {
        let date = SummaryContent.date(epochMs)
        return "\(SummaryContent.day(epochMs)) · \(date.formatted(date: .omitted, time: .shortened))"
    }
}

/// "~410 kcal estimated ⓘ": the ⓘ shows the generic estimate tip.
private struct CaloriesLine: View {
    let text: String
    let tip: String
    @State private var isShowingTip = false

    var body: some View {
        HStack(spacing: Tokens.Space.xxs) {
            Text(verbatim: text)
                .ybTextStyle(.bodyM)
                .foregroundStyle(Color.yb.text)
            Button {
                isShowingTip = true
            } label: {
                Label("How calories are estimated", systemImage: "info.circle")
                    .labelStyle(.iconOnly)
                    .foregroundStyle(Color.yb.textSecondary)
                    .frame(width: Tokens.Size.touchMin, height: Tokens.Size.touchMin)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .popover(isPresented: $isShowingTip) {
                Text(verbatim: tip)
                    .ybTextStyle(.bodyM)
                    .foregroundStyle(Color.yb.text)
                    .fixedSize(horizontal: false, vertical: true)
                    .frame(maxWidth: Tokens.Layout.Pane.supporting)
                    .padding(Tokens.Space.lg)
                    .presentationCompactAdaptation(.popover)
            }
        }
    }
}

/// One stat tile: a big number over its caption.
private struct StatTile: View {
    let value: String
    let caption: String
    var isRecord = false

    var body: some View {
        VStack(alignment: .leading, spacing: Tokens.Space.xxs) {
            Text(verbatim: value)
                .ybTextStyle(.titleL)
                .monospacedDigit()
                .foregroundStyle(isRecord ? Color.yb.accentInk : Color.yb.text)
                .lineLimit(1)
                .minimumScaleFactor(Self.minimumScale)
            Text(verbatim: caption)
                .ybTextStyle(.caption)
                .foregroundStyle(Color.yb.textSecondary)
                .lineLimit(2)
        }
        .padding(.horizontal, Tokens.Space.md)
        .padding(.vertical, Tokens.Space.sm)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(Color.yb.surface, in: RoundedRectangle(cornerRadius: Tokens.Radius.sm))
        .accessibilityElement(children: .combine)
    }

    private static let minimumScale = 0.6
}

/// An exercise and its completed sets, in the order done ("1   72.5 kg × 8   PR").
private struct ExerciseLog: View {
    let exercise: HistoryExercise

    var body: some View {
        VStack(alignment: .leading, spacing: Tokens.Space.sm) {
            HStack(spacing: Tokens.Space.sm) {
                SplitSymbol(split: exercise.split)
                Text(verbatim: exercise.name)
                    .ybTextStyle(.titleM)
                    .foregroundStyle(Color.yb.text)
                    .frame(maxWidth: .infinity, alignment: .leading)
                Text("\(exercise.sets.count) sets")
                    .ybTextStyle(.caption)
                    .foregroundStyle(Color.yb.textSecondary)
            }
            .accessibilityElement(children: .combine)
            .accessibilityAddTraits(.isHeader)
            ForEach(exercise.sets, id: \.setId) { set in
                HStack(spacing: Tokens.Space.sm) {
                    Text(verbatim: "\(set.number)")
                        .ybTextStyle(.bodyM)
                        .monospacedDigit()
                        .foregroundStyle(Color.yb.textTertiary)
                        .frame(width: Tokens.Size.icon, alignment: .leading)
                    Text(verbatim: set.text)
                        .ybTextStyle(.bodyM)
                        .monospacedDigit()
                        .foregroundStyle(set.isWarmup ? Color.yb.textSecondary : Color.yb.text)
                        .frame(maxWidth: .infinity, alignment: .leading)
                    if set.isPr {
                        PrBadge()
                    }
                }
                .accessibilityElement(children: .combine)
            }
        }
        .padding(.horizontal, Tokens.Space.lg)
        .padding(.vertical, Tokens.Space.md)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(Color.yb.surface, in: RoundedRectangle(cornerRadius: Tokens.Radius.md))
    }
}

#if DEBUG
    #Preview("History detail · dark") {
        NavigationStack {
            HistoryDetailContent(detail: HistoryPreviewData.detail(), onRepeat: {})
        }
        .preferredColorScheme(.dark)
    }

    #Preview("History detail · light, large type") {
        NavigationStack {
            HistoryDetailContent(detail: HistoryPreviewData.detail(), onRepeat: {})
        }
        .preferredColorScheme(.light)
        .environment(\.dynamicTypeSize, .accessibility3)
    }
#endif
