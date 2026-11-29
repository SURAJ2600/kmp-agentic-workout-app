// Muscle balance detail (s-muscle-map): "7 days | 30 days", the front and back figures shaded in each muscle group's
// split hue (darker = more working sets), the "Fewer sets … More" legend, and the 8 groups as rows with a meter and
// the set count — the same numbers as text (the screen-reader version; hue never carries the meaning alone). The
// companion's line waits for M10. Android twin: ui/history/MuscleMapScreen.kt.
import Shared
import SwiftUI

struct MuscleMapView: View {
    let model: MuscleMapModel

    var body: some View {
        @Bindable var model = model
        MuscleMapContent(state: model.state, period: $model.period)
            .task { await model.observe() }
    }
}

struct MuscleMapContent: View {
    let state: MuscleMapState
    @Binding var period: MuscleMapPeriod

    var body: some View {
        ScrollView {
            VStack(spacing: Tokens.Space.lg) {
                Picker("Period", selection: $period) {
                    Text("7 days").tag(MuscleMapPeriod.week)
                    Text("30 days").tag(MuscleMapPeriod.month)
                }
                .pickerStyle(.segmented)
                .accessibilityIdentifier(TestIds.shared.MUSCLE_MAP_PERIOD)
                HStack(spacing: Tokens.Space.xl2) {
                    figure(.front, regions: state.front, caption: "Front")
                    figure(.back, regions: state.back, caption: "Back")
                }
                legend
                VStack(spacing: Tokens.Space.xs) {
                    ForEach(state.groups, id: \.group) { group in
                        GroupRow(group: group)
                    }
                }
            }
            .padding(.horizontal, Tokens.Space.xl)
            .padding(.vertical, Tokens.Space.lg)
            .frame(maxWidth: Tokens.Layout.MaxWidth.reading)
            .frame(maxWidth: .infinity)
        }
        .background(Color.yb.background)
        .navigationTitle("Muscle balance")
        .navigationBarTitleDisplayMode(.inline)
    }

    /// One figure as in s-muscle-map: R / L under the feet (the front is mirrored: the user's right on the screen's
    /// left), and its caption underneath.
    private func figure(_ view: BodyView, regions: [ShadedRegion], caption: String) -> some View {
        VStack(spacing: Tokens.Space.xs) {
            MuscleFigureView(view: view, regions: regions)
                .overlay(alignment: .bottom) {
                    HStack {
                        Text(verbatim: view == .front ? "R" : "L")
                        Spacer()
                        Text(verbatim: view == .front ? "L" : "R")
                    }
                    .padding(.horizontal, Tokens.Space.md)
                    .ybTextStyle(.caption)
                    .foregroundStyle(Color.yb.textTertiary)
                    .accessibilityHidden(true)
                }
            Text(caption)
                .ybTextStyle(.caption)
                .foregroundStyle(Color.yb.textTertiary)
                .accessibilityHidden(true) // the figure is a picture; the list below carries the numbers
        }
    }

    private var legend: some View {
        HStack(spacing: Tokens.Space.sm) {
            Text("Fewer sets")
            LinearGradient(
                colors: [Color.yb.surfaceRaised, Color.yb.textSecondary],
                startPoint: .leading,
                endPoint: .trailing
            )
            .frame(width: Self.legendWidth, height: Tokens.Space.sm)
            .clipShape(RoundedRectangle(cornerRadius: Tokens.Radius.xs))
            Text("More")
        }
        .ybTextStyle(.caption)
        .foregroundStyle(Color.yb.textSecondary)
        .accessibilityHidden(true)
    }

    private static let legendWidth: CGFloat = 96
}

/// "Chest ▮▮▮▮▯ 12": the group's pictogram, name, a meter (sets against the busiest group) and the count.
private struct GroupRow: View {
    let group: MuscleGroupSets

    var body: some View {
        let hue = MuscleFigureView.hue(group.row) ?? Color.yb.textSecondary
        HStack(spacing: Tokens.Space.md) {
            SplitSymbol(split: group.row.split)
                .frame(width: Tokens.Size.iconSmall)
            Text(verbatim: group.label)
                .ybTextStyle(.bodyM)
                .foregroundStyle(Color.yb.text)
                .frame(maxWidth: .infinity, alignment: .leading)
            Capsule()
                .fill(Color.yb.outline)
                .frame(width: Self.meterWidth, height: Tokens.Space.sm)
                .overlay(alignment: .leading) {
                    Capsule()
                        .fill(hue)
                        .frame(width: Self.meterWidth * CGFloat(group.fraction))
                }
                .accessibilityHidden(true)
            Text(verbatim: "\(group.sets)")
                .ybTextStyle(.titleM)
                .monospacedDigit()
                .foregroundStyle(Color.yb.text)
                .frame(minWidth: Tokens.Size.icon, alignment: .trailing)
        }
        .frame(minHeight: Tokens.Size.touchMin)
        .padding(.horizontal, Tokens.Space.md)
        .background(Color.yb.surface, in: RoundedRectangle(cornerRadius: Tokens.Radius.sm))
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(Text(verbatim: group.label))
        .accessibilityValue(Text("\(Int(group.sets)) sets"))
    }

    private static let meterWidth: CGFloat = 90
}

#if DEBUG
    #Preview("Muscle map · dark") {
        NavigationStack {
            MuscleMapContent(state: HistoryPreviewData.muscleMap(), period: .constant(.week))
        }
        .preferredColorScheme(.dark)
    }
#endif
