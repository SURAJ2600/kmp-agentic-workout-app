// The parts of the Today dashboard (s-today) below the date: the stats line, the Today card, the History block and
// the "No workouts yet" empty state (s-states). Plain views of shared state + closures, so previews need no Store.
import Shared
import SwiftUI

/// "3 of 4 sessions · 12,480 kg · ~920 kcal estimated ⓘ · 3-week streak": every part its own text with its own id
/// (E2E reads them one by one), wrapping onto more lines when the width runs out. Each "·" leads the part it
/// introduces (one item in the flow), so a wrap carries it along instead of leaving it alone at the end of a line.
struct TodayStatsLine: View {
    let stats: TodayStats
    @State private var isShowingTip = false

    var body: some View {
        FlowLayout(spacing: Tokens.Space.xs) {
            part(stats.sessions, id: TestIds.shared.TODAY_WEEK_SESSIONS)
            HStack(spacing: Tokens.Space.xs) {
                separator
                part(stats.volume, id: TestIds.shared.TODAY_WEEK_VOLUME)
            }
            if let calories = stats.calories {
                HStack(spacing: Tokens.Space.xs) {
                    separator
                    HStack(spacing: Tokens.Space.xxs) {
                        part(calories, id: TestIds.shared.TODAY_WEEK_CALORIES)
                        tipButton
                    }
                }
            }
            if let streak = stats.streak {
                HStack(spacing: Tokens.Space.xs) {
                    separator
                    part(streak, id: TestIds.shared.TODAY_WEEK_STREAK)
                }
            }
        }
    }

    private func part(_ text: String, id: String) -> some View {
        Text(verbatim: text)
            .ybTextStyle(.bodyM)
            .monospacedDigit()
            .foregroundStyle(Color.yb.text)
            .accessibilityIdentifier(id)
    }

    private var separator: some View {
        Text(verbatim: "·")
            .ybTextStyle(.bodyM)
            .foregroundStyle(Color.yb.textTertiary)
            .accessibilityHidden(true)
    }

    private var tipButton: some View {
        Button {
            isShowingTip = true
        } label: {
            Label("How this is calculated", systemImage: "info.circle")
                .labelStyle(.iconOnly)
                .foregroundStyle(Color.yb.textSecondary)
                .frame(width: Tokens.Size.touchMin, height: Tokens.Size.touchMin)
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .popover(isPresented: $isShowingTip) {
            Text(verbatim: stats.caloriesTip)
                .ybTextStyle(.bodyM)
                .foregroundStyle(Color.yb.text)
                .fixedSize(horizontal: false, vertical: true)
                .frame(maxWidth: Tokens.Layout.Pane.supporting)
                .padding(Tokens.Space.lg)
                .presentationCompactAdaptation(.popover)
        }
    }
}

/// The Today card: the suggested split's roundel and band, "Pull day", when it was last trained, and the one orange
/// button on the screen, "Start workout".
struct TodayCard: View {
    let plan: TodayPlan
    let onStart: () -> Void

    var body: some View {
        let hue = SplitArt.color(plan.split) ?? Color.yb.outlineStrong
        VStack(alignment: .leading, spacing: 0) {
            Rectangle()
                .fill(hue)
                .frame(height: Tokens.Border.splitBand)
                .accessibilityHidden(true)
            VStack(alignment: .leading, spacing: Tokens.Space.lg) {
                HStack(spacing: Tokens.Space.md) {
                    SplitRoundel(split: plan.split, size: Tokens.Size.buttonPrimary)
                    VStack(alignment: .leading, spacing: Tokens.Space.xxs) {
                        Text(verbatim: plan.title)
                            .ybTextStyle(.titleL)
                            .foregroundStyle(Color.yb.text)
                            .accessibilityAddTraits(.isHeader)
                        Text(verbatim: TodayStats.subtitle(plan))
                            .ybTextStyle(.bodyM)
                            .foregroundStyle(Color.yb.textSecondary)
                    }
                }
                Button(action: onStart) {
                    YBButtonLabel(title: "Start workout", systemImage: "play.fill")
                }
                .buttonStyle(YBButtonStyle(kind: .accent))
                .accessibilityIdentifier(TestIds.shared.TODAY_CARD_START)
            }
            .padding(Tokens.Space.lg)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(Color.yb.surface)
        .clipShape(RoundedRectangle(cornerRadius: Tokens.Radius.md))
    }
}

/// A section title with an optional quiet action or note on the right ("History … See all").
struct TodaySectionHeader<Trailing: View>: View {
    let title: LocalizedStringResource
    @ViewBuilder var trailing: Trailing

