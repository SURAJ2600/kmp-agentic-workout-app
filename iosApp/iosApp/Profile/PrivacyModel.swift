// Bridges the shared PrivacyStore (Profile › Privacy & data, s-privacy, M17) into SwiftUI. The four switches, the
// export row in each state, the delete row and its dialog, and every text are the Store's (PrivacyUiState, M17 B5);
// this model mirrors them, forwards taps and does iOS's own part of three events: s-consent (Profile opens it), iOS
// Settings for ad tracking (ATT decides there), and the downloaded export, written to a temporary file and handed to
// the share sheet (it includes Save to Files); how the sheet ended goes back to the Store. One model per open screen
// (the export's state is read afresh); it closes its Store when it goes away.
// Android twin: ui/profile/PrivacyViewModel.kt.
import Foundation
import Observation
import Shared
import UIKit

/// What PrivacyModel needs from the Store. The Kotlin PrivacyStore conforms below; tests use a fake.
@MainActor
protocol PrivacyStoreSource: AnyObject {
    var currentState: PrivacyUiState { get }
    func observeStates(_ onState: (PrivacyUiState) -> Void) async
    func observeEvents(_ onEvent: (PrivacyEvent) -> Void) async
    func onVisible()
    func onHidden()
    func onToggle(kind: String, on isOn: Bool)
    func onConfirmWithdraw()
    func onCancelWithdraw()
    func onExport()
    func onExportSaved(saved: Bool)
    func onDelete()
    func onConfirmDelete()
    func onCancelDelete()
    func close()
}

extension PrivacyStore: PrivacyStoreSource {
    var currentState: PrivacyUiState {
        state.value
    }

    func observeStates(_ onState: (PrivacyUiState) -> Void) async {
        for await newState in state {
            onState(newState)
        }
    }

    func observeEvents(_ onEvent: (PrivacyEvent) -> Void) async {
        for await event in events {
            onEvent(event)
        }
    }
}

/// A downloaded export waiting in the share sheet.
struct SharedExport: Identifiable, Equatable {
    let url: URL

    var id: URL {
        url
    }
}

@MainActor
@Observable
final class PrivacyModel {
    private(set) var state: PrivacyUiState
    /// The delete alert's one message: the body, then a guest's extra line.
    var deleteMessage: String {
        [state.dialogBody, state.deleteGuestNote].compactMap(\.self).joined(separator: "\n\n")
    }

    /// The export in the share sheet; nil when the sheet is closed.
    var share: SharedExport?
    /// "AI use of health details" turned on: Profile shows s-consent (agreeing there records it).
    @ObservationIgnored var onOpenConsent: @MainActor () -> Void = {}
    @ObservationIgnored private let store: any PrivacyStoreSource
    @ObservationIgnored private let openSettings: @MainActor () -> Void
    @ObservationIgnored private let writeExport: (ExportFile) throws -> URL

    init(
        store: any PrivacyStoreSource,
        openSettings: @escaping @MainActor () -> Void = PrivacyModel.openAppSettings,
        writeExport: @escaping (ExportFile) throws -> URL = PrivacyModel.writeTemporaryFile
    ) {
        self.store = store
        self.openSettings = openSettings
        self.writeExport = writeExport
        state = store.currentState
    }

    // Two separate `.task`s: state and events in one task group crash the Swift 6.2.1 compiler.

    func observeState() async {
        await store.observeStates { state = $0 }
    }

    func observeEvents() async {
        await store.observeEvents { handle($0) }
    }

    /// The screen shows (onAppear, back to the foreground): reads the export and polls while it is being built.
    func visible() {
        store.onVisible()
    }

    /// The screen went away (or the app to the background): polling stops.
    func hidden() {
        store.onHidden()
    }

    func toggle(_ kind: String, on isOn: Bool) {
        send { store.onToggle(kind: kind, on: isOn) }
    }

    func confirmWithdraw() {
        send { store.onConfirmWithdraw() }
    }

    func cancelWithdraw() {
        send { store.onCancelWithdraw() }
    }

    func export() {
        send { store.onExport() }
    }

    func delete() {
        send { store.onDelete() }
    }

    func confirmDelete() {
        send { store.onConfirmDelete() }
    }

    func cancelDelete() {
        send { store.onCancelDelete() }
    }

    /// The share sheet closed: [completed] = the user saved or sent the file. The temporary copy is removed (the
    /// destination has its own) and the Store learns how it went. Only the first call counts (the sheet's completion
    /// and its dismissal both report).
    func shareFinished(completed: Bool) {
        guard let shared = share else { return }
        share = nil
        try? FileManager.default.removeItem(at: shared.url)
        store.onExportSaved(saved: completed)
    }

    /// Runs a tap, then reads the Store's state at once (it changes synchronously), so a dialog the tap closed is
    /// closed before SwiftUI reads its binding again.
    private func send(_ tap: () -> Void) {
        tap()
        state = store.currentState
    }

    private func handle(_ event: PrivacyEvent) {
        switch onEnum(of: event) {
        case .openHealthConsent:
            onOpenConsent()
        case .openAdSettings:
            openSettings()
        case let .saveExport(save):
            if let url = try? writeExport(save.file) {
                share = SharedExport(url: url)
            } else {
                store.onExportSaved(saved: false) // nothing to share: the row offers the download again
            }
        }
    }

    /// iOS Settings › YeahBuddy, where the "Allow Tracking" switch lives (ATT).
    static func openAppSettings() {
        guard let url = URL(string: UIApplication.openSettingsURLString) else { return }
        UIApplication.shared.open(url)
    }

    /// The export in the app's temporary folder under its own (safe, server-checked) name; protected until unlocked.
    nonisolated static func writeTemporaryFile(_ file: ExportFile) throws -> URL {
        let url = FileManager.default.temporaryDirectory.appending(path: file.fileName)
        try file.toNSData().write(to: url, options: [.atomic, .completeFileProtection])
        return url
    }

    isolated deinit { store.close() }
}
