// The Exercises grid (s-exercises; the sidebar column of s-ad-exercises): .searchable, body-part and equipment
// chips, a Filters sheet for level and category, 4:3 photo cards, .refreshable, an offline hint and the Empty /
// No-results states. ExerciseListView wires the model; ExerciseListContentView is plain state + closures (previews).
// Android twin: ui/exercises/ExerciseListScreen.kt.
import Shared
import SwiftUI

struct ExerciseListView: View {
    let model: ExerciseListModel
    /// The card shown in the detail column (regular width only), ringed.
    let selectedId: String?
    let onOpen: (String) -> Void

    var body: some View {
        ExerciseListContentView(
            state: model.state,
            grid: model.grid,
            selectedId: selectedId,
            actions: ExerciseListActions(
                selectBodyPart: { model.selectBodyPart($0) },
                selectEquipment: { model.selectEquipment($0) },
                selectLevel: { model.selectLevel($0) },
                selectCategory: { model.selectCategory($0) },
                clearFilters: { model.clearFilters() },
                open: onOpen
            )
        )
        .searchable(
            text: Binding(get: { model.state.query }, set: { model.setQuery($0) }),
            prompt: Text("Search \(Int(model.state.totalCount)) exercises")
        )
        .refreshable { await model.refresh() }
    }
}

/// What the grid sends up (closures, not method references: Swift 6.2.1 crashes on `model.method` references).
struct ExerciseListActions {
    var selectBodyPart: (String?) -> Void = { _ in }
    var selectEquipment: (String?) -> Void = { _ in }
    var selectLevel: (String?) -> Void = { _ in }
    var selectCategory: (String?) -> Void = { _ in }
    var clearFilters: () -> Void = {}
    var open: (String) -> Void = { _ in }
}

struct ExerciseListContentView: View {
    let state: ExerciseListState
    let grid: ExerciseGrid
    var selectedId: String?
    var actions = ExerciseListActions()
    @State private var showFilters = false

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: Tokens.Space.md) {
                FilterChipsRow(state: state, actions: actions, onOpenFilters: { showFilters = true })
                if state.offline {
                    YBBanner(text: "Offline. Showing the library saved on this phone.")
                        .accessibilityIdentifier(TestIds.shared.EXERCISES_OFFLINE)
                }
                gridArea
            }
            .padding(.horizontal, Tokens.Space.xl)
            .padding(.bottom, Tokens.Space.xl2)
        }
        .background(Color.yb.background)
        .accessibilityIdentifier(TestIds.shared.EXERCISES_SCREEN)
        .sheet(isPresented: $showFilters) {
            FilterSheet(state: state, actions: actions)
                .presentationDetents([.medium, .large])
        }
    }

    @ViewBuilder private var gridArea: some View {
        switch grid {
        case .loading:
            ProgressView()
                .tint(Color.yb.textSecondary)
                .frame(maxWidth: .infinity)
                .padding(.vertical, Tokens.Space.xl3)
        case .empty:
            EmptyMessage(title: "No exercises yet", message: "Pull down to load the library when you’re online.")
                .accessibilityIdentifier(TestIds.shared.EXERCISES_EMPTY)
        case .noResults:
            EmptyMessage(
                title: state.noResultsTitle,
                message: "Try another word or fewer filters.",
                onClearFilters: state.filters.isEmpty ? nil : actions.clearFilters
            )
            .accessibilityIdentifier(TestIds.shared.EXERCISES_NO_RESULTS)
        case let .cards(cards):
            Text("\(cards.count) exercises")
                .ybTextStyle(.caption)
                .foregroundStyle(Color.yb.textSecondary)
                .accessibilityIdentifier(TestIds.shared.EXERCISES_COUNT)
            LazyVGrid(
                columns: [GridItem(.adaptive(minimum: Self.cardMinWidth), spacing: Tokens.Space.md)],
                spacing: Tokens.Space.md
            ) {
                ForEach(cards, id: \.id) { card in
                    ExerciseCardView(card: card, selected: card.id == selectedId, onOpen: { actions.open(card.id) })
                }
            }
            .accessibilityIdentifier(TestIds.shared.EXERCISES_GRID)
        }
    }

    /// Two columns in the 360pt list column (and on an iPhone); more on wider windows.
    static let cardMinWidth = (Tokens.Layout.Pane.list - Tokens.Space.xl * 2 - Tokens.Space.md) / 2
}

