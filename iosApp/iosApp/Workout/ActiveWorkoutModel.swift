// Bridges the shared, app-wide ActiveWorkoutStore into SwiftUI: the session screen, the mini bar, the Start buttons,
// the rest panel, PR medal, finish sheet, summary and notification prompt all read this one model. Made once in
// YeahBuddyApp and handed down with `.environment(_:)` (like an Activity-scoped ViewModel shared by every screen).
// The Store is app-wide too, so it is never closed. The shell observes it once (state + one-shot events) for as long
// as the app shows the tabs. The Store seam (ActiveWorkoutSource) is in ActiveWorkoutSource.swift.
import Foundation
import Observation
import Shared
import UserNotifications

@MainActor
@Observable
final class ActiveWorkoutModel {
    private(set) var state: ActiveWorkoutState

    /// The full-screen session is showing (false = collapsed to the mini bar, or no workout).
    var isSessionOpen = false
    /// Start was tapped while a workout is open: "Resume / Discard and start new".
    var isAskingResumeOrDiscard = false
    /// The program or exercise to start isn't on this phone any more.
    var isShowingNotFound = false
    /// "Finish workout?" with work left, or "Discard empty workout?" (the s-finish sheet).
    var finishConfirm: FinishConfirm?

    /// The last personal record, for the medal (s-active-session PR state); cleared when the medal goes away.
    private(set) var lastPr: ActiveWorkoutEventPrAchieved?
    /// The workout just saved, for the summary (s-summary).
    private(set) var finishedWorkoutId: String?
    /// Ask for rest-timer notifications (after the first finished workout, s-notif-prompt): shown once the summary
    /// closes.
    private(set) var isNotificationPromptDue = false
    /// Counts rests that ran out to 0:00 while the app was open (not skipped). The host plays a haptic and a sound on
    /// each change: without notification permission iOS fires nothing for the rest timer.
    private(set) var restDoneCount = 0

    /// A new exercise search for the Add / Swap sheet (its own ExerciseListStore); nil in previews and tests.
    @ObservationIgnored let makeExerciseSearch: (@MainActor () -> ExerciseListModel)?
    /// A new summary for each finished workout (its own WorkoutSummaryStore); nil in previews and tests.
    @ObservationIgnored let makeSummary: (@MainActor () -> WorkoutSummaryModel)?
    @ObservationIgnored private let store: any ActiveWorkoutSource
    @ObservationIgnored private let requestNotificationPermission: @MainActor () async -> Void
    @ObservationIgnored private let now: () -> Date
    /// Finish (or "Finish workout" in the sheet) was tapped: the Store writes "no workout" before it sends Finished,
    /// so the full-screen cover stays up in between instead of closing and opening again for the summary.
    @ObservationIgnored private var isAwaitingFinish = false
    /// The rest alert was tapped before the workout was read (a cold start): open the session once it is.
    @ObservationIgnored private var opensWhenLoaded = false

    init(
        store: any ActiveWorkoutSource,
        makeExerciseSearch: (@MainActor () -> ExerciseListModel)? = nil,
        makeSummary: (@MainActor () -> WorkoutSummaryModel)? = nil,
        requestNotificationPermission: @escaping @MainActor () async -> Void = {
            _ = try? await UNUserNotificationCenter.current().requestAuthorization(options: [.alert, .sound])
        },
        now: @escaping () -> Date = { Date() }
    ) {
        self.store = store
        self.makeExerciseSearch = makeExerciseSearch
        self.makeSummary = makeSummary
        self.requestNotificationPermission = requestNotificationPermission
        self.now = now
        state = store.currentState
    }

    /// The open workout, or nil (loading, or none).
    var session: ActiveSession? {
        if case let .active(active) = onEnum(of: state) {
            return active.session
        }
        return nil
    }

    /// The mini bar shows over every tab while a workout is open and the session is collapsed.
    var showsMiniBar: Bool {
        session != nil && !isSessionOpen
    }

    /// What the one full-screen cover shows: the session, then the summary, then (first workout only) the
    /// notification prompt. One cover whose content changes, so finishing never closes and reopens it.
    enum Cover: Equatable {
        case session
        case summary(workoutId: String)
        case notificationPrompt
    }

    var cover: Cover? {
        if isSessionOpen {
            return .session
        }
        if let finishedWorkoutId {
            return .summary(workoutId: finishedWorkoutId)
        }
        return isNotificationPromptDue ? .notificationPrompt : nil
    }

    /// The state, for as long as the shell is on screen (`.task` cancels it). The shell runs this and
    /// `observeEvents()` in two `.task`s (a task group here trips Swift 6.2.1's isolation checker).
    func observeState() async {
        await store.observeStates { apply($0) }
    }

    /// The one-shot events. Only the shell may run this: each event is delivered to one collector.
    func observeEvents() async {
        await store.observeEvents { handle($0) }
    }

    // MARK: Start

    func startEmpty() {
        store.startEmpty()
    }

    func startProgram(_ programId: String) {
        store.startProgram(programId)
    }

    func addExercise(_ exerciseId: String) {
        store.addExercise(exerciseId)
    }

