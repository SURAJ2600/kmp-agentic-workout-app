// Firebase error → shared AuthOutcome. Security-relevant: a wrong mapping could show "use Google" for a wrong
// password (email enumeration) or lose the collision's credential, so every case is pinned here.
import FirebaseAuth
import Foundation
import Shared
import Testing
@testable import YeahBuddy

struct FirebaseAuthBridgeTests {
    private func authError(_ code: AuthErrorCode, userInfo: [String: Any] = [:]) -> NSError {
        NSError(domain: AuthErrorDomain, code: code.rawValue, userInfo: userInfo)
    }

    @Test func given_credentialInUseWithUpdatedCredential_then_switchCarriesThatCredential() throws {
        let updated = GoogleAuthProvider.credential(withIDToken: "updated", accessToken: "")
        let error = authError(.credentialAlreadyInUse, userInfo: [AuthErrorUserInfoUpdatedCredentialKey: updated])

        let outcome = FirebaseAuthBridge.outcome(for: error, provider: .google)

        let inUse = try #require(outcome as? AuthOutcomeCredentialInUse)
        #expect(inUse.credential.provider == .google)
        #expect((inUse.credential.platformCredential as? AuthCredential) === updated)
        #expect(FirebaseAuthBridge.firebaseCredential(inUse.credential) === updated)
    }

    @Test func given_credentialInUseWithoutUpdatedCredential_then_failed() {
        let outcome = FirebaseAuthBridge.outcome(for: authError(.credentialAlreadyInUse), provider: .apple)

        #expect(outcome is AuthOutcomeFailed)
    }

    @Test(arguments: [AuthErrorCode.wrongPassword, .invalidCredential, .userNotFound, .invalidEmail])
    func given_badEmailOrPassword_then_genericInvalidCredentials(code: AuthErrorCode) {
        #expect(FirebaseAuthBridge.outcome(for: authError(code), provider: nil) is AuthOutcomeInvalidCredentials)
    }

    @Test func given_otherCodes_then_matchingOutcome() {
        #expect(FirebaseAuthBridge.outcome(for: authError(.emailAlreadyInUse), provider: nil) is AuthOutcomeEmailInUse)
        #expect(FirebaseAuthBridge.outcome(for: authError(.weakPassword), provider: nil) is AuthOutcomeWeakPassword)
        #expect(
            FirebaseAuthBridge.outcome(for: authError(.accountExistsWithDifferentCredential), provider: .google)
                is AuthOutcomeAccountExistsWithDifferentCredential
        )
        #expect(FirebaseAuthBridge.outcome(for: authError(.networkError), provider: nil) is AuthOutcomeOffline)
        #expect(FirebaseAuthBridge.outcome(
            for: authError(.webContextCancelled),
            provider: .apple
        ) is AuthOutcomeCancelled)
    }

    @Test func given_unknownCodeOrForeignError_then_failedWithReasonForLogs() throws {
        let tooMany = try #require(
            FirebaseAuthBridge.outcome(for: authError(.tooManyRequests), provider: nil) as? AuthOutcomeFailed
        )
        #expect(tooMany.reason == "auth/\(AuthErrorCode.tooManyRequests.rawValue)")

        let foreign = FirebaseAuthBridge.outcome(for: URLError(.notConnectedToInternet), provider: nil)
        #expect(foreign is AuthOutcomeFailed)
    }

    @Test func given_idTokenCredential_then_providerCredentialBuilt() throws {
        let google = IdpCredential(
            provider: .google,
            idToken: "{}",
            rawNonce: nil,
            accessToken: nil,
            platformCredential: nil
        )
        let apple = IdpCredential(
            provider: .apple,
            idToken: "{}",
            rawNonce: nil,
            accessToken: nil,
            platformCredential: nil
        )
        let empty = IdpCredential(
            provider: .apple,
            idToken: nil,
            rawNonce: nil,
            accessToken: nil,
            platformCredential: nil
        )

        #expect(try #require(FirebaseAuthBridge.firebaseCredential(google)).provider == "google.com")
        #expect(try #require(FirebaseAuthBridge.firebaseCredential(apple)).provider == "apple.com")
        #expect(FirebaseAuthBridge.firebaseCredential(empty) == nil)
    }
}
