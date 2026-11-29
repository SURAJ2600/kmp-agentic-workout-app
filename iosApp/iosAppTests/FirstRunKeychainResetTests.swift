// The iOS Keychain survives an uninstall: the first start of an install must sign out and wipe SecureStore once.
import Foundation
import Security
import Shared
import Testing
@testable import YeahBuddy

struct FirstRunKeychainResetTests {
    /// Records the calls, in order.
    final class Recorder {
        var done = false
        var calls: [String] = []
        var clearFails = false

        var reset: FirstRunKeychainReset {
            FirstRunKeychainReset(
                isDone: { self.done },
                markDone: { self.calls.append("markDone"); self.done = true },
                signOut: { self.calls.append("signOut") },
                clearAll: {
                    self.calls.append("clearAll")
                    if self.clearFails {
                        throw URLError(.cannotWriteToFile)
                    }
                }
            )
        }
    }

    @Test func given_firstRun_then_signsOutThenWipesThenMarksDone() {
        let recorder = Recorder()

        let didReset = recorder.reset.runIfNeeded()

        #expect(didReset)
        #expect(recorder.calls == ["signOut", "clearAll", "markDone"])
    }

    @Test func given_secondRun_then_nothingHappens() {
        let recorder = Recorder()
        recorder.reset.runIfNeeded()
        recorder.calls = []

        let didReset = recorder.reset.runIfNeeded()

        #expect(!didReset)
        #expect(recorder.calls.isEmpty)
    }

    @Test func given_wipeFails_then_flagStaysUnsetSoNextStartRetries() {
        let recorder = Recorder()
        recorder.clearFails = true

        recorder.reset.runIfNeeded()

        #expect(!recorder.done)
        #expect(recorder.calls == ["signOut", "clearAll"])
    }

    @Test func given_liveReset_then_usesTheSharedFirstRunKey() throws {
        let defaults = try #require(UserDefaults(suiteName: "first-run-test"))
        defaults.removePersistentDomain(forName: "first-run-test")
        let reset = FirstRunKeychainReset.live(firebaseConfigured: false, defaults: defaults)

        #expect(!reset.isDone())
        reset.markDone()

        #expect(defaults.bool(forKey: "first_run_done")) // AppSettings.FIRST_RUN_DONE in the shared code
        defaults.removePersistentDomain(forName: "first-run-test")
    }

    /// The live wipe must remove what the shared Kotlin store wrote (same Keychain item shape), and only its service.
    @Test(.enabled(if: canUseKeychain(), "unsigned build: no Keychain entitlement (-34018)"))
    func given_valuesInTheSharedStore_when_liveWipe_then_goneAndOtherServicesKept() async throws {
        let service = "app.yeahbuddy.secure.first-run-test"
        let store = KeychainSecureStoreKt.keychainSecureStore(service: service)
        let other = KeychainSecureStoreKt.keychainSecureStore(service: service + ".other")
        try await store.write(key: SecureKeys.shared.INSTALL_ID, value: "old-install")
        try await store.write(key: SecureKeys.shared.user(name: "x"), value: "y")
        try await other.write(key: "k", value: "keep")

        try FirstRunKeychainReset.deleteKeychainItems(service: service)

        #expect(try await store.read(key: SecureKeys.shared.INSTALL_ID) == nil)
        #expect(try await store.read(key: SecureKeys.shared.user(name: "x")) == nil)
        #expect(try await other.read(key: "k") == "keep")
        try FirstRunKeychainReset.deleteKeychainItems(service: service + ".other")
        try FirstRunKeychainReset.deleteKeychainItems(service: service) // nothing left: still fine
    }
}

private func canUseKeychain() -> Bool {
    let query: [String: Any] = [
        kSecClass as String: kSecClassGenericPassword,
        kSecAttrService as String: "app.yeahbuddy.secure.probe",
        kSecMatchLimit as String: kSecMatchLimitOne,
    ]
    return SecItemCopyMatching(query as CFDictionary, nil) != errSecMissingEntitlement
}
