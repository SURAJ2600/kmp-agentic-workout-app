// Today's "Muscle balance · 7 days" block (s-today): the small front figure shaded per muscle, and beside it the 4
// rows (Chest, shoulders / Back, biceps / Core / Legs) with their working sets, most first — the same numbers as text.
// The figure and every row open the muscle map (s-muscle-map). Android twin: ui/today/MuscleBalanceCard.kt.
import Shared
import SwiftUI

struct MuscleBalanceView: View {
    let rows: [BalanceRowSets]
    let figure: [ShadedRegion]
    let onOpen: () -> Void

    var body: some View {
        HStack(alignment: .top, spacing: Tokens.Space.lg) {
            Button(action: onOpen) {
                MuscleFigureView(view: .front, regions: figure, scale: Self.figureScale)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityLabel(Text("Muscle map"))
            .accessibilityIdentifier(TestIds.shared.MUSCLE_MAP_OPEN)
            VStack(alignment: .leading, spacing: Tokens.Space.xs) {
                ForEach(rows, id: \.row) { row in
                    BalanceRowView(row: row, onOpen: onOpen)
                }
                Text("Sets per muscle group")
                    .ybTextStyle(.caption)
                    .foregroundStyle(Color.yb.textTertiary)
            }
        }
    }

    private static let figureScale: CGFloat = 0.6
}

private struct BalanceRowView: View {
    let row: BalanceRowSets
    let onOpen: () -> Void

    var body: some View {
        Button(action: onOpen) {
            HStack(spacing: Tokens.Space.sm) {
                Image(systemName: SplitArt.symbol(row.row.split) ?? "figure.mixed.cardio")
                    .foregroundStyle(MuscleFigureView.hue(row.row) ?? Color.yb.textSecondary)
                    .frame(width: Tokens.Size.iconSmall)
                    .accessibilityHidden(true)
                Text(verbatim: row.label)
                    .ybTextStyle(.bodyM)
                    .foregroundStyle(Color.yb.textSecondary)
                    .frame(maxWidth: .infinity, alignment: .leading)
                Text(verbatim: "\(row.sets)")
                    .ybTextStyle(.titleM)
                    .monospacedDigit()
                    .foregroundStyle(Color.yb.text)
            }
            .frame(minHeight: Tokens.Size.touchMin)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(Text(verbatim: row.label))
        .accessibilityValue(Text("\(Int(row.sets)) sets"))
        .accessibilityIdentifier(TestIds.shared.todayMuscleRow(row: row.row))
    }
}
