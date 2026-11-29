// IosBackgroundSync (M06): the BGAppRefreshTask request (id, earliest 4 h), when it is (re)submitted or cancelled,
// and the ~30 s background-time grant around the after-finish sync. BGTaskScheduler and UIApplication are faked.
import BackgroundTasks
import Foundation
import Testing
import UIKit
@testable import YeahBuddy

final class FakeRefreshScheduler: RefreshTaskScheduler, @unchecked Sendable {
    private(set) var submitted: [BGAppRefreshTaskRequest] = []
    private(set) var cancelled: [String] = []

    func submit(_ request: BGAppRefreshTaskRequest) throws {
        submitted.append(request)
    }

    func cancel(taskRequestWithIdentifier identifier: String) {
        cancelled.append(identifier)
    }
}

/// One sync that waits until the test lets it finish (or is cancelled).
@MainActor
final class FakeSyncRunner: BackgroundSyncRunner {
    private(set) var runs = 0
    private(set) var cancelledRuns = 0
    var result = true
    private var release: CheckedContinuation<Void, Never>?

    func runBackgroundSync() async -> Bool {
        runs += 1
        await withTaskCancellationHandler {
            await withCheckedContinuation { release = $0 }
        } onCancel: {
            Task { @MainActor in self.finish() }
        }
        if Task.isCancelled {
            cancelledRuns += 1
            return false
        }
        return result
    }

    func finish() {
        release?.resume()
        release = nil
    }
}

@MainActor
final class FakeBackgroundTime: BackgroundTimeSource {
    private(set) var begun = 0
    private(set) var ended: [UIBackgroundTaskIdentifier] = []
    private(set) var onExpire: (@MainActor () -> Void)?

    func begin(onExpire: @escaping @MainActor () -> Void) -> UIBackgroundTaskIdentifier {
        begun += 1
        self.onExpire = onExpire
        return UIBackgroundTaskIdentifier(rawValue: 42)
    }

    func end(_ identifier: UIBackgroundTaskIdentifier) {
        ended.append(identifier)
    }
}

@MainActor
struct IosBackgroundSyncTests {
    private let scheduler = FakeRefreshScheduler()
    private let runner = FakeSyncRunner()
    private let time = FakeBackgroundTime()
    private nonisolated static let now = Date(timeIntervalSince1970: 1_800_000_000)

    private func sync() -> IosBackgroundSync {
        IosBackgroundSync(
            scheduler: scheduler,
            now: { Self.now },
            runner: { [runner] in runner },
            makeBackgroundTime: { [time] in time }
        )
    }

    @Test func refreshRequest_usesTheTaskId_andStartsNoSoonerThanFourHours() {
        let request = IosBackgroundSync.refreshRequest(now: Self.now)

        #expect(request.identifier == "app.yeahbuddy.sync")
        #expect(request.earliestBeginDate == Self.now.addingTimeInterval(4 * 60 * 60))
    }

    @Test func theTaskId_isPermittedInInfoPlist() {
        // Tests run inside the app, so this is the app's own Info.plist; iOS refuses ids that aren't listed.
        let ids = Bundle.main.object(forInfoDictionaryKey: "BGTaskSchedulerPermittedIdentifiers") as? [String]
        let modes = Bundle.main.object(forInfoDictionaryKey: "UIBackgroundModes") as? [String]

        #expect(ids?.contains(IosBackgroundSync.taskId) == true)
        #expect(modes?.contains("fetch") == true)
    }

    @Test func schedulePeriodic_submitsTheRefresh() {
        sync().schedulePeriodic()

        #expect(scheduler.submitted.map(\.identifier) == [IosBackgroundSync.taskId])
        #expect(scheduler.submitted.first?.earliestBeginDate == Self.now.addingTimeInterval(4 * 60 * 60))
    }

    @Test func goingToBackground_resubmits_onlyWhilePeriodicIsWanted() {
        let sync = sync()

        sync.scheduleRefreshIfWanted()
        #expect(scheduler.submitted.isEmpty) // never asked for: an account that may sync hasn't signed in

        sync.schedulePeriodic()
        sync.scheduleRefreshIfWanted()
        #expect(scheduler.submitted.count == 2)

        sync.cancelAll()
        sync.scheduleRefreshIfWanted()
        #expect(scheduler.submitted.count == 2)
        #expect(scheduler.cancelled == [IosBackgroundSync.taskId])
    }

    @Test func scheduleSoon_doesNothingOnIos() {
        sync().scheduleSoon()

        #expect(scheduler.submitted.isEmpty)
        #expect(time.begun == 0)
    }

    @Test func afterFinish_oneSyncRunsInsideABackgroundTimeGrant() async {
        let sync = sync()

        let work = Task { await sync.syncWithBackgroundTime() }
        await waitUntil { runner.runs == 1 }
        #expect(time.begun == 1)
        #expect(time.ended.isEmpty) // still syncing: the grant is held

        runner.finish()
        await work.value

        #expect(time.ended == [UIBackgroundTaskIdentifier(rawValue: 42)])
    }

    @Test func timeRunningOut_cancelsTheSync_andEndsTheGrantOnce() async {
        let sync = sync()

        let work = Task { await sync.syncWithBackgroundTime() }
        await waitUntil { runner.runs == 1 }
        time.onExpire?()
        // Waits (bounded) for the cancellation, so a sync that ignores the expiry fails here instead of hanging.
        await waitUntil { runner.cancelledRuns == 1 }

        #expect(runner.cancelledRuns == 1)
        #expect(time.ended == [UIBackgroundTaskIdentifier(rawValue: 42)])
        work.cancel()
    }
}

struct IosConnectivityTests {
    /// Collects what an observer was told (the monitor's queue calls from other threads; here it's one thread).
    private final class Calls: @unchecked Sendable {
        var values: [Bool] = []
    }

    @Test func watch_getsTheCurrentStateAtOnce_thenOnlyChanges() {
        let connectivity = IosConnectivity(monitor: nil)
        connectivity.pathChanged(online: false)
        let calls = Calls()

        connectivity.watch { calls.values.append($0.boolValue) }
        connectivity.pathChanged(online: false) // the same state again: not repeated
        connectivity.pathChanged(online: true)

        #expect(calls.values == [false, true])
    }

    @Test func watch_beforeTheFirstPath_waitsForIt() {
        let connectivity = IosConnectivity(monitor: nil)
        let calls = Calls()

        connectivity.watch { calls.values.append($0.boolValue) }
        #expect(calls.values.isEmpty)

        connectivity.pathChanged(online: true)
        #expect(calls.values == [true])
    }

    @Test func onlineUpdates_streamsTheStateToSwift() async {
        let connectivity = IosConnectivity(monitor: nil)
        connectivity.pathChanged(online: true)
        var updates = connectivity.onlineUpdates().makeAsyncIterator()

        let first = await updates.next()
        connectivity.pathChanged(online: false)
        let second = await updates.next()

        #expect(first == true)
        #expect(second == false)
    }
}
