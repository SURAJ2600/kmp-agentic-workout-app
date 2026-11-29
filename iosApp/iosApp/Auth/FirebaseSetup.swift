// Starts Firebase for this build, from Info.plist values that come from Config/<Env>.xcconfig.
// Dev: project "demo-yeahbuddy" on the local Auth emulator. Staging/prod: blank until M19, so Firebase is never
// configured there and the app runs without sign-in (UnavailableAuthGateway in the shared code).
// No GoogleService-Info.plist: the options are built in code with clearly fake values, which the emulator accepts.
import FirebaseAuth
import FirebaseCore
import Foundation

/// Where Firebase Auth lives for this build, or nil when this build has no Firebase project.
struct FirebaseSettings: Equatable {
    let projectId: String
    /// Host and port of the Auth emulator (dev only).
    let emulator: Emulator?

    struct Emulator: Equatable {
        let host: String
        let port: Int
    }

    /// Reads `FirebaseProjectId` and `AuthEmulatorHost` ("localhost:9099"). Blank project id = no Firebase.
    /// A project that isn't "demo-*" never gets an emulator (the same guard the server has: a real project must
    /// never trust the emulator's unsigned tokens).
    static func fromInfoDictionary(_ info: [String: Any]) -> FirebaseSettings? {
        let projectId = (info["FirebaseProjectId"] as? String ?? "").trimmingCharacters(in: .whitespaces)
        guard !projectId.isEmpty else { return nil }
        let isDemo = projectId.hasPrefix("demo-")
        return FirebaseSettings(projectId: projectId, emulator: isDemo ? emulator(info["AuthEmulatorHost"]) : nil)
    }

    private static func emulator(_ value: Any?) -> Emulator? {
        let parts = (value as? String ?? "").split(separator: ":")
        guard parts.count == 2, let port = Int(parts[1]), !parts[0].isEmpty else { return nil }
        return Emulator(host: String(parts[0]), port: port)
    }
}

enum FirebaseSetup {
    // Fake on purpose: the Auth emulator ignores the API key and app id. Deliberately not shaped like a real key
    // ("AIza…") so secret scanners and people never mistake it for one. A real project brings real values (M19).
    private static let fakeApiKey = "demo-local-emulator-key"
    private static let fakeAppId = "1:000000000000:ios:0000000000000000"
    private static let fakeSenderId = "000000000000"

    /// Configures Firebase once (call before anything touches `Auth.auth()`). Returns false when there's nothing
    /// to configure (staging/prod before M19) or when the settings aren't usable.
    @MainActor
    static func configure(_ settings: FirebaseSettings?) -> Bool {
        // A real project needs real options from its GoogleService-Info.plist (M19); until then only the emulator.
        guard let settings, let emulator = settings.emulator else { return false }
        if FirebaseApp.app() == nil {
            let options = FirebaseOptions(googleAppID: fakeAppId, gcmSenderID: fakeSenderId)
            options.apiKey = fakeApiKey
            options.projectID = settings.projectId
            options.bundleID = Bundle.main.bundleIdentifier ?? "app.yeahbuddy.dev"
            FirebaseApp.configure(options: options)
            Auth.auth().useEmulator(withHost: emulator.host, port: emulator.port)
        }
        return true
    }
}