/// What the grid says about the set filters (shared `activeFilters`), so a chip scrolled out of sight is still named.
extension ExerciseListState {
    /// "Filters", or "Filters · 2" with two set.
    var filtersChipLabel: LocalizedStringResource {
        activeFilters.isEmpty ? "Filters" : "Filters · \(activeFilters.count)"
    }

    var filtersAccessibilityLabel: LocalizedStringResource {
        activeFilters.isEmpty ? "Filters" : "Filters, \(activeFilters.count) active"
    }

    /// "No exercises match “Bent Over” with Body only" (or just the query, or just the filters).
    var noResultsTitle: LocalizedStringResource {
        let text = query.trimmingCharacters(in: .whitespacesAndNewlines)
        let filters = activeFilters.joined(separator: ", ")
        switch (text.isEmpty, filters.isEmpty) {
        case (false, false): return "No exercises match “\(text)” with \(filters)"
        case (false, true): return "No exercises match “\(text)”"
        case (true, false): return "No exercises with \(filters)"
        case (true, true): return "No exercises match"
        }
    }
}

/// Filters (opens the sheet; its label counts every set filter), then the quick chips in the design's order. Tapping
/// the selected chip again clears it. Chosen chips come first, so the row scrolls back to the start whenever the
/// filters change (and when it appears with some set): a chosen chip is never left scrolled out of sight.
private struct FilterChipsRow: View {
    let state: ExerciseListState
    let actions: ExerciseListActions
    let onOpenFilters: () -> Void

    var body: some View {
        ScrollViewReader { proxy in
            ScrollView(.horizontal, showsIndicators: false) {
                chips
            }
            .scrollClipDisabled()
            .accessibilityIdentifier(TestIds.shared.EXERCISES_CHIPS)
            .onChange(of: state.filters, initial: true) {
                withAnimation { proxy.scrollTo(Self.filtersId, anchor: .leading) }
            }
        }
    }

    private static let filtersId = "filters"

    private var chips: some View {
        HStack(spacing: Tokens.Space.sm) {
            YBChip(
                label: state.filtersChipLabel,
                systemImage: "slider.horizontal.3",
                selected: !state.activeFilters.isEmpty,
                action: onOpenFilters
            )
            .accessibilityLabel(Text(state.filtersAccessibilityLabel))
            .accessibilityIdentifier(TestIds.shared.EXERCISES_FILTERS)
            .id(Self.filtersId)
            // The design's order (shared CatalogText.quickChips): chosen chips first, then the other group.
            ForEach(state.quickChips, id: \.key) { chip in
                let bodyPart = chip.kind == .bodyPart
                OptionChip(
                    option: chip.option,
                    current: bodyPart ? state.filters.bodyPart : state.filters.equipment,
                    onSelect: bodyPart ? actions.selectBodyPart : actions.selectEquipment
                )
            }
        }
    }
}

private struct OptionChip: View {
    let option: FilterOption
    let current: String?
    let onSelect: (String?) -> Void

    var body: some View {
        let selected = option.value == current
        YBChip(label: LocalizedStringResource(stringLiteral: option.label), selected: selected) {
            onSelect(selected ? nil : option.value)
        }
    }
}

/// A filter chip (design `.chip`): a 48pt tap target around a smaller pill; selected = raised fill + checkmark.
struct YBChip: View {
    let label: LocalizedStringResource
    var systemImage: String?
    let selected: Bool
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            HStack(spacing: Tokens.Space.xs) {
                if let icon = selected ? "checkmark" : systemImage {
                    Image(systemName: icon).accessibilityHidden(true)
                }
                Text(label)
            }
            .ybTextStyle(.labelM)
            .foregroundStyle(Color.yb.text)
            .padding(.horizontal, Tokens.Space.md)
            .padding(.vertical, Tokens.Space.sm)
            .background(
                selected ? Color.yb.surfaceRaised : Color.clear,
                in: RoundedRectangle(cornerRadius: Tokens.Radius.sm)
            )
            .overlay {
                RoundedRectangle(cornerRadius: Tokens.Radius.sm)
                    .strokeBorder(selected ? Color.clear : Color.yb.outlineStrong, lineWidth: Tokens.Border.hairline)
            }
            .frame(minHeight: Tokens.Size.touchMin)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(selected ? .isSelected : [])
    }
}

private struct ExerciseCardView: View {
    let card: ExerciseCard
    let selected: Bool
    let onOpen: () -> Void

