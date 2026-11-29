// Workouts → Programs (s-programs): programs grouped by split, each group led by its pictogram and muscles, each
// program a split-band card ("Gym · 6 ex · 55 min"). No programs are bundled yet (the owner writes them in admin), so the
// empty state is the normal first sight: it points at + and "Add to workout" instead.
// Android twin: ui/workout/ProgramListScreen.kt.
import Shared
import SwiftUI

struct ProgramListView: View {
    let model: ProgramListModel
    let selectedId: String?
    let onOpen: (String) -> Void
    var onStartEmpty: (() -> Void)?

    var body: some View {
        ProgramListContentView(
            content: model.content,
            selectedId: selectedId,
            onOpen: onOpen,
            onStartEmpty: onStartEmpty
        )
    }
}

struct ProgramListContentView: View {
    let content: ProgramListContent
    var selectedId: String?
    var onOpen: (String) -> Void = { _ in }
    var onStartEmpty: (() -> Void)?

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: Tokens.Space.xl2) {
                switch content {
                case .loading:
                    ProgressView()
                        .tint(Color.yb.textSecondary)
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, Tokens.Space.xl3)
                case .empty:
                    EmptyPrograms(onStartEmpty: onStartEmpty)
                case let .groups(groups):
                    ForEach(groups, id: \.split) { group in
                        ProgramGroupView(group: group, selectedId: selectedId, onOpen: onOpen)
                    }
                }
            }
            .padding(.horizontal, Tokens.Space.xl)
            .padding(.vertical, Tokens.Space.lg)
        }
        .background(Color.yb.background)
        .accessibilityIdentifier(TestIds.shared.PROGRAMS_LIST)
    }
}

private struct EmptyPrograms: View {
    let onStartEmpty: (() -> Void)?

    var body: some View {
        VStack(spacing: Tokens.Space.md) {
            Image(systemName: "list.bullet.rectangle")
                .font(.largeTitle)
                .foregroundStyle(Color.yb.textTertiary)
                .accessibilityHidden(true)
            Text("No programs yet")
                .ybTextStyle(.titleM)
                .foregroundStyle(Color.yb.text)
            Text("Programs will show up here. Until then, start an empty workout or add exercises from the library.")
                .ybTextStyle(.bodyM)
                .foregroundStyle(Color.yb.textSecondary)
            if let onStartEmpty {
                Button(action: onStartEmpty) {
                    YBButtonLabel(title: "Start empty workout", systemImage: "plus")
                }
                .buttonStyle(YBButtonStyle(kind: .tonal))
                .padding(.top, Tokens.Space.sm)
            }
        }
        .multilineTextAlignment(.center)
        .frame(maxWidth: .infinity)
        .padding(.vertical, Tokens.Space.xl3)
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(TestIds.shared.PROGRAMS_EMPTY)
    }
}

private struct ProgramGroupView: View {
    let group: ProgramGroup
    let selectedId: String?
    let onOpen: (String) -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: Tokens.Space.md) {
            HStack(spacing: Tokens.Space.md) {
                SplitRoundel(split: group.split, size: Tokens.Size.pictogram * Self.roundelScale)
                VStack(alignment: .leading, spacing: 0) {
                    Text(verbatim: group.label)
                        .ybTextStyle(.titleM)
                        .foregroundStyle(Color.yb.text)
                    if let muscles = group.muscles {
                        Text(verbatim: muscles)
                            .ybTextStyle(.caption)
                            .foregroundStyle(Color.yb.textSecondary)
                    }
                }
            }
            .accessibilityElement(children: .combine)
            .accessibilityAddTraits(.isHeader)
            LazyVGrid(
                columns: [GridItem(.adaptive(minimum: Self.cardMinWidth), spacing: Tokens.Space.sm)],
                alignment: .leading,
                spacing: Tokens.Space.sm
            ) {
                ForEach(group.programs, id: \.id) { card in
                    ProgramCardView(
                        card: card,
                        split: group.split,
                        selected: card.id == selectedId,
                        onOpen: { onOpen(card.id) }
                    )
                }
            }
        }
    }

    private static let roundelScale = 0.8
    private static let cardMinWidth: CGFloat = 96
}

private struct ProgramCardView: View {
    let card: ProgramCard
    let split: String
    let selected: Bool
    let onOpen: () -> Void

    var body: some View {
        Button(action: onOpen) {
            VStack(alignment: .leading, spacing: 0) {
                Rectangle()
                    .fill(SplitArt.color(split) ?? Color.yb.outlineStrong)
                    .frame(height: Tokens.Border.splitBand)
                VStack(alignment: .leading, spacing: Tokens.Space.xxs) {
                    Text(verbatim: card.locationLabel)
                        .ybTextStyle(.labelL)
                        .foregroundStyle(Color.yb.text)
                    Text(verbatim: card.summary)
                        .ybTextStyle(.caption)
                        .foregroundStyle(Color.yb.textTertiary)
                }
                .padding(.horizontal, Tokens.Space.md)
                .padding(.vertical, Tokens.Space.md)
                .frame(maxWidth: .infinity, minHeight: Tokens.Size.touchMin, alignment: .leading)
            }
            .background(selected ? Color.yb.surfaceRaised : Color.yb.surface)
            .clipShape(RoundedRectangle(cornerRadius: Tokens.Radius.md))
            .contentShape(RoundedRectangle(cornerRadius: Tokens.Radius.md))
        }
        .buttonStyle(.plain)
        .accessibilityElement(children: .combine)
        .accessibilityLabel(Text(verbatim: "\(card.name), \(card.locationLabel), \(card.summary)"))
        .accessibilityAddTraits(selected ? [.isButton, .isSelected] : .isButton)
        .accessibilityIdentifier(TestIds.shared.PROGRAM_CARD)
    }
}

/// The split's athlete pictogram in a tinted circle (the design's roundel).
struct SplitRoundel: View {
    let split: String
    let size: CGFloat

    var body: some View {
        let hue = SplitArt.color(split) ?? Color.yb.textSecondary
        Image(systemName: SplitArt.symbol(split) ?? "figure.mixed.cardio")
            .font(.system(size: size * Self.symbolScale))
            .foregroundStyle(hue)
            .frame(width: size, height: size)
            .background(hue.opacity(Tokens.Color.Split.tintAlpha), in: Circle())
            .accessibilityHidden(true)
    }

    private static let symbolScale = 0.5
}

#if DEBUG
    #Preview("Programs · empty") {
        NavigationStack {
            ProgramListContentView(content: .empty, onStartEmpty: {})
        }
    }

    #Preview("Programs · groups") {
        NavigationStack {
            ProgramListContentView(content: .groups(WorkoutPreviewData.programGroups()))
        }
        .preferredColorScheme(.dark)
    }
#endif