    /// "Resume": the workout that is already open comes back up.
    func resume() {
        isAskingResumeOrDiscard = false
        isSessionOpen = true
    }

    func discardAndStartNew() {
        isAskingResumeOrDiscard = false
        store.discardAndStartNew()
    }

    // MARK: Session

    func openSession() {
        if session != nil {
            isSessionOpen = true
        }
    }

    /// "Open the session" from outside the app's screens (the rest alert): now, or as soon as the workout is loaded.
    func requestOpenSession() {
        if session != nil {
            isSessionOpen = true
        } else if isLoading {
            opensWhenLoaded = true
        }
    }

    private var isLoading: Bool {
        if case .loading = onEnum(of: state) {
            return true
        }
        return false
    }

    func collapseSession() {
        isAwaitingFinish = false
        isSessionOpen = false
    }

    func selectExercise(_ workoutExerciseId: String) {
        store.selectExercise(workoutExerciseId)
    }

    func swapExercise(_ workoutExerciseId: String, to exerciseId: String) {
        store.swapExercise(workoutExerciseId, to: exerciseId)
    }

    func completeSet() {
        store.completeSet()
    }

    func toggleSet(_ setId: String) {
        store.toggleSet(setId)
    }

    func stepWeight(_ setId: String, by steps: Int) {
        store.stepWeight(setId, by: steps)
    }

    func stepReps(_ setId: String, by steps: Int) {
        store.stepReps(setId, by: steps)
    }

    func stepDuration(_ setId: String, by steps: Int) {
        store.stepDuration(setId, by: steps)
    }

    func enterWeight(_ setId: String, text: String) {
        store.enterWeight(setId, text: text)
    }

    func enterReps(_ setId: String, text: String) {
        store.enterReps(setId, text: text)
    }

    func addSet(_ workoutExerciseId: String) {
        store.addSet(workoutExerciseId)
    }

    func removeSet(_ setId: String) {
        store.removeSet(setId)
    }

    // MARK: Rest (the rest panel's −15 s / +15 s / Skip, and the mini bar's Skip)

    func restPlus() {
        store.restPlus()
    }

    func restMinus() {
        store.restMinus()
    }

    func skipRest() {
        store.skipRest()
    }

    // MARK: Finish

    func finishClicked() {
        isAwaitingFinish = true
        store.finishClicked()
    }

    func finishConfirmed() {
        finishConfirm = nil
        isAwaitingFinish = true
        store.finishConfirmed()
    }

    /// "Keep going" (or the sheet swiped away).
    func keepGoing() {
        finishConfirm = nil
    }

    func discard() {
        finishConfirm = nil
        isAwaitingFinish = false
        store.discard()
    }

    /// The PR medal has been shown long enough (or was tapped away).
    func prShown() {
        lastPr = nil
    }

    /// The summary's Done. The notification prompt comes next when it is due.
    func summaryClosed() {
        finishedWorkoutId = nil
    }

    // MARK: Notification prompt

    /// "Allow": the system dialog (once per install; iOS remembers the answer), then the prompt closes.
    func allowNotifications() async {
        await requestNotificationPermission()
        isNotificationPromptDue = false
    }

    /// "Not now" or close. The Store already marked the prompt as shown, so it doesn't come back.
    func notificationPromptClosed() {
        isNotificationPromptDue = false
    }

    // MARK: Internals

    private func apply(_ newState: ActiveWorkoutState) {
        let previousRest = session?.rest
        state = newState
        if opensWhenLoaded, !isLoading {
            opensWhenLoaded = false
            isSessionOpen = session != nil
        }
        if let previousRest, session?.rest == nil, ranOut(previousRest) {
            restDoneCount += 1
        }
        if session == nil, !isAwaitingFinish {
            isSessionOpen = false // finished or discarded elsewhere (another screen, a restart)
        }
    }

    /// The rest left the state because its time is up (just now), not because it was skipped, the workout ended,
    /// or the app comes back long after it ended (the lock-screen alert covered that).
    private func ranOut(_ rest: RestState) -> Bool {
        let lateMs = now().timeIntervalSince1970 * Self.msPerSecond - Double(rest.endsAtMs)
        return lateMs >= 0 && lateMs < Self.restDoneGraceMs
    }

    private static let msPerSecond = 1000.0
    /// The Store ticks every second; anything later than this was a trip to the background.
    private static let restDoneGraceMs = 3000.0

    private func handle(_ event: ActiveWorkoutEvent) {
        switch onEnum(of: event) {
        case .opened:
            isSessionOpen = true
        case .alreadyActive:
            isAskingResumeOrDiscard = true
        case .notFound:
            isShowingNotFound = true
        case let .prAchieved(record):
            lastPr = record
        case let .confirmFinish(confirm):
            isAwaitingFinish = false
            finishConfirm = confirm.confirm
        case let .finished(finished):
            isAwaitingFinish = false
            finishedWorkoutId = finished.workoutId
            isNotificationPromptDue = finished.showNotificationPrompt
            isSessionOpen = false // in the same update as finishedWorkoutId: the cover swaps to the summary
        case .discarded:
            isAwaitingFinish = false
            isSessionOpen = false
        }
    }
}
