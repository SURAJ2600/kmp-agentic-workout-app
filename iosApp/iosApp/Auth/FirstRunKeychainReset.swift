// The iOS Keychain survives deleting the app, but UserDefaults doesn't. Without this, a reinstall would come back
// signed in to the old Firebase account (Firebase keeps its user in the Keychain) and with the old install ID.
// So on the first start of an install (no "first run done" flag in UserDefaults yet) we sign out of Firebase and
// wipe our SecureStore, then set the flag. Maestro's clearState also leaves the Keychain alone, so E2E relies on it.
// Synchronous on purpose: it runs in the app's init, after Firebase is configured and BEFORE Koin starts, so the
// shared SessionStore can never read the old user first. Android has no such problem: uninstall deletes the
// app's Keystore keys.
import FirebaseAuth
import Foundation
import Security

struct FirstRunKeychainReset {
    /// True once a previous start finished the reset.
    let isDone: () -> Bool
    let markDone: () -> Void
    /// Forgets the Firebase user (its tokens live in the Keychain).
    let signOut: () -> Void
    /// Deletes every SecureStore value (install ID, user values).
    let clearAll: () throws -> Void

    /// Returns true if it reset (first run). If wiping fails the flag stays unset, so the next start tries again.
    @discardableResult
    func runIfNeeded() -> Bool {
        guard !isDone() else { return false }
        signOut()
        do {
            try clearAll()
        } catch {
            return true // signed out already; leave the flag unset so the wipe is retried next start
        }
        markDone()
        return true
    }
}

extension FirstRunKeychainReset {
    /// Same key and store as the shared `AppSettings.firstRunDone` (NSUserDefaultsSettings on standard defaults).
    static let firstRunDoneKey = "first_run_done"
    /// The shared SecureStore's Keychain service (`KEYCHAIN_SERVICE` in KeychainSecureStore.kt).
    static let secureStoreService = "app.yeahbuddy.secure"

    struct KeychainError: Error {
        let status: OSStatus
    }

    /// The real thing: UserDefaults flag, Firebase sign-out (only if Firebase is configured), shared Keychain store.
    static func live(
        firebaseConfigured: Bool,
        defaults: UserDefaults = .standard,
        service: String = secureStoreService
    ) -> FirstRunKeychainReset {
        FirstRunKeychainReset(
            isDone: { defaults.bool(forKey: firstRunDoneKey) },
            markDone: { defaults.set(true, forKey: firstRunDoneKey) },
            signOut: {
                guard firebaseConfigured else { return }
                try? Auth.auth().signOut() // nobody signed in is fine too
            },
            clearAll: { try deleteKeychainItems(service: service) }
        )
    }

    /// The shared store (KeychainSettings) keeps each value as a generic-password item under its service, so one
    /// delete by service removes them all. Done here rather than through the suspend `SecureStore.clearAll()`
    /// so it can finish before Koin starts.
    static func deleteKeychainItems(service: String) throws {
        let query: [String: Any] = [kSecClass as String: kSecClassGenericPassword, kSecAttrService as String: service]
        let status = SecItemDelete(query as CFDictionary)
        guard status == errSecSuccess || status == errSecItemNotFound else { throw KeychainError(status: status) }
    }
}
