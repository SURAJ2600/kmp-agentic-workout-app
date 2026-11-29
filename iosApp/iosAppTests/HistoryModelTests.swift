// The Swift glue around the M07 history Stores: which intents the models send (repeat, delete → confirm / cancel,
// load more, period), how they follow the Store's state (empty list, Closed after a delete) and that each Store is
// closed with its model. The history maths (volumes, splits, PR replay) is tested in :shared.
import Shared
import Testing
@testable import YeahBuddy

@MainActor
struct HistoryDetailModelTests {
    private func content(confirming: Bool = false) -> HistoryDetailState {
        HistoryDetailStateContent(detail: HistoryPreviewData.detail(), confirmingDelete: confirming)
    }

    @Test func when_shown_then_storeAskedForThatWorkout_andDetailFollows() async {
        let source = FakeHistoryDetailSource()
        let model = HistoryDetailModel(store: source)
        let showing = Task { await model.show("w-10") }

        await waitUntil { source.shown == ["w-10"] }
        source.emit(content())
        await waitUntil {
            if case .content = model.display {
                true
            } else {
                false
            }
        }

        guard case let .content(detail) = model.display else {
            Issue.record("expected the detail, got \(model.display)")
            return
        }
        #expect(detail.title == "Push day")
        #expect(detail.exercises.first?.sets[1].isPr == true)
        #expect(!model.isConfirmingDelete)
        showing.cancel()
    }

    @Test func caloriesLine_isValueUnitEstimated() {
        #expect(HistoryDetailContent.caloriesText(StatValue(value: "~410", label: "kcal")) == "~410 kcal estimated")
    }

    @Test func when_repeatTapped_then_storeRepeatsThatWorkout() {
        let source = FakeHistoryDetailSource()
        let model = HistoryDetailModel(store: source)

        model.repeatWorkout()

        #expect(source.repeatCount == 1)
        #expect(source.askDeleteCount == 0)
    }

    @Test func when_deleteTapped_then_storeAsksFirst_andNothingIsDeletedYet() async {
        let source = FakeHistoryDetailSource()
        let model = HistoryDetailModel(store: source)
        let showing = Task { await model.show("w-10") }
        await waitUntil { source.shown == ["w-10"] }

        model.askDelete()
        source.emit(content(confirming: true)) // the Store's answer: show "Delete this workout?"
        await waitUntil { model.isConfirmingDelete }

        #expect(source.askDeleteCount == 1)
        #expect(model.isConfirmingDelete)
        #expect(source.confirmDeleteCount == 0)
        showing.cancel()
    }

    @Test func given_confirming_when_deleteConfirmed_then_storeDeletes_andScreenCloses() async {
        let source = FakeHistoryDetailSource()
        let model = HistoryDetailModel(store: source)
        let showing = Task { await model.show("w-10") }
        await waitUntil { source.shown == ["w-10"] }
        source.emit(content(confirming: true))
        await waitUntil { model.isConfirmingDelete }

        model.confirmDelete()
        source.emit(HistoryDetailStateClosed.shared) // the live read lost the workout
        await waitUntil {
            if case .closed = model.display {
                true
            } else {
                false
            }
        }

        #expect(source.confirmDeleteCount == 1)
        #expect(source.cancelDeleteCount == 0)
        guard case .closed = model.display else {
            Issue.record("expected closed, got \(model.display)")
            return
        }
        showing.cancel()
    }

    @Test func given_confirming_when_cancelled_then_storeCancels_andNothingIsDeleted() async {
        let source = FakeHistoryDetailSource()
        let model = HistoryDetailModel(store: source)
        let showing = Task { await model.show("w-10") }
        await waitUntil { source.shown == ["w-10"] }
        source.emit(content(confirming: true))
        await waitUntil { model.isConfirmingDelete }

        model.cancelDelete()

        #expect(source.cancelDeleteCount == 1)
        #expect(source.confirmDeleteCount == 0)
        showing.cancel()
    }

