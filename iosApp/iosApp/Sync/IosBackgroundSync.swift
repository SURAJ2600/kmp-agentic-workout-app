// M06: the shared BackgroundSync on iOS: sync while the app isn't on screen. Shared SyncScheduler decides *when* a
// sync is wanted; this asks iOS for the time to run it. Like Android's WorkManager pair (periodic + expedited work),
// but iOS decides itself when (and whether) a background refresh runs:
// - schedulePeriodic: a BGAppRefreshTask `app.yeahbuddy.sync`, not before 4 h from now. Re-submitted on every run
//   and whenever the app goes to the background (RootView), so the chain never ends while an account may sync.
// - scheduleNow (a workout was finished): ~30 s of background time (beginBackgroundTask) around one sync, so leaving
//   the app right after Finish doesn't stop the upload.
// - scheduleSoon: nothing. iOS has no "in 10 s, when online" job; the in-app 5 s debounce and the next refresh do it.
// - cancelAll: signed out / not this account's data: the refresh is cancelled and not re-submitted.
// The task must be registered before the app finishes launching (YeahBuddyApp.init calls register()).
// Simulator: BG tasks never fire on their own; pause in the debugger and run
// `e -l objc -- (void)[[BGTaskScheduler sharedScheduler] _simulateLaunchForTaskWithIdentifier:@"app.yeahbuddy.sync"]`.
import BackgroundTasks
import Foundation
import Shared
import UIKit

/// One sync for a background job (the shared SyncScheduler conforms below; tests use a fake). True = done, false =
/// try again later (iOS `setTaskCompleted(success:)`).
@MainActor
protocol BackgroundSyncRunner: AnyObject {
    func runBackgroundSync() async -> Bool
}

extension SyncScheduler: BackgroundSyncRunner {
    func runBackgroundSync() async -> Bool {
        let scheduler = UncheckedSendable(self) // the scheduler is app-wide and works on its own scope
        // Throws only on cancellation (the OS took the time back): report "try again".
        let result = try? await scheduler.value.syncInBackground()
        return result == .success
    }
}

/// What IosBackgroundSync needs from BGTaskScheduler, so tests can use a fake (the real one can't run in tests).
protocol RefreshTaskScheduler: AnyObject, Sendable {
    /// Replaces a pending request with the same identifier.
    func submit(_ request: BGAppRefreshTaskRequest) throws
    func cancel(taskRequestWithIdentifier identifier: String)
}

/// The real scheduler. BGTaskScheduler is thread-safe, so the wrapper is too.
final class SystemRefreshTaskScheduler: RefreshTaskScheduler, @unchecked Sendable {
    func submit(_ request: BGAppRefreshTaskRequest) throws {
        try BGTaskScheduler.shared.submit(request)
    }

    func cancel(taskRequestWithIdentifier identifier: String) {
        BGTaskScheduler.shared.cancel(taskRequestWithIdentifier: identifier)
    }
}

/// What it needs from UIApplication: a short grant of background time (tests use a fake).
@MainActor
protocol BackgroundTimeSource: AnyObject {
    /// `onExpire` runs on the main thread when the time is nearly up; the grant must then be ended at once.
    func begin(onExpire: @escaping @MainActor () -> Void) -> UIBackgroundTaskIdentifier
    func end(_ identifier: UIBackgroundTaskIdentifier)
}

final class SystemBackgroundTime: BackgroundTimeSource {
    func begin(onExpire: @escaping @MainActor () -> Void) -> UIBackgroundTaskIdentifier {
        UIApplication.shared.beginBackgroundTask(withName: "sync") { MainActor.assumeIsolated { onExpire() } }
    }

    func end(_ identifier: UIBackgroundTaskIdentifier) {
        UIApplication.shared.endBackgroundTask(identifier)
    }
}

final class IosBackgroundSync: NSObject, BackgroundSync, @unchecked Sendable {
    /// Also in Info.plist › BGTaskSchedulerPermittedIdentifiers (iOS refuses ids that aren't listed there).
    static let taskId = "app.yeahbuddy.sync"
    /// The plan's "earliest 4 h": iOS may run it later (it learns when the app is used), never earlier.
    static let refreshInterval: TimeInterval = 4 * 60 * 60

    private let scheduler: any RefreshTaskScheduler
    private let now: @Sendable () -> Date
    /// Looked up when a job runs, not at init: Koin needs this object to build the SyncScheduler.
    private let runner: @MainActor () -> any BackgroundSyncRunner
    private let makeBackgroundTime: @MainActor () -> any BackgroundTimeSource
    /// schedulePeriodic was asked for and not cancelled since: only then do runs and "went to background" re-submit.
    private let lock = NSLock()
    private var periodicWanted = false

