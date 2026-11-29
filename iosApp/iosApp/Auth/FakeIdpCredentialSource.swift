// Where "Continue with Google / Apple" gets its credential. Real Google Sign-In and Sign in with Apple need client
// IDs and an Apple team (M19), so dev builds ask an "Emulator account" sheet for an email and hand Firebase a fake,
// unsigned ID token that only the local Auth emulator accepts. Staging/prod get UnavailableIdpBridge.
// The fake code is compiled into Debug builds only (#if DEBUG) AND used only when the environment is dev with the
// emulator on, so it can't reach a release build. Android twin: androidApp/src/dev/.../FakeIdpCredentialSource.kt.
import CryptoKit
import Foundation
import Observation
import Shared
import SwiftUI

/// Every provider unavailable (staging/prod until M19): the shared AuthStore shows "sign-in unavailable".
final class UnavailableIdpBridge: NSObject, IosIdpBridge {
    func credential(provider _: IdpProvider, completion: @escaping (IdpResult) -> Void) {
        completion(IdpResultUnavailable.shared)
    }
}

enum IdpBridges {
    /// The Google/Apple source for this build. `prompt` is non-nil only when the fake (dev) source is in use;
    /// the root view shows its sheet.
    @MainActor
    static func make(
        env: AppEnvironment,
        firebase: FirebaseSettings?
    ) -> (bridge: IosIdpBridge, prompt: EmulatorAccountPrompt?) {
        #if DEBUG
            if env.name == .dev, firebase?.emulator != nil {
                let prompt = EmulatorAccountPrompt()
                return (FakeIdpBridge(prompt: prompt), prompt)
            }
        #endif
        return (UnavailableIdpBridge(), nil)
    }
}

/// A pending "Emulator account" question. Lives in release builds too (as a type only) so RootView compiles the
/// same in every configuration; it is only ever created by the DEBUG-only code below.
@MainActor
@Observable
final class EmulatorAccountPrompt {
    struct Request: Identifiable {
        let id = UUID()
        let provider: IdpProvider
        fileprivate let complete: (IdpResult) -> Void
    }

    /// Drives `.sheet(item:)`.
    var request: Request?

    /// Shows the sheet. A request still open (shouldn't happen: the store ignores double taps) is cancelled first.
    func ask(_ provider: IdpProvider, complete: @escaping (IdpResult) -> Void) {
        request?.complete(IdpResultCancelled.shared)
        request = Request(provider: provider, complete: complete)
    }

    func choose(email: String) {
        guard let request else { return }
        self.request = nil
        #if DEBUG
            let credential = IdpCredential(
                provider: request.provider,
                idToken: FakeIdToken.make(provider: request.provider, email: email),
                rawNonce: nil,
                accessToken: nil,
                platformCredential: nil
            )
            request.complete(IdpResultOk(credential: credential))
        #else
            request.complete(IdpResultUnavailable.shared)
        #endif
    }

    /// Sheet closed without choosing (Cancel or swipe down).
    func cancel() {
        guard let request else { return }
        self.request = nil
        request.complete(IdpResultCancelled.shared)
    }
}

#if DEBUG
    /// The fake IdP: asks the prompt, which the root view shows as a sheet.
    final class FakeIdpBridge: NSObject, IosIdpBridge {
        private let prompt: EmulatorAccountPrompt

        init(prompt: EmulatorAccountPrompt) {
            self.prompt = prompt
        }

        func credential(provider: IdpProvider, completion: @escaping (IdpResult) -> Void) {
            // Kotlin calls from its main dispatcher; the box carries the (non-Sendable) Kotlin callback to the
            // main actor.
            let box = CallbackBox(completion)
            Task { @MainActor [prompt] in prompt.ask(provider) { box.call($0) } }
        }
    }

    private final class CallbackBox: @unchecked Sendable {
        let call: (IdpResult) -> Void
        init(_ call: @escaping (IdpResult) -> Void) {
            self.call = call
        }
    }

    /// The Auth emulator accepts a plain-JSON (unsigned) ID token for google.com and apple.com sign-in.
    /// `sub` comes from the email, so the same email is the same Google/Apple account (lets you test "already in use").
    /// Same formula as Android's `fakeIdToken`: `<provider>-` + the first 10 bytes of SHA-256(email) in hex, so an
    /// emulator account made on one phone is the same account on the other.
    enum FakeIdToken {
        static func make(provider: IdpProvider, email: String) -> String {
            let email = email.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
            let claims: [String: Any] = [
                "sub": sub(provider: provider, email: email),
                "email": email,
                "email_verified": true,
            ]
            let data = (try? JSONSerialization.data(withJSONObject: claims, options: [.sortedKeys])) ?? Data()
            return String(bytes: data, encoding: .utf8) ?? "{}"
        }

        /// The provider's user id for an already trimmed, lower-cased email.
        static func sub(provider: IdpProvider, email: String) -> String {
            let digest = SHA256.hash(data: Data(email.utf8)).prefix(subBytes)
            return "\(provider.name.lowercased())-" + digest.map { String(format: "%02x", $0) }.joined()
        }

        private static let subBytes = 10
    }

    /// Dev-only "Emulator account" sheet: pick the fake Google/Apple account to sign in with.
    struct EmulatorAccountSheet: View {
        let provider: IdpProvider
        let onContinue: (String) -> Void
        let onCancel: () -> Void
        @State private var email = "user-\(Int.random(in: 1000 ... 9999))@example.test"

        var body: some View {
            NavigationStack {
                Form {
                    Section {
                        TextField("Email", text: $email)
                            .textContentType(.emailAddress)
                            .keyboardType(.emailAddress)
                            .textInputAutocapitalization(.never)
                            .autocorrectionDisabled()
                            .accessibilityIdentifier(TestIds.shared.EMULATOR_ACCOUNT_EMAIL)
                    } footer: {
                        Text(
                            "Dev build: a fake \(providerName) account on the Auth emulator. Same email, same account."
                        )
                    }
                }
                .navigationTitle("Emulator account")
                .navigationBarTitleDisplayMode(.inline)
                .toolbar {
                    ToolbarItem(placement: .cancellationAction) {
                        Button("Cancel", action: onCancel)
                    }
                    ToolbarItem(placement: .confirmationAction) {
                        Button("Continue") { onContinue(email) }
                            .disabled(!email.contains("@"))
                            .accessibilityIdentifier(TestIds.shared.EMULATOR_ACCOUNT_CONTINUE)
                    }
                }
            }
            .presentationDetents([.medium])
        }

        private var providerName: String {
            provider == .apple ? "Apple" : "Google"
        }
    }
#endif
