// The rest timer's local notification: one request with the fixed id, replaced on ±15 s, removed on Skip, and shown
// as banner + sound while the app is open, and a tap on it opens the session. A fake centre stands in for
// UNUserNotificationCenter.
import Foundation
import Shared
import Testing
import UserNotifications
@testable import YeahBuddy

/// Keeps pending requests by id, like the real centre (adding the same id replaces).
final class FakeRestNotificationCenter: RestNotificationCenter, @unchecked Sendable {
    private(set) var pending: [String: UNNotificationRequest] = [:]
    private(set) var addCount = 0
    private(set) var removedPending: [[String]] = []
    private(set) var removedDelivered: [[String]] = []

    func add(_ request: UNNotificationRequest) {
        addCount += 1
        pending[request.identifier] = request
    }

    func removePending(withIdentifiers ids: [String]) {
        removedPending.append(ids)
        ids.forEach { pending[$0] = nil }
    }

    func removeDelivered(withIdentifiers ids: [String]) {
        removedDelivered.append(ids)
    }
}

struct IosRestAlarmTests {
    private static let nowSeconds = 1_800_000_000.0
    private let center = FakeRestNotificationCenter()
    private var alarm: IosRestAlarm {
        IosRestAlarm(center: center, now: { Date(timeIntervalSince1970: Self.nowSeconds) }, onPresentedInApp: {})
    }

    private func endsAt(secondsFromNow seconds: Double) -> Int64 {
        Int64((Self.nowSeconds + seconds) * 1000)
    }

    @Test func given_restOf90s_when_scheduled_then_oneRequestFiresIn90sWithTheText() throws {
        alarm.schedule(endsAtMs: endsAt(secondsFromNow: 90), title: "Rest done", body: "Next: Barbell row, 80 kg × 8")

        #expect(center.pending.count == 1)
        let request = try #require(center.pending[IosRestAlarm.requestId])
        let trigger = try #require(request.trigger as? UNTimeIntervalNotificationTrigger)
        #expect(abs(trigger.timeInterval - 90) < 0.001)
        #expect(!trigger.repeats)
        #expect(request.content.title == "Rest done")
        #expect(request.content.body == "Next: Barbell row, 80 kg × 8")
        #expect(request.content.sound != nil)
    }

    @Test func given_scheduled_when_plus15s_then_theSameRequestIsReplaced() throws {
        let alarm = alarm
        alarm.schedule(endsAtMs: endsAt(secondsFromNow: 90), title: "Rest done", body: "Next")
        alarm.schedule(endsAtMs: endsAt(secondsFromNow: 105), title: "Rest done", body: "Next")

        #expect(center.addCount == 2)
        #expect(center.pending.count == 1)
        let trigger = try #require(center.pending[IosRestAlarm.requestId]?
            .trigger as? UNTimeIntervalNotificationTrigger)
        #expect(abs(trigger.timeInterval - 105) < 0.001)
    }

    @Test func given_scheduled_when_cancelled_then_pendingAndDeliveredAreRemoved() {
        let alarm = alarm
        alarm.schedule(endsAtMs: endsAt(secondsFromNow: 60), title: "Rest done", body: "Next")
        alarm.cancel()

        #expect(center.pending.isEmpty)
        #expect(center.removedPending.last == [IosRestAlarm.requestId])
        #expect(center.removedDelivered.last == [IosRestAlarm.requestId])
    }

    @Test func given_restAlreadyOver_when_scheduled_then_nothingIsAddedAndAnyAlertIsDropped() {
        alarm.schedule(endsAtMs: endsAt(secondsFromNow: -5), title: "Rest done", body: "Next")

        #expect(center.addCount == 0)
        #expect(center.removedPending.last == [IosRestAlarm.requestId])
    }

    @Test func given_appOpen_when_restAlertArrives_then_bannerAndSound_otherwiseNoSound() {
        #expect(IosRestAlarm.presentationOptions(for: IosRestAlarm.requestId) == [.banner, .sound, .list])
        #expect(IosRestAlarm.presentationOptions(for: "something-else") == [.banner, .list])
    }

    // MARK: Tapping the alert (like Android's OpenSessionRequests)

    @MainActor
    @Test func given_anOpenWorkout_when_theRestAlertIsTapped_then_theSessionOpens() {
        let model = ActiveWorkoutModel(store: FakeActiveWorkoutSource(
            ActiveWorkoutStateActive(session: WorkoutPreviewData.session())
        ))
        let alarm = alarm
        alarm.onTapped = { model.requestOpenSession() }

        alarm.opened(identifier: IosRestAlarm.requestId, action: UNNotificationDefaultActionIdentifier)

        #expect(model.isSessionOpen)
    }

    @MainActor
    @Test func given_anotherAlertOrADismiss_when_received_then_nothingOpens() {
        let model = ActiveWorkoutModel(store: FakeActiveWorkoutSource(
            ActiveWorkoutStateActive(session: WorkoutPreviewData.session())
        ))
        let alarm = alarm
        alarm.onTapped = { model.requestOpenSession() }

        alarm.opened(identifier: "something-else", action: UNNotificationDefaultActionIdentifier)
        alarm.opened(identifier: IosRestAlarm.requestId, action: UNNotificationDismissActionIdentifier)

        #expect(!model.isSessionOpen)
    }

    /// A cold start from the alert: the tap arrives before the workout is read from the database.
    @MainActor
    @Test func given_theWorkoutNotLoadedYet_when_theAlertIsTapped_then_theSessionOpensOnceItLoads() async {
        let source = FakeActiveWorkoutSource(ActiveWorkoutStateLoading.shared)
        let model = ActiveWorkoutModel(store: source)
        let observing = Task { await model.observeState() }

        model.requestOpenSession()
        #expect(!model.isSessionOpen)
        source.emit(ActiveWorkoutStateActive(session: WorkoutPreviewData.session()))
        await waitUntil { model.isSessionOpen }

        #expect(model.isSessionOpen)
        observing.cancel()
    }
}
