// The Swift glue around the shared exercise Stores: state mapping, intents forwarded, pull-to-refresh waiting for
// the Store, and the Store closed when the model goes away. (The logic itself is tested in :shared.)
import Shared
import Testing
@testable import YeahBuddy

@MainActor
struct ExerciseListModelTests {
    private let row = ExerciseCard(
        id: "row",
        name: "Barbell row",
        subtitle: "Barbell · Intermediate",
        split: "pull",
        imageUrl: nil
    )

    @Test func given_contentState_then_gridShowsTheCards() {
        let model = ExerciseListModel(store: FakeExerciseListSource(.make(
            content: ExerciseListContentContent(exercises: [row]),
            totalCount: 873
        )))

        guard case let .cards(cards) = model.grid else {
            Issue.record("expected cards, got \(model.grid)")
            return
        }
        #expect(cards.map(\.name) == ["Barbell row"])
        #expect(model.state.totalCount == 873)
    }

    @Test func given_emptyAndNoResults_then_mappedToTheirOwnCases() {
        let empty = ExerciseListModel(store: FakeExerciseListSource(.make(content: ExerciseListContentEmpty.shared)))
        let none = ExerciseListModel(store: FakeExerciseListSource(.make(content: ExerciseListContentNoResults.shared)))

        guard case .empty = empty.grid, case .noResults = none.grid else {
            Issue.record("expected empty and noResults, got \(empty.grid), \(none.grid)")
            return
        }
    }

    @Test func given_observing_when_storeEmits_then_stateFollows() async {
        let source = FakeExerciseListSource()
        let model = ExerciseListModel(store: source)
        let observing = Task { await model.observe() }

        source.emit(.make(content: ExerciseListContentContent(exercises: [row]), offline: true))
        await waitUntil { model.state.offline }

        #expect(model.state.offline)
        guard case .cards = model.grid else {
            Issue.record("expected cards")
            return
        }
        observing.cancel()
    }

    @Test func when_searchAndFiltersUsed_then_forwardedToTheStore() {
        let source = FakeExerciseListSource()
        let model = ExerciseListModel(store: source)

        model.setQuery("row")
        model.selectBodyPart("back")
        model.selectBodyPart(nil)
        model.selectEquipment("barbell")
        model.selectLevel("beginner")
        model.selectCategory("strength")
        model.clearFilters()

        #expect(source.calls == [
            "query:row", "body:back", "body:nil", "equipment:barbell", "level:beginner", "category:strength", "clear",
        ])
    }

    @Test func given_refreshRunning_when_pulled_then_returnsOnlyAfterTheStoreFinished() async {
        let source = FakeExerciseListSource()
        source.refreshRuns = true
        let model = ExerciseListModel(store: source)
        var finished = false

        let pulling = Task {
            await model.refresh()
            finished = true
        }
        await waitUntil { source.calls == ["refresh"] }
        try? await Task.sleep(for: .milliseconds(150))
        #expect(!finished)

        source.emit(.make(refreshing: false, offline: true))
        await pulling.value

        #expect(finished)
    }

    @Test func when_modelIsReleased_then_storeIsClosedOnce() async {
        let source = FakeExerciseListSource()
        var model: ExerciseListModel? = ExerciseListModel(store: source)
        #expect(model != nil)

        model = nil
        await waitUntil { source.closeCount > 0 }

        #expect(source.closeCount == 1)
    }
}

@MainActor
struct ExerciseDetailModelTests {
    @Test func when_shown_then_storeAskedForThatExercise_andContentFollows() async {
        let source = FakeExerciseDetailSource()
        let model = ExerciseDetailModel(store: source)
        let showing = Task { await model.show("row") }

        await waitUntil { source.shown == ["row"] }
        source.emit(ExerciseDetailStateContent(exercise: .preview, history: .preview))
        await waitUntil {
            if case .exercise = model.display {
                true
            } else {
                false
            }
        }

        guard case let .exercise(exercise, history) = model.display else {
            Issue.record("expected the exercise, got \(model.display)")
            return
        }
        #expect(exercise.instructions.count == 3)
        #expect(history.lastTime == "77.5 kg × 8, 8, 7") // carried to the "Last time … · Best …" line
        #expect(history.best == "80 kg × 6")
        showing.cancel()
    }

    @Test func given_hiddenByAdmin_when_storeSaysNotFound_then_notFound() async {
        let source = FakeExerciseDetailSource()
        let model = ExerciseDetailModel(store: source)
        let showing = Task { await model.show("gone") }

        await waitUntil { source.shown == ["gone"] }
        source.emit(ExerciseDetailStateNotFound.shared)
        await waitUntil {
            if case .notFound = model.display {
                true
            } else {
                false
            }
        }

        guard case .notFound = model.display else {
            Issue.record("expected notFound, got \(model.display)")
            return
        }
        showing.cancel()
    }

    @Test func when_modelIsReleased_then_storeIsClosedOnce() async {
        let source = FakeExerciseDetailSource()
        var model: ExerciseDetailModel? = ExerciseDetailModel(store: source)
        #expect(model != nil)

        model = nil
        await waitUntil { source.closeCount > 0 }

        #expect(source.closeCount == 1)
    }
}

/// What the grid says about the set filters, so a chip scrolled out of sight is still named (the Android twin is
/// ExerciseListScreenTest).
@MainActor
struct ExerciseListFilterTextTests {
    private func filters(bodyPart: String? = nil, equipment: String? = nil, level: String? = nil) -> ExerciseFilters {
        ExerciseFilters(bodyPart: bodyPart, equipment: equipment, level: level, category: nil)
    }

    @Test func given_filtersSet_then_filtersChipCountsThem() {
        let state = ExerciseListState.make(filters: filters(bodyPart: "back", level: "beginner"))

        #expect(String(localized: state.filtersChipLabel) == "Filters · 2")
        #expect(String(localized: state.filtersAccessibilityLabel) == "Filters, 2 active")
    }

    @Test func given_noFilters_then_plainFiltersChip() {
        #expect(String(localized: ExerciseListState.make().filtersChipLabel) == "Filters")
        #expect(String(localized: ExerciseListState.make().filtersAccessibilityLabel) == "Filters")
    }

    @Test func given_noResults_then_titleNamesTheQueryAndTheFilters() {
        let both = ExerciseListState.make(query: " Bent Over ", filters: filters(equipment: "body only"))
        let queryOnly = ExerciseListState.make(query: "zercher")
        let filtersOnly = ExerciseListState.make(filters: filters(bodyPart: "back", equipment: "body only"))

        #expect(String(localized: both.noResultsTitle) == "No exercises match “Bent Over” with Body only")
        #expect(String(localized: queryOnly.noResultsTitle) == "No exercises match “zercher”")
        #expect(String(localized: filtersOnly.noResultsTitle) == "No exercises with Back, Body only")
        #expect(String(localized: ExerciseListState.make().noResultsTitle) == "No exercises match")
    }
}
