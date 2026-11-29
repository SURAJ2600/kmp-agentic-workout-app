// The finish summary (s-summary), in the workout's full-screen cover right after Finish: "Pull day complete", the
// date and time, the course, each PR with its previous best, then volume, time and calories (always "estimated",
// with an info tip; without a body weight the tip says it assumed 70 kg). A success haptic when there is a PR. M10: a
// one-line recap written by the phone's own model, captioned "Written on your phone", only when the shared summary
// has one (showSummaryLine). No Share yet (M16). SummaryView owns a WorkoutSummaryModel (its own Store, closed with
// it);
// SummaryContent is plain state + closures. Android twin: ui/workout/SummaryScreen.kt.
import Shared
import SwiftUI

struct SummaryView: View {
    let workoutId: String
    let makeModel: (@MainActor () -> WorkoutSummaryModel)?
    let onDone: () -> Void
    @State private var model: WorkoutSummaryModel?

    var body: some View {
        Group {
            if let model {
                SummaryLoader(model: model, workoutId: workoutId, onDone: onDone)
            } else {
                Color.yb.background.ignoresSafeArea()
            }
        }
        .task {
            if model == nil {
                model = makeModel?()
            }
            if model == nil {
                onDone() // previews and tests have no Store: nothing to show
            }
        }
    }
}

private struct SummaryLoader: View {
    let model: WorkoutSummaryModel
    let workoutId: String
    let onDone: () -> Void

    var body: some View {
        Group {
            switch model.display {
            case .loading:
                Color.yb.background.ignoresSafeArea()
            case let .summary(summary):
                SummaryContent(summary: summary, onDone: onDone)
            case .notFound:
                Color.yb.background.ignoresSafeArea()
                    .onAppear { onDone() }
            }
        }
        .task(id: workoutId) { await model.show(workoutId) }
    }
}

struct SummaryContent: View {
    let summary: WorkoutSummary
    let onDone: () -> Void

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: Tokens.Space.xl2) {
                VStack(alignment: .leading, spacing: Tokens.Space.xs) {
                    Text(verbatim: summary.title)
                        .ybTextStyle(.headlineM)
                        .foregroundStyle(Color.yb.text)
                        .accessibilityAddTraits(.isHeader)
                    Text(verbatim: "\(Self.day(summary.startedAtMs)) · \(summary.duration.text)")
                        .ybTextStyle(.bodyM)
                        .foregroundStyle(Color.yb.textSecondary)
                    Text(verbatim: summary.counts.text)
                        .ybTextStyle(.bodyM)
                        .foregroundStyle(Color.yb.textSecondary)
                }
                if summary.showSummaryLine, let line = summary.summaryLine {
                    SummaryAiLine(line: line)
                }
                SummaryCourse(course: summary.course)
                ForEach(Array(summary.prs.enumerated()), id: \.offset) { _, record in
                    SummaryPrCard(record: record)
                }
                SummaryStats(summary: summary)
            }
            .padding(.horizontal, Tokens.Space.xl)
            .padding(.vertical, Tokens.Space.xl2)
            .frame(maxWidth: Tokens.Layout.MaxWidth.reading, alignment: .leading)
            .frame(maxWidth: .infinity)
        }
        .safeAreaInset(edge: .bottom, spacing: 0) {
            Button(action: onDone) { YBButtonLabel(title: "Done") }
                .buttonStyle(YBButtonStyle(kind: .filled, minHeight: Tokens.Size.buttonSecondary))
                .accessibilityIdentifier(TestIds.shared.SUMMARY_DONE)
                .padding(.horizontal, Tokens.Space.xl)
                .padding(.vertical, Tokens.Space.md)
                .frame(maxWidth: Tokens.Layout.MaxWidth.reading)
                .frame(maxWidth: .infinity)
                .background(Color.yb.background)
        }
        .background(Color.yb.background)
        .onAppear {
            if !summary.prs.isEmpty {
                UINotificationFeedbackGenerator().notificationOccurred(.success) // the PR moment's short haptic
            }
        }
        .accessibilityIdentifier(TestIds.shared.SUMMARY_SCREEN)
    }

    /// "Mon 16 Nov", in the phone's time zone and language.
    static func day(_ epochMs: Int64) -> String {
        date(epochMs).formatted(.dateTime.weekday(.abbreviated).day().month(.abbreviated))
    }

    static func date(_ epochMs: Int64) -> Date {
        Date(timeIntervalSince1970: Double(epochMs) / msPerSecond)
    }

    private static let msPerSecond = 1000.0
}

/// M10: the on-device recap and its caption, read together by VoiceOver.
private struct SummaryAiLine: View {
    let line: String

    var body: some View {
        VStack(alignment: .leading, spacing: Tokens.Space.xxs) {
            Text(verbatim: line)
                .ybTextStyle(.bodyL)
                .foregroundStyle(Color.yb.text)
            Text(verbatim: WorkoutSummary.companion.SUMMARY_LINE_CAPTION)
                .ybTextStyle(.caption)
                .foregroundStyle(Color.yb.textTertiary)
        }
        .accessibilityElement(children: .combine)
        .accessibilityIdentifier(TestIds.shared.SUMMARY_AI_LINE)
    }
}