    init(
        scheduler: any RefreshTaskScheduler = SystemRefreshTaskScheduler(),
        now: @escaping @Sendable () -> Date = { Date() },
        runner: @escaping @MainActor () -> any BackgroundSyncRunner = { IosDependencies.shared.syncScheduler() },
        makeBackgroundTime: @escaping @MainActor () -> any BackgroundTimeSource = { SystemBackgroundTime() }
    ) {
        self.scheduler = scheduler
        self.now = now
        self.runner = runner
        self.makeBackgroundTime = makeBackgroundTime
    }

    /// The request iOS gets: our id, not before 4 h from `now`.
    static func refreshRequest(now: Date) -> BGAppRefreshTaskRequest {
        let request = BGAppRefreshTaskRequest(identifier: taskId)
        request.earliestBeginDate = now.addingTimeInterval(refreshInterval)
        return request
    }

    /// Call once, before the app finishes launching (iOS throws on a second registration of the same id).
    func register() {
        BGTaskScheduler.shared.register(forTaskWithIdentifier: Self.taskId, using: nil) { [weak self] task in
            guard let self, let refresh = task as? BGAppRefreshTask else {
                task.setTaskCompleted(success: false)
                return
            }
            handle(UncheckedSendable(refresh))
        }
    }

    // MARK: - BackgroundSync (called by shared code, from any thread)

    func scheduleSoon() {} // see the header: nothing to do on iOS

    func scheduleNow() {
        Task { @MainActor in await self.syncWithBackgroundTime() }
    }

    func schedulePeriodic() {
        lock.withLock { periodicWanted = true }
        submitRefresh()
    }

    func cancelAll() {
        lock.withLock { periodicWanted = false }
        scheduler.cancel(taskRequestWithIdentifier: Self.taskId)
    }

    // MARK: - App lifecycle

    /// The app went to the background (RootView): make sure the next refresh is queued.
    func scheduleRefreshIfWanted() {
        if lock.withLock({ periodicWanted }) {
            submitRefresh()
        }
    }

    /// One background refresh: queue the next one first, then sync; iOS's expiry cancels the sync (→ retry).
    func handle(_ task: UncheckedSendable<BGAppRefreshTask>) {
        scheduleRefreshIfWanted()
        let work = Task { @MainActor in
            let done = await self.runner().runBackgroundSync()
            task.value.setTaskCompleted(success: done)
        }
        task.value.expirationHandler = { work.cancel() }
    }

    /// After a finished workout: one sync, with ~30 s of background time so leaving the app doesn't cut it off.
    @MainActor
    func syncWithBackgroundTime() async {
        let grant = BackgroundTimeGrant(source: makeBackgroundTime())
        // The task body only starts at the first suspension, so the grant below is already held when it runs.
        let work = Task { @MainActor in _ = await self.runner().runBackgroundSync() }
        grant.begin { work.cancel() } // time is up: stop the sync (it retries on the next trigger)
        await work.value
        grant.end()
    }

    private func submitRefresh() {
        // Fails on the simulator and when Background App Refresh is off: then only the in-app triggers sync.
        try? scheduler.submit(Self.refreshRequest(now: now()))
    }
}

/// One beginBackgroundTask grant, ended exactly once (on expiry or when the work is done).
@MainActor
private final class BackgroundTimeGrant {
    private let source: any BackgroundTimeSource
    private var identifier = UIBackgroundTaskIdentifier.invalid

    init(source: any BackgroundTimeSource) {
        self.source = source
    }

    func begin(onExpire: @escaping @MainActor () -> Void) {
        identifier = source.begin { [weak self] in
            onExpire()
            self?.end() // iOS ends the app if an expired grant isn't ended right away
        }
    }

    func end() {
        guard identifier != .invalid else { return }
        source.end(identifier)
        identifier = .invalid
    }
}

/// RootModel's scene hooks in the app: the front → sync now; the background → queue the next background refresh.
@MainActor
final class AppSceneSync: SceneSync {
    private let scheduler: SyncScheduler
    private let background: IosBackgroundSync

    init(scheduler: SyncScheduler, background: IosBackgroundSync) {
        self.scheduler = scheduler
        self.background = background
    }

    func appBecameActive() {
        scheduler.onForeground()
    }

    func appWentToBackground() {
        background.scheduleRefreshIfWanted()
    }
}
