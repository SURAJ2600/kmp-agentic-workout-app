import Security
import Shared
import Testing

/// The shared Keychain-backed SecureStore against the real Keychain. Runs hosted in the app because unhosted
/// Kotlin/Native tests get no Keychain (-25291). Uses its own service name, so app data is never touched.
/// An unsigned build (`CODE_SIGNING_ALLOWED=NO`) has no Keychain entitlement (-34018), so the suite skips itself
/// there; build with `CODE_SIGN_IDENTITY=-` ("Sign to Run Locally") to run it.
@Suite(.serialized, .enabled(if: keychainAvailable(), "unsigned build: no Keychain entitlement (-34018)"))
struct KeychainSecureStoreTests {
    private let store = KeychainSecureStoreKt.keychainSecureStore(service: "app.yeahbuddy.secure.test")

    @Test func given_written_then_readBack_andOverwriteWins() async throws {
        try await store.clearAll()
        try await store.write(key: SecureKeys.shared.INSTALL_ID, value: "install-1")
        try await store.write(key: SecureKeys.shared.INSTALL_ID, value: "install-2")

        let value = try await store.read(key: SecureKeys.shared.INSTALL_ID)

        #expect(value == "install-2")
        try await store.clearAll()
    }

    @Test func given_userAndInstallValues_when_clearUserScoped_then_installIdStays() async throws {
        try await store.clearAll()
        try await store.write(key: SecureKeys.shared.INSTALL_ID, value: "install-1")
        try await store.write(key: SecureKeys.shared.user(name: "x"), value: "y")

        try await store.clearUserScoped()

        #expect(try await store.read(key: SecureKeys.shared.INSTALL_ID) == "install-1")
        #expect(try await store.read(key: SecureKeys.shared.user(name: "x")) == nil)
        try await store.clearAll()
    }

    @Test func given_deleted_then_nil() async throws {
        try await store.write(key: "k", value: "v")

        try await store.delete(key: "k")

        #expect(try await store.read(key: "k") == nil)
    }
}

/// True when this process may use the Keychain (a signed build; ad-hoc signing is enough on the simulator).
private func keychainAvailable() -> Bool {
    let query: [String: Any] = [
        kSecClass as String: kSecClassGenericPassword,
        kSecAttrService as String: "app.yeahbuddy.secure.probe",
        kSecMatchLimit as String: kSecMatchLimitOne,
    ]
    return SecItemCopyMatching(query as CFDictionary, nil) != errSecMissingEntitlement
}