/// The exercises done, as filled numbered circles.
private struct SummaryCourse: View {
    let course: [CourseStep]

    var body: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: Tokens.Space.sm) {
                ForEach(course, id: \.workoutExerciseId) { step in
                    Text(verbatim: "\(step.number)")
                        .ybTextStyle(.labelM)
                        .foregroundStyle(Color.yb.background)
                        .frame(width: Tokens.Size.iconSmall * Self.scale, height: Tokens.Size.iconSmall * Self.scale)
                        .background(Color.yb.text, in: Circle())
                        .accessibilityLabel(Text("Exercise \(step.number), \(step.name)"))
                }
            }
        }
    }

    private static let scale = 1.4
}

/// "PR · Heaviest weight / 82.5 kg × 8 / Barbell row · previous best 80 kg × 8 on 2 Nov".
private struct SummaryPrCard: View {
    let record: SummaryPr

    var body: some View {
        VStack(alignment: .leading, spacing: Tokens.Space.sm) {
            HStack(spacing: Tokens.Space.sm) {
                PrMedal()
                PrBadge()
                Text(verbatim: record.label)
                    .ybTextStyle(.labelM)
                    .foregroundStyle(Color.yb.text)
            }
            Text(verbatim: record.value)
                .ybTextStyle(.numeralL)
                .foregroundStyle(Color.yb.text)
                .lineLimit(1)
                .minimumScaleFactor(Self.minimumScale)
            Text(verbatim: detail)
                .ybTextStyle(.bodyM)
                .foregroundStyle(Color.yb.textSecondary)
        }
        .padding(Tokens.Space.lg)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(PrCardBackground())
        .accessibilityElement(children: .combine)
        .accessibilityLabel(Text("Personal record. \(record.label), \(record.value). \(detail)"))
        .accessibilityIdentifier(TestIds.shared.SUMMARY_PR)
    }

    /// "Barbell row · previous best 80 kg × 8 on 2 Nov" (the date is formatted here, in the phone's locale).
    private var detail: String {
        guard let previous = record.previousBest else {
            return record.exerciseName
        }
        guard let previousAt = record.previousAtMs?.int64Value else {
            return "\(record.exerciseName) · \(previous)"
        }
        let day = SummaryContent.date(previousAt).formatted(.dateTime.day().month(.abbreviated))
        return "\(record.exerciseName) · " + String(localized: "\(previous) on \(day)")
    }

    private static let minimumScale = 0.6
}

/// Volume, time and estimated calories with the info tip.
private struct SummaryStats: View {
    let summary: WorkoutSummary
    @State private var isShowingTip = false

    var body: some View {
        LazyVGrid(
            columns: [GridItem(.flexible(), alignment: .topLeading), GridItem(.flexible(), alignment: .topLeading)],
            alignment: .leading,
            spacing: Tokens.Space.xl
        ) {
            SummaryStat(value: summary.volume.text, caption: Text("volume"))
                .accessibilityIdentifier(TestIds.shared.SUMMARY_VOLUME)
            SummaryStat(value: summary.duration.text, caption: Text("time"))
            if let calories = summary.calories {
                VStack(alignment: .leading, spacing: Tokens.Space.xxs) {
                    SummaryStat(value: calories.text, caption: Text("estimated"))
                    Button {
                        isShowingTip = true
                    } label: {
                        Label("How this is calculated", systemImage: "info.circle")
                            .labelStyle(.iconOnly)
                            .foregroundStyle(Color.yb.textSecondary)
                            .frame(width: Tokens.Size.touchMin, height: Tokens.Size.touchMin, alignment: .leading)
                            .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    .popover(isPresented: $isShowingTip) {
                        Text(verbatim: summary.caloriesTip)
                            .ybTextStyle(.bodyM)
                            .foregroundStyle(Color.yb.text)
                            .fixedSize(horizontal: false, vertical: true)
                            .frame(maxWidth: Tokens.Layout.Pane.supporting)
                            .padding(Tokens.Space.lg)
                            .presentationCompactAdaptation(.popover)
                    }
                }
                .accessibilityElement(children: .contain)
                .accessibilityIdentifier(TestIds.shared.SUMMARY_CALORIES)
            }
        }
    }
}

private struct SummaryStat: View {
    let value: String
    let caption: Text

    var body: some View {
        VStack(alignment: .leading, spacing: Tokens.Space.xxs) {
            Text(verbatim: value)
                .ybTextStyle(.numeralL)
                .foregroundStyle(Color.yb.text)
                .lineLimit(1)
                .minimumScaleFactor(Self.minimumScale)
            caption
                .ybTextStyle(.labelM)
                .foregroundStyle(Color.yb.textSecondary)
        }
        .accessibilityElement(children: .combine)
    }

    private static let minimumScale = 0.5
}

#if DEBUG
    #Preview("Summary · dark, on-device line") {
        SummaryContent(summary: WorkoutPreviewData.summary(line: "Strong pull day, and a new row record."), onDone: {})
            .preferredColorScheme(.dark)
    }

    #Preview("Summary · light, large type") {
        SummaryContent(summary: WorkoutPreviewData.summary(), onDone: {})
            .preferredColorScheme(.light)
            .environment(\.dynamicTypeSize, .accessibility3)
    }
#endif
