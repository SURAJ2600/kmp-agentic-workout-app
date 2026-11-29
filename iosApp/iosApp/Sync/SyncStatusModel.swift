// M06: what Profile › Account says about backups (G6): "Last backed up 5 minutes ago", "Backing up…" while a sync
// runs, "Not backed up yet — you're offline" when changes wait and the phone is offline; nothing when this phone
// never synced and nothing waits. App-wide (one model in the environment), fed by the shared SyncScheduler.status
// and IosConnectivity. Android twin: ui/profile/AccountSection.kt (backup line).
import Foundation
import Observation
import Shared

/// SyncScheduler.status as Swift values.
struct BackupStatus: Equatable {
    /// Changes not yet on the server.
    var pending: Int64 = 0
    /// The last full sync; nil = never on this phone.
    var lastSuccessAt: Date?
    var running = false
}

/// What SyncStatusModel needs from the shared SyncScheduler (it conforms below; tests use a fake).
@MainActor
protocol BackupStatusSource: AnyObject {
    var currentBackup: BackupStatus { get }
    func observeBackup(_ onStatus: (BackupStatus) -> Void) async
}

extension SyncScheduler: BackupStatusSource {
    var currentBackup: BackupStatus {
        BackupStatus(status.value)
    }

    func observeBackup(_ onStatus: (BackupStatus) -> Void) async {
        for await newStatus in status {
            onStatus(BackupStatus(newStatus))
        }
    }
}

extension BackupStatus {
    init(_ status: SyncStatus) {
        self.init(
            pending: status.pending,
            lastSuccessAt: status.lastSuccessAt.map {
                Date(timeIntervalSince1970: Double($0.toEpochMilliseconds()) / 1000)
            },
            running: status.running
        )
    }
}

/// The line's text (kept apart from the view so tests can check it).
enum BackupLine {
    /// Nil hides the line. `locale` only for tests.
    static func text(
        _ status: BackupStatus, online: Bool, now: Date, locale: Locale = .autoupdatingCurrent
    ) -> String? {
        if status.running {
            return String(localized: "Backing up…")
        }
        if status.pending > 0, !online {
            return String(localized: "Not backed up yet — you’re offline")
        }
        guard let last = status.lastSuccessAt else { return nil }
        // Under a minute (or a clock that moved back): ours, not the system's "now" / "59 seconds ago".
        if now.timeIntervalSince(last) < 60 {
            return String(localized: "Last backed up just now")
        }
        let formatter = RelativeDateTimeFormatter()
        formatter.locale = locale
        formatter.unitsStyle = .full
        formatter.dateTimeStyle = .named
        let relative = formatter.localizedString(for: last, relativeTo: now)
        return String(localized: "Last backed up \(relative)")
    }
}

@MainActor
@Observable
final class SyncStatusModel {
    private(set) var status: BackupStatus
    private(set) var online = true

    @ObservationIgnored private let source: any BackupStatusSource
    @ObservationIgnored private let connectivity: any OnlineSource

    init(source: any BackupStatusSource, connectivity: any OnlineSource) {
        self.source = source
        self.connectivity = connectivity
        status = source.currentBackup
    }

    func backupLine(now: Date) -> String? {
        BackupLine.text(status, online: online, now: now)
    }

    /// Runs for the app's lifetime (`.task`). Kept apart from observeOnline: one task each (Swift 6.2.1 crash).
    func observeStatus() async {
        await source.observeBackup { status = $0 }
    }

    func observeOnline() async {
        for await isOnline in connectivity.onlineUpdates() {
            online = isOnline
        }
    }
}
