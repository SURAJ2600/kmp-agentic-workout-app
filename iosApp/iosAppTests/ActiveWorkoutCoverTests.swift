// What the workout's one full-screen cover shows after the session: Finish → summary → (first workout only) the
// notification prompt, the finish sheet's Keep going, the PR medal, and the in-app "rest done" signal (a rest that
// ran out, not one that was skipped or ended while the app was in the background).
import Foundation
import Shared
import Testing
@testable import YeahBuddy

@MainActor
struct ActiveWorkoutCoverTests {
    private func active(_ session: ActiveSession = WorkoutPreviewData.session()) -> ActiveWorkoutState {
        ActiveWorkoutStateActive(session: session)
    }

    @Test func given_finishTapped_when_stateEndsBeforeFinishedEvent_then_coverStaysAndBecomesTheSummary() async {
        let source = FakeActiveWorkoutSource(active())
        let model = ActiveWorkoutModel(store: source)
        model.openSession()
        let states = Task { await model.observeState() }
        let events = Task { await model.observeEvents() }

        model.finishClicked()
        source.emit(ActiveWorkoutStateNone.shared) // the Store writes "no workout" first…
        await waitUntil { model.session == nil }

        #expect(model.cover == .session) // …the cover doesn't close in between

        source.send(ActiveWorkoutEventFinished(workoutId: "w-1", showNotificationPrompt: false))
        await waitUntil { model.finishedWorkoutId != nil }

        #expect(model.cover == .summary(workoutId: "w-1"))

        model.summaryClosed()

        #expect(model.cover == nil)
        states.cancel()
        events.cancel()
    }

    @Test func given_discardFromTheSheet_when_workoutEnds_then_coverCloses() async {
        let source = FakeActiveWorkoutSource(active())
        let model = ActiveWorkoutModel(store: source)
        model.openSession()
        let states = Task { await model.observeState() }

        model.discard()
        source.emit(ActiveWorkoutStateNone.shared)
        await waitUntil { model.session == nil }

        #expect(model.cover == nil)
        #expect(source.calls == ["discard"])
        states.cancel()
    }

    @Test func given_firstWorkoutFinished_when_summaryCloses_then_promptShows_andNotNowClosesIt() async {
        let source = FakeActiveWorkoutSource(active())
        let model = ActiveWorkoutModel(store: source)
        let events = Task { await model.observeEvents() }

        source.send(ActiveWorkoutEventFinished(workoutId: "w-1", showNotificationPrompt: true))
        await waitUntil { model.finishedWorkoutId != nil }

        #expect(model.cover == .summary(workoutId: "w-1")) // the summary first, the prompt after it

        model.summaryClosed()

        #expect(model.cover == .notificationPrompt)

        model.notificationPromptClosed()

        #expect(model.cover == nil)
        events.cancel()
    }

    @Test func given_laterWorkoutFinished_when_summaryCloses_then_noPrompt() async {
        let source = FakeActiveWorkoutSource(active())
        let model = ActiveWorkoutModel(store: source)
        let events = Task { await model.observeEvents() }

        source.send(ActiveWorkoutEventFinished(workoutId: "w-2", showNotificationPrompt: false))
        await waitUntil { model.finishedWorkoutId != nil }
        model.summaryClosed()

        #expect(model.cover == nil)
        events.cancel()
    }

    @Test func given_prompt_when_allow_then_systemAskedOnce_andPromptCloses() async {
        let source = FakeActiveWorkoutSource(active())
        var asked = 0
        let model = ActiveWorkoutModel(store: source, requestNotificationPermission: { asked += 1 })
        let events = Task { await model.observeEvents() }
        source.send(ActiveWorkoutEventFinished(workoutId: "w-1", showNotificationPrompt: true))
        await waitUntil { model.finishedWorkoutId != nil }
        model.summaryClosed()

        await model.allowNotifications()

        #expect(asked == 1)
        #expect(model.cover == nil)
        events.cancel()
    }

    @Test func given_finishSheet_when_keepGoing_then_sheetClosesAndNothingReachesTheStore() async {
        let source = FakeActiveWorkoutSource(active())
        let model = ActiveWorkoutModel(store: source)
        let events = Task { await model.observeEvents() }
        source.send(ActiveWorkoutEventConfirmFinish(confirm: FinishConfirm(
            exercisesDone: "5 of 6 exercises done.",
            lost: "Two sets of hammer curl aren’t logged and won’t be saved.",
            elapsed: "47:20",
            sets: StatValue(value: "16", label: "sets"),
            volume: StatValue(value: "8,920", label: "kg"),
            discards: false
        )))
        await waitUntil { model.finishConfirm != nil }

        model.keepGoing()

        #expect(model.finishConfirm == nil)
        #expect(source.calls.isEmpty)
        events.cancel()
    }

    // MARK: PR medal

    @Test func given_prAchieved_then_medalShows_untilShown() async {
        let source = FakeActiveWorkoutSource(active())
        let model = ActiveWorkoutModel(store: source)
        let events = Task { await model.observeEvents() }

        source.send(ActiveWorkoutEventPrAchieved(
            setId: "set-3",
            exerciseName: "Barbell row",
            kind: .maxWeight,
            label: "Heaviest weight",
            value: "82.5 kg × 8"
        ))
        await waitUntil { model.lastPr != nil }

        #expect(model.lastPr?.value == "82.5 kg × 8")

        model.prShown()

        #expect(model.lastPr == nil)
        events.cancel()
    }

    // MARK: Rest done in the app

    /// "Now" for the rest tests: 100 s after the epoch.
    private static let nowMs: Int64 = 100_000

    private func restDoneCount(restEndingAt endsAtMs: Int64) async -> Int {
        let resting = WorkoutPreviewData.session(rest: WorkoutPreviewData.rest(endsAtMs: endsAtMs))
        let source = FakeActiveWorkoutSource(active(resting))
        let model = ActiveWorkoutModel(store: source, now: { Date(timeIntervalSince1970: Double(Self.nowMs) / 1000) })
        let states = Task { await model.observeState() }

        source.emit(active()) // the rest has left the state
        await waitUntil { model.session?.rest == nil }
        states.cancel()
        return model.restDoneCount
    }

    @Test func given_restRunning_when_itRunsOut_then_restDoneOnce() async {
        #expect(await restDoneCount(restEndingAt: Self.nowMs - 1000) == 1)
    }

    @Test func given_restRunning_when_skipped_then_noRestDone() async {
        #expect(await restDoneCount(restEndingAt: Self.nowMs + 30000) == 0) // gone before its end: Skip
    }

    @Test func given_restEndedInTheBackground_when_appReturns_then_noLateRestDone() async {
        #expect(await restDoneCount(restEndingAt: Self.nowMs - 60000) == 0) // the lock-screen alert covered it
    }
}