    var body: some View {
        Button(action: onOpen) {
            VStack(alignment: .leading, spacing: 0) {
                ExercisePhoto(url: card.imageUrl)
                    .aspectRatio(4 / 3, contentMode: .fit)
                VStack(alignment: .leading, spacing: Tokens.Space.xs) {
                    Text(verbatim: card.name)
                        .ybTextStyle(.titleM)
                        .foregroundStyle(Color.yb.text)
                        .lineLimit(2)
                        .multilineTextAlignment(.leading)
                    HStack(spacing: Tokens.Space.xs) {
                        SplitSymbol(split: card.split)
                        Text(verbatim: card.subtitle)
                            .ybTextStyle(.bodyM)
                            .foregroundStyle(Color.yb.textSecondary)
                    }
                }
                .padding(Tokens.Space.md)
                .frame(maxWidth: .infinity, alignment: .leading)
            }
            .background(Color.yb.surface)
            .clipShape(RoundedRectangle(cornerRadius: Tokens.Radius.md))
            .overlay {
                if selected {
                    RoundedRectangle(cornerRadius: Tokens.Radius.md)
                        .strokeBorder(Color.yb.text, lineWidth: Tokens.Border.strong)
                }
            }
            .contentShape(RoundedRectangle(cornerRadius: Tokens.Radius.md))
        }
        .buttonStyle(.plain)
        .accessibilityElement(children: .combine)
        .accessibilityAddTraits(selected ? [.isButton, .isSelected] : .isButton)
        .accessibilityIdentifier(TestIds.shared.EXERCISE_CARD)
    }
}

private struct EmptyMessage: View {
    let title: LocalizedStringResource
    let message: LocalizedStringResource
    var onClearFilters: (() -> Void)?

    var body: some View {
        VStack(spacing: Tokens.Space.sm) {
            Text(title).ybTextStyle(.titleM).foregroundStyle(Color.yb.text)
            Text(message).ybTextStyle(.bodyM).foregroundStyle(Color.yb.textSecondary)
            if let onClearFilters {
                Button("Clear filters", action: onClearFilters)
                    .buttonStyle(YBButtonStyle(kind: .tonal))
                    .accessibilityIdentifier(TestIds.shared.EXERCISES_CLEAR_FILTERS)
            }
        }
        .multilineTextAlignment(.center)
        .frame(maxWidth: .infinity)
        .padding(.vertical, Tokens.Space.xl3)
    }
}

/// Level and category (decision 7), as native checkmark lists. Each choice applies at once.
private struct FilterSheet: View {
    let state: ExerciseListState
    let actions: ExerciseListActions
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            List {
                section("Level", state.options.levels, current: state.filters.level, onSelect: actions.selectLevel)
                section(
                    "Category",
                    state.options.categories,
                    current: state.filters.category,
                    onSelect: actions.selectCategory
                )
            }
            .navigationTitle("Filters")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Clear filters", action: actions.clearFilters).disabled(state.filters.isEmpty)
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Done") { dismiss() }
                }
            }
        }
        .tint(Color.yb.text)
        .accessibilityIdentifier(TestIds.shared.EXERCISES_FILTER_SHEET)
    }

    private func section(
        _ title: LocalizedStringResource,
        _ options: [FilterOption],
        current: String?,
        onSelect: @escaping (String?) -> Void
    ) -> some View {
        Section {
            ForEach(options, id: \.value) { option in
                let selected = option.value == current
                Button {
                    onSelect(selected ? nil : option.value)
                } label: {
                    HStack {
                        Text(verbatim: option.label).foregroundStyle(Color.yb.text)
                        Spacer()
                        if selected {
                            Image(systemName: "checkmark").accessibilityHidden(true)
                        }
                    }
                    .frame(minHeight: Tokens.Size.touchMin)
                    .contentShape(Rectangle())
                }
                .accessibilityAddTraits(selected ? .isSelected : [])
            }
        } header: {
            Text(title)
        }
    }
}

#if DEBUG
    #Preview("Grid · dark") {
        NavigationStack {
            ExerciseListContentView(state: .previewList, grid: ExerciseGrid(ExerciseListState.previewList.content))
        }
        .preferredColorScheme(.dark)
    }

    #Preview("No results · large type") {
        NavigationStack {
            ExerciseListContentView(state: .previewList, grid: .noResults)
        }
        .environment(\.dynamicTypeSize, .accessibility3)
    }
#endif
