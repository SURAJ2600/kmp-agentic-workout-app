import Foundation
import Shared
import Testing
@testable import YeahBuddy

struct AppEnvironmentTests {
    @Test(arguments: [("dev", EnvName.dev), ("staging", EnvName.staging), ("prod", EnvName.prod)])
    func given_envKey_then_matchingEnvironment(key: String, expected: EnvName) {
        let env = AppEnvironment.fromInfoDictionary(["AppEnvironment": key])

        #expect(env.name == expected)
    }

    @Test(arguments: [nil, "", "Dev", "production", "$(APP_ENV)"])
    func given_unknownEnvKey_then_prodSoDebugInfoStaysHidden(key: String?) {
        let info: [String: Any] = key.map { ["AppEnvironment": $0] } ?? [:]

        let env = AppEnvironment.fromInfoDictionary(info)

        #expect(env.name == .prod)
        #expect(env.showsServerVersion == false)
    }

    @Test func given_infoValues_then_copiedIntoTheEnvironment() {
        let env = AppEnvironment.fromInfoDictionary([
            "AppEnvironment": "staging",
            "ApiBaseUrl": "https://api-staging.example.invalid/",
            "SentryDsn": "https://key@sentry.example.invalid/1",
            "CFBundleShortVersionString": "1.4.0",
        ])

        #expect(env.fallbackApiBaseUrl == "https://api-staging.example.invalid/")
        #expect(env.sentryDsn == "https://key@sentry.example.invalid/1")
        #expect(env.appVersion == "1.4.0")
        #expect(env.showsServerVersion)
    }

    @Test func given_debugTestHost_then_bundleSaysDevWithLocalhostAndNoDsn() {
        // The tests run inside the Debug (dev) app, so this checks Config/Dev.xcconfig → Info.plist wiring.
        let env = AppEnvironment.fromInfoDictionary(Bundle.main.infoDictionary ?? [:])

        #expect(env.name == .dev)
        #expect(env.fallbackApiBaseUrl == "http://localhost:8080/")
        #expect(env.sentryDsn.isEmpty)
        #expect(Bundle.main.bundleIdentifier == "app.yeahbuddy.dev")
    }
}
