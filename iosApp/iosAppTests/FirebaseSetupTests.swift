// Which builds get Firebase and the emulator, and which builds may use the fake Google/Apple sheet.
import Foundation
import Shared
import Testing
@testable import YeahBuddy

@MainActor
struct FirebaseSetupTests {
    private let devInfo: [String: Any] = ["FirebaseProjectId": "demo-yeahbuddy", "AuthEmulatorHost": "localhost:9099"]

    @Test func given_devValues_then_demoProjectOnTheEmulator() {
        let settings = FirebaseSettings.fromInfoDictionary(devInfo)

        #expect(settings == FirebaseSettings(
            projectId: "demo-yeahbuddy",
            emulator: .init(host: "localhost", port: 9099)
        ))
    }

    @Test(arguments: ["", "  ", nil])
    func given_blankProject_then_noFirebase(projectId: String?) {
        let info: [String: Any] = projectId
            .map { ["FirebaseProjectId": $0, "AuthEmulatorHost": "localhost:9099"] } ?? [:]

        #expect(FirebaseSettings.fromInfoDictionary(info) == nil)
    }

    @Test func given_realProjectWithEmulatorHost_then_emulatorIgnored() {
        let settings = FirebaseSettings.fromInfoDictionary([
            "FirebaseProjectId": "yeahbuddy-prod",
            "AuthEmulatorHost": "localhost:9099",
        ])

        #expect(settings?.emulator == nil)
        #expect(FirebaseSetup.configure(settings) == false) // real options only arrive with M19
    }

    @Test(arguments: ["localhost", "localhost:", ":9099", "localhost:port", ""])
    func given_badEmulatorHost_then_noEmulator(host: String) {
        let settings = FirebaseSettings.fromInfoDictionary(["FirebaseProjectId": "demo-x", "AuthEmulatorHost": host])

        #expect(settings?.emulator == nil)
    }

    @Test func given_thisDevBuild_then_infoPlistHasTheEmulator() {
        let settings = FirebaseSettings.fromInfoDictionary(Bundle.main.infoDictionary ?? [:])

        #expect(settings?.projectId == "demo-yeahbuddy")
        #expect(settings?.emulator == .init(host: "localhost", port: 9099))
    }

    @Test(arguments: [EnvName.staging, .prod])
    func given_notDev_then_fakeIdpUnavailable(name: EnvName) {
        let idp = IdpBridges.make(env: env(name), firebase: FirebaseSettings.fromInfoDictionary(devInfo))

        #expect(idp.prompt == nil)
        #expect(idp.bridge is UnavailableIdpBridge)
    }

    @Test func given_devWithoutEmulator_then_fakeIdpUnavailable() {
        let idp = IdpBridges.make(env: env(.dev), firebase: nil)

        #expect(idp.bridge is UnavailableIdpBridge)
    }

    @Test func given_devWithEmulator_then_fakeIdpAsksTheSheet() async throws {
        let idp = IdpBridges.make(env: env(.dev), firebase: FirebaseSettings.fromInfoDictionary(devInfo))
        let prompt = try #require(idp.prompt)
        var result: IdpResult?

        idp.bridge.credential(provider: .apple) { result = $0 }
        await waitUntil { prompt.request != nil }
        prompt.choose(email: " Sam@Example.test ")

        let credential = (result as? IdpResultOk)?.credential
        #expect(credential?.provider == .apple)
        #expect(credential?
            .idToken == #"{"email":"sam@example.test","email_verified":true,"sub":"apple-b2bfa4c94d77de96e573"}"#)
        #expect(prompt.request == nil)
    }

    @Test func fakeIdToken_subMatchesAndroid() throws {
        // The same fixed value is asserted in Android's FakeIdpCredentialSourceTest: one emulator account on both.
        let token = FakeIdToken.make(provider: .google, email: " Sam@Example.test ")
        let claims = try #require(JSONSerialization.jsonObject(with: Data(token.utf8)) as? [String: Any])

        #expect(claims["sub"] as? String == "google-b2bfa4c94d77de96e573")
        #expect(claims["email"] as? String == "sam@example.test")
    }

    @Test func given_sheetCancelled_then_cancelled() {
        let prompt = EmulatorAccountPrompt()
        var result: IdpResult?

        prompt.ask(.google) { result = $0 }
        prompt.cancel()

        #expect(result is IdpResultCancelled)
        #expect(prompt.request == nil)
    }

    @Test func given_unavailableBridge_then_unavailable() {
        var result: IdpResult?

        UnavailableIdpBridge().credential(provider: .google) { result = $0 }

        #expect(result is IdpResultUnavailable)
    }

    private func env(_ name: EnvName) -> AppEnvironment {
        AppEnvironment(name: name, fallbackApiBaseUrl: "", sentryDsn: "", appVersion: "1")
    }
}
