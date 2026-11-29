// The Swift glue around the shared WorkoutSummaryStore: asks for the finished workout, follows its state, closes the
// Store with the model. The summary's numbers and PR maths are tested in :shared.
import Shared
import Testing
@testable import YeahBuddy

@MainActor
struct WorkoutSummaryModelTests {
    @Test func when_shown_then_storeAskedForThatWorkout_andSummaryFollows() async {
        let source = FakeWorkoutSummarySource()
        let model = WorkoutSummaryModel(store: source)
        let showing = Task { await model.show("w-1") }

        await waitUntil { source.shown == ["w-1"] }
        source.emit(WorkoutSummaryStateContent(summary: WorkoutPreviewData.summary()))
        await waitUntil {
            if case .summary = model.display {
                true
            } else {
                false
            }
        }

        guard case let .summary(summary) = model.display else {
            Issue.record("expected the summary, got \(model.display)")
            return
        }
        #expect(summary.volume.text == "9,840 kg")
        #expect(summary.calories?.text == "~310 kcal")
        #expect(summary.caloriesTip.hasPrefix("Based on 70 kg")) // no body weight: the assumed-weight tip
        #expect(summary.prs.first?.previousBest == "previous best 80 kg × 8")
        showing.cancel()
    }

    @Test func given_workoutNotOnThisPhone_then_notFound() async {
        let source = FakeWorkoutSummarySource()
        let model = WorkoutSummaryModel(store: source)
        let showing = Task { await model.show("gone") }

        await waitUntil { source.shown == ["gone"] }
        source.emit(WorkoutSummaryStateNotFound.shared)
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

    @Test func given_modelReleased_then_storeClosed() {
        let source = FakeWorkoutSummarySource()
        var model: WorkoutSummaryModel? = WorkoutSummaryModel(store: source)
        _ = model
        model = nil

        #expect(source.closeCount == 1)
    }
}
