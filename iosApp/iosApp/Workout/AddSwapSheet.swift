// Add or swap an exercise (s-swap): one sheet, two jobs, switched by a segmented control. The list is the exercise
// library's own search (a fresh ExerciseListStore, closed with the sheet). Swap keeps the sets already logged under
// the old exercise. Not in M05: "Rex picks", the mic and the coach (M10/M11), and the same-muscles filter (the shared
// state doesn't say the current exercise's muscles yet). Android twin: ui/workout/AddSwapSheet.kt.
import Shared
import SwiftUI

enum AddSwapMode: Identifiable, Hashable {
    case add
    case swap(workoutExerciseId: String, name: String)

    var id: Self {
        self
    }
}

struct AddSwapSheet: View {
    let initialMode: AddSwapMode
    let makeSearch: (@MainActor () -> ExerciseListModel)?
    let onAdd: (String) -> Void
    let onSwap: (_ workoutExerciseId: String, _ exerciseId: String) -> Void
    @State private var search: ExerciseListModel?
    @State private var mode: AddSwapMode?
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        let mode = mode ?? initialMode
        NavigationStack {
            VStack(alignment: .leading, spacing: Tokens.Space.md) {
                if case let .swap(workoutExerciseId, name) = initialMode {
                    Picker("Mode", selection: Binding(get: { mode }, set: { self.mode = $0 })) {
                        Text("Swap").tag(AddSwapMode.swap(workoutExerciseId: workoutExerciseId, name: name))
                        Text("Add exercise").tag(AddSwapMode.add)
                    }
                    .pickerStyle(.segmented)
                    .padding(.horizontal, Tokens.Space.xl)
                }
                if let search {
                    AddSwapResults(search: search, mode: mode, onPick: { pick($0, mode: mode) })
                } else {
                    Text("Exercise search isn’t available here.")
                        .ybTextStyle(.bodyM)
                        .foregroundStyle(Color.yb.textSecondary)
                        .padding(Tokens.Space.xl)
                }
            }
            .padding(.top, Tokens.Space.sm)
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
            .background(Color.yb.surfaceRaised)
            .navigationTitle(title(mode))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Cancel") { dismiss() }
                }
            }
        }
        .tint(Color.yb.text)
        .presentationDetents([.large])
        .accessibilityIdentifier(TestIds.shared.ADD_SWAP_SHEET)
        .onAppear {
            if search == nil {
                search = makeSearch?()
            }
        }
    }

    private func title(_ mode: AddSwapMode) -> Text {
        switch mode {
        case .add: Text("Add exercise")
        case let .swap(_, name): Text("Swap \(name.lowercased())")
        }
    }

    private func pick(_ exerciseId: String, mode: AddSwapMode) {
        switch mode {
        case .add: onAdd(exerciseId)
        case let .swap(workoutExerciseId, _): onSwap(workoutExerciseId, exerciseId)
        }
        dismiss()
    }
}

/// The searchable list of exercises (name + "Barbell · Intermediate").
private struct AddSwapResults: View {
    let search: ExerciseListModel
    let mode: AddSwapMode
    let onPick: (String) -> Void

    var body: some View {
        List {
            switch search.grid {
            case .loading:
                ProgressView().frame(maxWidth: .infinity)
            case .empty, .noResults:
                Text("No exercises match")
                    .ybTextStyle(.bodyM)
                    .foregroundStyle(Color.yb.textSecondary)
            case let .cards(cards):
                Section {
                    ForEach(cards, id: \.id) { card in
                        row(card)
                    }
                } footer: {
                    if case let .swap(_, name) = mode {
                        Text("Your sets so far stay logged under \(name.lowercased()).")
                    }
                }
            }
        }
        .listStyle(.insetGrouped)
        .scrollContentBackground(.hidden)
        .searchable(
            text: Binding(get: { search.state.query }, set: { search.setQuery($0) }),
            placement: .navigationBarDrawer(displayMode: .always),
            prompt: Text("Search all \(Int(search.state.totalCount))")
        )
        .task { await search.observe() }
    }

    private func row(_ card: ExerciseCard) -> some View {
        Button {
            onPick(card.id)
        } label: {
            HStack(spacing: Tokens.Space.md) {
                VStack(alignment: .leading, spacing: Tokens.Space.xxs) {
                    Text(verbatim: card.name)
                        .ybTextStyle(.titleM)
                        .foregroundStyle(Color.yb.text)
                    Text(verbatim: card.subtitle)
                        .ybTextStyle(.caption)
                        .foregroundStyle(Color.yb.textSecondary)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                Image(systemName: mode == .add ? "plus" : "arrow.left.arrow.right")
                    .foregroundStyle(Color.yb.textSecondary)
                    .accessibilityHidden(true)
            }
            .frame(minHeight: Tokens.Size.touchMin)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .listRowBackground(Color.yb.surface)
        .accessibilityHint(mode == .add ? Text("Adds it to the workout") : Text("Swaps to this exercise"))
    }
}