    @Test func given_confirming_when_alertDismissed_then_storeCancels() async {
        // The alert's binding is set to false when it goes away (e.g. tapping outside on iPad).
        let source = FakeHistoryDetailSource()
        let model = HistoryDetailModel(store: source)
        let showing = Task { await model.show("w-10") }
        await waitUntil { source.shown == ["w-10"] }
        source.emit(content(confirming: true))
        await waitUntil { model.isConfirmingDelete }

        model.isConfirmingDelete = false

        #expect(source.cancelDeleteCount == 1)
        #expect(source.confirmDeleteCount == 0)
        showing.cancel()
    }

    @Test func given_notConfirming_when_bindingSetFalse_then_nothingIsSent() {
        let source = FakeHistoryDetailSource()
        let model = HistoryDetailModel(store: source)

        model.isConfirmingDelete = false

        #expect(source.cancelDeleteCount == 0)
    }

    @Test func given_modelReleased_then_storeClosedOnce() async {
        let source = FakeHistoryDetailSource()
        var model: HistoryDetailModel? = HistoryDetailModel(store: source)
        #expect(model != nil)

        model = nil
        await waitUntil { source.closeCount > 0 }

        #expect(source.closeCount == 1)
    }
}

@MainActor
struct HistoryListModelTests {
    @Test func given_noFinishedWorkouts_then_listIsEmpty() async {
        let source = FakeHistoryListSource()
        let model = HistoryListModel(store: source)
        let observing = Task { await model.observe() }

        source.emit(HistoryState(loading: false, months: [], canLoadMore: false, isEmpty: true))
        await waitUntil { !model.state.loading }

        #expect(model.state.isEmpty)
        #expect(model.state.months.isEmpty)
        observing.cancel()
    }

    @Test func given_workouts_then_monthsFollowTheStore() async {
        let source = FakeHistoryListSource()
        let model = HistoryListModel(store: source)
        let observing = Task { await model.observe() }

        source.emit(HistoryPreviewData.list())
        await waitUntil { !model.state.loading }

        #expect(!model.state.isEmpty)
        #expect(model.state.months.map(\.month) == [11, 10])
        #expect(model.state.months.first?.entries.first?.title == "Push day")
        observing.cancel()
    }

    @Test func when_listReachesItsEnd_then_storeLoadsMore() {
        let source = FakeHistoryListSource()
        let model = HistoryListModel(store: source)

        model.loadMore()

        #expect(source.loadMoreCount == 1)
    }

    @Test func given_modelReleased_then_storeClosedOnce() async {
        let source = FakeHistoryListSource()
        var model: HistoryListModel? = HistoryListModel(store: source)
        #expect(model != nil)

        model = nil
        await waitUntil { source.closeCount > 0 }

        #expect(source.closeCount == 1)
    }

    @Test func monthHeader_isTheMonthAndYear() {
        #expect(CalendarDays.month(year: 2026, month: 11) == "November 2026")
    }
}

@MainActor
struct MuscleMapModelTests {
    @Test func when_periodPicked_then_storeSwitches_andStateFollows() async {
        let source = FakeMuscleMapSource()
        let model = MuscleMapModel(store: source)
        let observing = Task { await model.observe() }
        #expect(model.period == .week)

        model.period = .month
        source.emit(HistoryPreviewData.muscleMap(period: .month))
        await waitUntil { model.period == .month }

        #expect(source.selected == [.month])
        #expect(model.state.groups.count == 8)
        observing.cancel()
    }

    @Test func given_modelReleased_then_storeClosedOnce() async {
        let source = FakeMuscleMapSource()
        var model: MuscleMapModel? = MuscleMapModel(store: source)
        #expect(model != nil)

        model = nil
        await waitUntil { source.closeCount > 0 }

        #expect(source.closeCount == 1)
    }
}
