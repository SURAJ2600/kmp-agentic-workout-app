// The iOS half of the shared AuthGateway: the shared IosAuthGateway calls this class, which calls the Firebase iOS
// SDK and turns its results and errors into the shared AuthOutcome. Callback style, like Firebase's own iOS API
// (Swift can't reliably implement Kotlin `suspend` functions); the Kotlin side turns each callback into a suspend
// call. Android twin: androidApp's FirebaseAuthGateway.
import FirebaseAuth
import Foundation
import Shared

final class FirebaseAuthBridge: NSObject, IosAuthBridge {
    private var auth: Auth {
        Auth.auth()
    }

    func currentUser() -> AuthUser? {
        auth.currentUser.map(Self.authUser)
    }

    func signInAnonymously(completion: @escaping (AuthOutcome) -> Void) {
        auth.signInAnonymously { result, error in completion(Self.outcome(result, error, provider: nil)) }
    }

    func linkWithEmail(email: String, password: String, completion: @escaping (AuthOutcome) -> Void) {
        guard let user = auth.currentUser else { return completion(AuthOutcomeFailed(reason: "no user to link")) }
        let credential = EmailAuthProvider.credential(withEmail: email, password: password)
        user.link(with: credential) { result, error in completion(Self.outcome(result, error, provider: nil)) }
    }

    func signInWithEmail(email: String, password: String, completion: @escaping (AuthOutcome) -> Void) {
        auth.signIn(withEmail: email, password: password) { result, error in
            completion(Self.outcome(result, error, provider: nil))
        }
    }

    func linkWithIdp(credential: IdpCredential, completion: @escaping (AuthOutcome) -> Void) {
        guard let user = auth.currentUser else { return completion(AuthOutcomeFailed(reason: "no user to link")) }
        guard let firebaseCredential = Self.firebaseCredential(credential) else {
            return completion(AuthOutcomeFailed(reason: "credential without token"))
        }
        user.link(with: firebaseCredential) { result, error in
            completion(Self.outcome(result, error, provider: credential.provider))
        }
    }

    func signInWithIdp(credential: IdpCredential, completion: @escaping (AuthOutcome) -> Void) {
        guard let firebaseCredential = Self.firebaseCredential(credential) else {
            return completion(AuthOutcomeFailed(reason: "credential without token"))
        }
        auth.signIn(with: firebaseCredential) { result, error in
            completion(Self.outcome(result, error, provider: credential.provider))
        }
    }

    func idToken(forceRefresh: Bool, completion: @escaping (IosIdToken) -> Void) {
        guard let user = auth.currentUser else { return completion(IosIdToken(token: nil, isOffline: false)) }
        user.getIDTokenForcingRefresh(forceRefresh) { token, error in
            completion(IosIdToken(token: token, isOffline: error.map(Self.isNetworkError) ?? false))
        }
    }

    func signOut() {
        try? auth.signOut() // only fails if the Keychain can't be written; the next start's check signs out again
    }

    // MARK: - Mapping (static so tests can drive it without Firebase)

    static func authUser(_ user: FirebaseAuth.User) -> AuthUser {
        AuthUser.companion.fromFirebase(
            uid: user.uid,
            email: user.email,
            providerIds: user.providerData.map(\.providerID)
        )
    }

    private static func outcome(
        _ result: AuthDataResult?,
        _ error: Swift.Error?,
        provider: IdpProvider?
    ) -> AuthOutcome {
        if let error {
            return outcome(for: error, provider: provider)
        }
        guard let user = result?.user else { return AuthOutcomeFailed(reason: "no user and no error") }
        return AuthOutcomeSuccess(user: authUser(user))
    }

    /// Firebase error → what the shared AuthStore understands. [provider] is the Google/Apple provider being
    /// linked or signed in with (nil for email and guest calls).
    static func outcome(for error: Swift.Error, provider: IdpProvider?) -> AuthOutcome {
        let nsError = error as NSError
        guard nsError.domain == AuthErrorDomain, let code = AuthErrorCode(rawValue: nsError.code) else {
            return AuthOutcomeFailed(reason: "\(nsError.domain)/\(nsError.code)")
        }
        switch code {
        case .credentialAlreadyInUse:
            // The "updated credential" lets the user switch to the account that owns this Google/Apple login.
            guard let provider, let updated = nsError.userInfo[AuthErrorUserInfoUpdatedCredentialKey] as? AuthCredential
            else { return AuthOutcomeFailed(reason: "credential in use without updated credential") }
            return AuthOutcomeCredentialInUse(
                credential: IdpCredential(
                    provider: provider, idToken: nil, rawNonce: nil, accessToken: nil, platformCredential: updated
                )
            )
        case .emailAlreadyInUse:
            return AuthOutcomeEmailInUse.shared
        case .wrongPassword, .invalidCredential, .userNotFound, .invalidEmail:
            // Email-enumeration protection: Firebase can't (and we don't) say which of the two was wrong.
            return AuthOutcomeInvalidCredentials.shared
        case .weakPassword:
            return AuthOutcomeWeakPassword.shared
        case .accountExistsWithDifferentCredential:
            return AuthOutcomeAccountExistsWithDifferentCredential.shared
        case .networkError:
            return AuthOutcomeOffline.shared
        case .webContextCancelled:
            return AuthOutcomeCancelled.shared
        default:
            return AuthOutcomeFailed(reason: "auth/\(nsError.code)")
        }
    }

    private static func isNetworkError(_ error: Swift.Error) -> Bool {
        let nsError = error as NSError
        return nsError.domain == AuthErrorDomain && nsError.code == AuthErrorCode.networkError.rawValue
    }

    /// The SDK credential for a shared IdpCredential: the collision's own credential if it carries one, otherwise
    /// built from the provider's ID token (in dev, the emulator's fake JSON token).
    static func firebaseCredential(_ credential: IdpCredential) -> AuthCredential? {
        if let sdkCredential = credential.platformCredential as? AuthCredential {
            return sdkCredential
        }
        guard let idToken = credential.idToken else { return nil }
        switch credential.provider {
        case .google:
            return GoogleAuthProvider.credential(withIDToken: idToken, accessToken: credential.accessToken ?? "")
        case .apple:
            return OAuthProvider.appleCredential(withIDToken: idToken, rawNonce: credential.rawNonce, fullName: nil)
        }
    }
}
