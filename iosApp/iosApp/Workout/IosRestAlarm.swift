// The rest timer's lock-screen alert (the shared RestAlarm, s-rest-timer): one local notification with the fixed id
// "rest-timer". Shared code decides when (the rest end lives in the DB); this only asks iOS for the alert. Scheduling
// again replaces the pending one (±15 s), cancel removes it (Skip, un-tick, finish, discard). Like Android's
// AlarmManager + NotificationManager pair, but iOS fires the alert itself, even when the app is suspended. Tapping
// the alert opens the session (onTapped; Android does the same through OpenSessionRequests).
// Permission is NOT asked here: the app asks after the first finished workout (s-notif-prompt). Until then add()
// fails quietly and the in-app countdown is all the user gets. Time Sensitive (breaks through Focus) needs an
// entitlement: M19.
import AudioToolbox
import Shared
import UIKit
import UserNotifications

/// What IosRestAlarm needs from UNUserNotificationCenter, so tests can use a fake (the real centre can't be built).
protocol RestNotificationCenter: AnyObject, Sendable {
    /// Adds the request; one with the same id replaces the pending one.
    func add(_ request: UNNotificationRequest)
    func removePending(withIdentifiers ids: [String])
    func removeDelivered(withIdentifiers ids: [String])
}

/// The real centre. UNUserNotificationCenter is thread-safe, so the wrapper is too.
final class SystemRestNotificationCenter: RestNotificationCenter, @unchecked Sendable {
    private let center: UNUserNotificationCenter

    init(center: UNUserNotificationCenter = .current()) {
        self.center = center
    }

    func add(_ request: UNNotificationRequest) {
        center.add(request) { _ in } // denied or not asked yet: no alert, no error for the user
    }

    func removePending(withIdentifiers ids: [String]) {
        center.removePendingNotificationRequests(withIdentifiers: ids)
    }

    func removeDelivered(withIdentifiers ids: [String]) {
        center.removeDeliveredNotifications(withIdentifiers: ids)
    }
}

final class IosRestAlarm: NSObject, RestAlarm, UNUserNotificationCenterDelegate, @unchecked Sendable {
    static let requestId = "rest-timer"

    private let center: any RestNotificationCenter
    private let now: @Sendable () -> Date
    /// Runs when the alert arrives while the app is open (a haptic: the banner alone is easy to miss mid-set).
    private let onPresentedInApp: @Sendable @MainActor () -> Void
    /// Runs when the user taps the rest alert. The app sets it once its ActiveWorkoutModel exists (after Koin).
    @MainActor var onTapped: (@MainActor () -> Void)?

    init(
        center: any RestNotificationCenter = SystemRestNotificationCenter(),
        now: @escaping @Sendable () -> Date = { Date() },
        onPresentedInApp: @escaping @Sendable @MainActor () -> Void = { IosRestAlarm.restDoneHaptic() }
    ) {
        self.center = center
        self.now = now
        self.onPresentedInApp = onPresentedInApp
    }

    // MARK: RestAlarm (called by the shared ActiveWorkoutStore)

    func schedule(endsAtMs: Int64, title: String, body: String) {
        let seconds = Double(endsAtMs) / Self.msPerSecond - now().timeIntervalSince1970
        guard seconds >= Self.minimumSeconds else {
            cancel() // already over: nothing to alert
            return
        }
        let content = UNMutableNotificationContent()
        content.title = title
        content.body = body
        content.sound = .default
        content.threadIdentifier = Self.requestId
        let trigger = UNTimeIntervalNotificationTrigger(timeInterval: seconds, repeats: false)
        center.removeDelivered(withIdentifiers: [Self.requestId]) // an old "Rest done" left in Notification Centre
        center.add(UNNotificationRequest(identifier: Self.requestId, content: content, trigger: trigger))
    }

    func cancel() {
        center.removePending(withIdentifiers: [Self.requestId])
        center.removeDelivered(withIdentifiers: [Self.requestId])
    }

    // MARK: UNUserNotificationCenterDelegate

    /// iOS hides notifications while the app is open unless we say how to show them: banner + sound (+ a haptic).
    func userNotificationCenter(
        _: UNUserNotificationCenter,
        willPresent notification: UNNotification
    ) async -> UNNotificationPresentationOptions {
        let identifier = notification.request.identifier
        if identifier == Self.requestId {
            await onPresentedInApp()
        }
        return Self.presentationOptions(for: identifier)
    }

    /// The user tapped an alert (from the lock screen, Notification Centre or a banner; also on a cold start).
    func userNotificationCenter(_: UNUserNotificationCenter, didReceive response: UNNotificationResponse) async {
        let identifier = response.notification.request.identifier
        let action = response.actionIdentifier
        await opened(identifier: identifier, action: action)
    }

    /// A tap on the rest alert (not a dismiss) opens the session.
    @MainActor
    func opened(identifier: String, action: String) {
        guard identifier == Self.requestId, action == UNNotificationDefaultActionIdentifier else { return }
        onTapped?()
    }

    static func presentationOptions(for identifier: String) -> UNNotificationPresentationOptions {
        identifier == requestId ? [.banner, .sound, .list] : [.banner, .list]
    }

    @MainActor
    static func restDoneHaptic() {
        UINotificationFeedbackGenerator().notificationOccurred(.success)
    }

    /// The rest ran out while the app is open. Allowed alerts already buzz and sound through willPresent above;
    /// without permission iOS shows nothing, so the app plays the haptic and a short system sound itself.
    @MainActor
    static func restDoneInApp() async {
        let status = await UNUserNotificationCenter.current().notificationSettings().authorizationStatus
        guard !alertsAllowed(status) else { return }
        restDoneHaptic()
        AudioServicesPlaySystemSound(restDoneSound)
    }

    /// Provisional alerts arrive quietly in Notification Centre (no banner, no sound), so they don't count.
    static func alertsAllowed(_ status: UNAuthorizationStatus) -> Bool {
        status == .authorized || status == .ephemeral
    }

    /// The short "tri-tone" system sound (respects the silent switch).
    private static let restDoneSound: SystemSoundID = 1007

    private static let msPerSecond = 1000.0
    /// UNTimeIntervalNotificationTrigger needs a positive interval; under a second isn't worth an alert.
    private static let minimumSeconds = 1.0
}
