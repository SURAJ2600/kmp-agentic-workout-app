// The Swift glue around the shared ActiveWorkoutStore: state mapping, events turned into what the shell presents
// (session, "already open", not found, finish), and intents forwarded unchanged. The logic is tested in :shared.
import Shared
import Testing
@testable import YeahBuddy

@MainActor
struct ActiveWorkoutModelTests {
    private func active(_ session: ActiveSession = WorkoutPreviewData.session()) -> ActiveWorkoutState {
        ActiveWorkoutStateActive(session: session)
    }

    @Test func given_noWorkout_then_noSessionAndNoMiniBar() {
        let model = ActiveWorkoutModel(store: FakeActiveWorkoutSource())

        #expect(model.session == nil)
        #expect(!model.showsMiniBar)
    }

    @Test func given_openWorkoutCollapsed_then_miniBarShows_andOpeningHidesIt() {
        let model = ActiveWorkoutModel(store: FakeActiveWorkoutSource(active()))

        #expect(model.session?.title == "Pull day")
        #expect(model.showsMiniBar)

        model.openSession()

        #expect(model.isSessionOpen)
        #expect(!model.showsMiniBar)

        model.collapseSession()

        #expect(model.showsMiniBar)
    }

    @Test func given_noWorkout_when_openSession_then_nothingOpens() {
        let model = ActiveWorkoutModel(store: FakeActiveWorkoutSource())

        model.openSession()

        #expect(!model.isSessionOpen)
    }

    @Test func given_observingEvents_when_opened_then_sessionGoesFullScreen() async {
        let source = FakeActiveWorkoutSource(active())
        let model = ActiveWorkoutModel(store: source)
        let observing = Task { await model.observeEvents() }

        source.send(ActiveWorkoutEventOpened(workoutId: "w-1", unavailableExercises: 0))
        await waitUntil { model.isSessionOpen }

        #expect(model.isSessionOpen)
        observing.cancel()
    }

    @Test func given_alreadyActive_when_resume_then_dialogClosesAndSessionOpens() async {
        let source = FakeActiveWorkoutSource(active())
        let model = ActiveWorkoutModel(store: source)
        let observing = Task { await model.observeEvents() }

        source.send(ActiveWorkoutEventAlreadyActive(workoutId: "w-1"))
        await waitUntil { model.isAskingResumeOrDiscard }
        #expect(model.isAskingResumeOrDiscard)

        model.resume()

        #expect(!model.isAskingResumeOrDiscard)
        #expect(model.isSessionOpen)
        #expect(source.calls.isEmpty) // resuming needs nothing from the Store
        observing.cancel()
    }

    @Test func given_alreadyActive_when_discardAndStartNew_then_theStoreIsAsked() async {
        let source = FakeActiveWorkoutSource(active())
        let model = ActiveWorkoutModel(store: source)
        let observing = Task { await model.observeEvents() }

        source.send(ActiveWorkoutEventAlreadyActive(workoutId: "w-1"))
        await waitUntil { model.isAskingResumeOrDiscard }
        model.discardAndStartNew()

        #expect(!model.isAskingResumeOrDiscard)
        #expect(source.calls == ["discardAndStartNew"])
        observing.cancel()
    }

    @Test func given_events_then_notFoundFinishAndPrAreKeptForTheirScreens() async {
        let source = FakeActiveWorkoutSource(active())
        let model = ActiveWorkoutModel(store: source)
        model.openSession()
        let observing = Task { await model.observeEvents() }

        source.send(ActiveWorkoutEventNotFound.shared)
        source.send(ActiveWorkoutEventConfirmFinish(confirm: FinishConfirm(
            exercisesDone: "5 of 6 exercises done.",
            lost: nil,
            elapsed: "47:20",
            sets: StatValue(value: "16", label: "sets"),
            volume: StatValue(value: "8,920", label: "kg"),
            discards: false
        )))
        source.send(ActiveWorkoutEventFinished(workoutId: "w-1", showNotificationPrompt: true))
        await waitUntil { model.finishedWorkoutId != nil }

        #expect(model.isShowingNotFound)
        #expect(model.finishConfirm?.exercisesDone == "5 of 6 exercises done.")
        #expect(model.finishedWorkoutId == "w-1")
        #expect(model.isNotificationPromptDue)
        #expect(!model.isSessionOpen)
        #expect(model.cover == .summary(workoutId: "w-1")) // the cover turns into the summary
        observing.cancel()
    }

    @Test func given_finishConfirm_when_confirmed_then_dialogClearsAndStoreFinishes() async {
        let source = FakeActiveWorkoutSource(active())
        let model = ActiveWorkoutModel(store: source)
        let observing = Task { await model.observeEvents() }
        source.send(ActiveWorkoutEventConfirmFinish(confirm: FinishConfirm(
            exercisesDone: "0 of 6 exercises done.",
            lost: nil,
            elapsed: "1:00",
            sets: StatValue(value: "0", label: "sets"),
            volume: StatValue(value: "0", label: "kg"),
            discards: true
        )))
        await waitUntil { model.finishConfirm != nil }

        model.finishConfirmed()

        #expect(model.finishConfirm == nil)
        #expect(source.calls == ["finishConfirmed"])
        observing.cancel()
    }

    @Test func given_openSession_when_workoutEnds_then_sessionCloses() async {
        let source = FakeActiveWorkoutSource(active())
        let model = ActiveWorkoutModel(store: source)
        model.openSession()
        let observing = Task { await model.observeState() }

        source.emit(ActiveWorkoutStateNone.shared)
        await waitUntil { model.session == nil }

        #expect(!model.isSessionOpen)
        #expect(!model.showsMiniBar)
        observing.cancel()
    }

    @Test func given_session_when_controlsUsed_then_intentsReachTheStoreUnchanged() {
        let source = FakeActiveWorkoutSource(active())
        let model = ActiveWorkoutModel(store: source)

        model.startEmpty()
        model.startProgram("pull-gym")
        model.addExercise("face-pull")
        model.selectExercise("we-2")
        model.swapExercise("we-3", to: "seated-row")
        model.stepWeight("set-3", by: 1)
        model.stepReps("set-3", by: -1)
        model.stepDuration("set-3", by: 1)
        model.enterWeight("set-3", text: "62,5")
        model.enterReps("set-3", text: "10")
        model.completeSet()
        model.toggleSet("set-1")
        model.addSet("we-3")
        model.removeSet("set-4")
        model.restPlus()
        model.restMinus()
        model.skipRest()
        model.finishClicked()
        model.discard()

        #expect(source.calls == [
            "startEmpty", "startProgram:pull-gym", "addExercise:face-pull", "select:we-2",
            "swap:we-3->seated-row", "weight:set-3:1", "reps:set-3:-1", "duration:set-3:1",
            "enterWeight:set-3:62,5", "enterReps:set-3:10", "completeSet", "toggle:set-1", "addSet:we-3",
            "removeSet:set-4", "restPlus", "restMinus", "skipRest", "finishClicked", "discard",
        ])
    }
}
