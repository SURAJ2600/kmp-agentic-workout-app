// M06: the shared Connectivity on iOS: is the phone online? NWPathMonitor (Network framework) reports every network
// path change; "satisfied" = a usable route to the internet. Shared SyncScheduler watches it to sync as soon as the
// phone is back online with changes waiting; Profile › Account reads it for "Not backed up yet — you're offline".
// Android twin: sync/AndroidConnectivity.kt (ConnectivityManager callback).
import Foundation
import Network
import Shared

/// The online state for Swift UI models (IosConnectivity conforms; tests use a fake).
protocol OnlineSource: AnyObject, Sendable {
    /// The current state at once (when known), then every change. Ends when the caller's task is cancelled.
    func onlineUpdates() -> AsyncStream<Bool>
}

final class IosConnectivity: NSObject, Connectivity, OnlineSource, @unchecked Sendable {
    private let monitor: NWPathMonitor?
    private let lock = NSLock() // the monitor calls back on its own queue; Kotlin and Swift subscribe from others
    private var online: Bool?
    private var observers: [UUID: (Bool) -> Void] = [:]
    private var started = false

    /// `monitor: nil` (tests): nothing is watched; `pathChanged(online:)` drives it by hand.
    init(monitor: NWPathMonitor? = NWPathMonitor()) {
        self.monitor = monitor
    }

    /// Shared code calls this once at start: the current state as soon as it is known, then every change.
    func watch(onChange: @escaping (KotlinBoolean) -> Void) {
        _ = addObserver { onChange(KotlinBoolean(value: $0)) }
        startMonitor()
    }

    func onlineUpdates() -> AsyncStream<Bool> {
        let (stream, continuation) = AsyncStream.makeStream(of: Bool.self, bufferingPolicy: .bufferingNewest(1))
        let id = addObserver { continuation.yield($0) }
        continuation.onTermination = { [weak self] _ in self?.removeObserver(id) }
        startMonitor()
        return stream
    }

    /// A new path from the monitor (or a test): tells every observer when online/offline changed.
    func pathChanged(online isOnline: Bool) {
        let toCall: [(Bool) -> Void] = lock.withLock {
            guard online != isOnline else { return [] }
            online = isOnline
            return Array(observers.values)
        }
        toCall.forEach { $0(isOnline) }
    }

    private func addObserver(_ observer: @escaping (Bool) -> Void) -> UUID {
        let id = UUID()
        let current: Bool? = lock.withLock {
            observers[id] = observer
            return online
        }
        if let current {
            observer(current)
        }
        return id
    }

    private func removeObserver(_ id: UUID) {
        _ = lock.withLock { observers.removeValue(forKey: id) }
    }

    private func startMonitor() {
        guard let monitor else { return }
        let first = lock.withLock {
            defer { started = true }
            return !started
        }
        guard first else { return }
        monitor.pathUpdateHandler = { [weak self] path in
            self?.pathChanged(online: path.status == .satisfied)
        }
        monitor.start(queue: DispatchQueue(label: "app.yeahbuddy.connectivity"))
    }
}
