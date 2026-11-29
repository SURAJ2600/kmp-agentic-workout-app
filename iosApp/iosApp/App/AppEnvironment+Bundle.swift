// Builds the shared AppEnvironment from Info.plist, whose values come from Config/<Env>.xcconfig
// (iOS's version of Android's BuildConfig fields per flavor).
import Foundation
import Shared

extension AppEnvironment {
    /// Reads `AppEnvironment`, `ApiBaseUrl`, `SentryDsn` and the app version from an Info.plist dictionary.
    /// An unknown or missing environment name counts as prod: the safe choice, because prod hides debug info.
    static func fromInfoDictionary(_ info: [String: Any]) -> AppEnvironment {
        AppEnvironment(
            name: (info["AppEnvironment"] as? String).flatMap { EnvName.companion.fromKey(key: $0) } ?? .prod,
            fallbackApiBaseUrl: info["ApiBaseUrl"] as? String ?? "",
            sentryDsn: info["SentryDsn"] as? String ?? "",
            appVersion: info["CFBundleShortVersionString"] as? String ?? "0"
        )
    }
}