    var body: some View {
        HStack(alignment: .firstTextBaseline) {
            Text(title)
                .ybTextStyle(.titleM)
                .foregroundStyle(Color.yb.text)
                .accessibilityAddTraits(.isHeader)
            Spacer()
            trailing
                .ybTextStyle(.bodyM)
                .foregroundStyle(Color.yb.textSecondary)
        }
    }
}

/// The newest 3 workouts and "See all".
struct TodayHistory: View {
    let recent: [HistoryEntry]
    let onOpen: (String) -> Void
    let onSeeAll: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: Tokens.Space.sm) {
            TodaySectionHeader(title: "History") {
                Button("See all", action: onSeeAll)
                    .buttonStyle(.plain)
                    .frame(minHeight: Tokens.Size.touchMin)
                    .contentShape(Rectangle())
                    .accessibilityIdentifier(TestIds.shared.TODAY_SEE_ALL)
            }
            ForEach(recent, id: \.workoutId) { entry in
                HistoryRowView(entry: entry, testId: TestIds.shared.TODAY_HISTORY_ROW) { onOpen(entry.workoutId) }
            }
        }
    }
}

/// s-states "Empty history": no finished workout on this phone yet.
struct EmptyHistoryView: View {
    let onBrowsePrograms: () -> Void

    var body: some View {
        VStack(spacing: Tokens.Space.lg) {
            HStack(spacing: Tokens.Space.sm) {
                ForEach(["push", "pull", "legs"], id: \.self) { split in
                    SplitRoundel(split: split, size: Tokens.Space.xl3)
                }
            }
            VStack(spacing: Tokens.Space.xs) {
                Text("No workouts yet")
                    .ybTextStyle(.titleM)
                    .foregroundStyle(Color.yb.text)
                    .accessibilityAddTraits(.isHeader)
                Text("Your sessions show up here. Start today’s plan or pick a program.")
                    .ybTextStyle(.bodyM)
                    .foregroundStyle(Color.yb.textSecondary)
                    .multilineTextAlignment(.center)
                    .fixedSize(horizontal: false, vertical: true)
            }
            Button(action: onBrowsePrograms) {
                YBButtonLabel(title: "Browse programs")
            }
            .buttonStyle(YBButtonStyle(kind: .tonal, minHeight: Tokens.Size.buttonSecondary))
            .fixedSize()
        }
        .frame(maxWidth: .infinity)
        .padding(.vertical, Tokens.Space.xl2)
    }
}

/// Lays children out left to right, wrapping onto a new line when the next one doesn't fit (the stats line at large
/// Dynamic Type sizes). Rows are aligned on their centres.
struct FlowLayout: Layout {
    var spacing: CGFloat

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache _: inout ()) -> CGSize {
        let rows = rows(width: proposal.width ?? .infinity, subviews: subviews)
        let height = rows.map(\.height).reduce(0, +) + spacing * CGFloat(max(rows.count - 1, 0))
        return CGSize(width: rows.map(\.width).max() ?? 0, height: height)
    }

    func placeSubviews(in bounds: CGRect, proposal _: ProposedViewSize, subviews: Subviews, cache _: inout ()) {
        var top = bounds.minY
        for row in rows(width: bounds.width, subviews: subviews) {
            var left = bounds.minX
            for index in row.indices {
                let size = subviews[index].sizeThatFits(.unspecified)
                subviews[index].place(
                    at: CGPoint(x: left, y: top + row.height / 2),
                    anchor: .leading,
                    proposal: ProposedViewSize(size)
                )
                left += size.width + spacing
            }
            top += row.height + spacing
        }
    }

    private struct Row {
        var indices: [Int] = []
        var width: CGFloat = 0
        var height: CGFloat = 0
    }

    private func rows(width: CGFloat, subviews: Subviews) -> [Row] {
        var rows: [Row] = []
        var current = Row()
        for index in subviews.indices {
            let size = subviews[index].sizeThatFits(.unspecified)
            let needed = current.indices.isEmpty ? size.width : current.width + spacing + size.width
            if needed > width, !current.indices.isEmpty {
                rows.append(current)
                current = Row()
            }
            current.width = current.indices.isEmpty ? size.width : current.width + spacing + size.width
            current.height = max(current.height, size.height)
            current.indices.append(index)
        }
        if !current.indices.isEmpty {
            rows.append(current)
        }
        return rows
    }
}
