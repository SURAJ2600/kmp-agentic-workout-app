// The notification pre-prompt (s-notif-prompt), slim for M05: only the rest-timer line. Shown once, after the first
// finished workout (never at first launch), so a "no" is an informed one and iOS's one-time system dialog isn't
// wasted. "Turn on notifications" asks iOS; "Not now" or × closes. Reminders and quiet hours join it in M14.
// Android twin: ui/workout/NotificationPrompt.kt.
import Shared
import SwiftUI

struct NotificationPromptView: View {
    let onAllow: () -> Void
    let onNotNow: () -> Void

    var body: some View {
        ScrollView {
            content
        }
        .scrollBounceBehavior(.basedOnSize)
        .background(Color.yb.background)
        .accessibilityIdentifier(TestIds.shared.NOTIF_PROMPT)
    }

    private var content: some View {
        VStack(alignment: .leading, spacing: 0) {
            HStack {
                Spacer()
                Button(action: onNotNow) {
                    Image(systemName: "xmark")
                        .font(.title3.weight(.semibold))
                        .foregroundStyle(Color.yb.text)
                        .frame(width: Tokens.Size.touchMin, height: Tokens.Size.touchMin)
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityLabel(Text("Close"))
            }
            NotificationPreview()
                .padding(.vertical, Tokens.Space.xl6)
            Text("Stay on track between sets")
                .ybTextStyle(.headlineM)
                .foregroundStyle(Color.yb.text)
                .accessibilityAddTraits(.isHeader)
                .padding(.bottom, Tokens.Space.md)
            Label {
                Text("Rest-timer alerts, even on the lock screen")
            } icon: {
                Image(systemName: "timer").foregroundStyle(Color.yb.text)
            }
            .ybTextStyle(.bodyM)
            .foregroundStyle(Color.yb.textSecondary)
            .padding(.bottom, Tokens.Space.xl3)
            Button(action: onAllow) { YBButtonLabel(title: "Turn on notifications") }
                .buttonStyle(YBButtonStyle(kind: .filled))
                .accessibilityIdentifier(TestIds.shared.NOTIF_PROMPT_ALLOW)
            Button(action: onNotNow) {
                Text("Not now")
                    .ybTextStyle(.labelL)
                    .foregroundStyle(Color.yb.text)
                    .frame(maxWidth: .infinity, minHeight: Tokens.Size.touchMin)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .padding(.top, Tokens.Space.sm)
            .accessibilityIdentifier(TestIds.shared.NOTIF_PROMPT_NOT_NOW)
            Text("Next, iOS asks you to allow them.")
                .ybTextStyle(.caption)
                .foregroundStyle(Color.yb.textSecondary)
                .frame(maxWidth: .infinity)
                .multilineTextAlignment(.center)
                .padding(.top, Tokens.Space.sm)
        }
        .padding(.horizontal, Tokens.Space.xl)
        .padding(.bottom, Tokens.Space.lg)
        .frame(maxWidth: Tokens.Layout.MaxWidth.form)
        .frame(maxWidth: .infinity)
    }
}

/// A lock-screen style example of the rest alert, so the user sees what they are allowing.
private struct NotificationPreview: View {
    var body: some View {
        HStack(alignment: .top, spacing: Tokens.Space.md) {
            Image(systemName: "timer")
                .foregroundStyle(Color.yb.text)
                .frame(width: Tokens.Size.icon * Self.iconScale, height: Tokens.Size.icon * Self.iconScale)
                .background(Color.yb.surface, in: RoundedRectangle(cornerRadius: Tokens.Radius.sm))
            VStack(alignment: .leading, spacing: Tokens.Space.xxs) {
                HStack {
                    Text(verbatim: Self.appName)
                        .ybTextStyle(.labelM)
                        .foregroundStyle(Color.yb.text)
                    Spacer()
                    Text("now")
                        .ybTextStyle(.caption)
                        .foregroundStyle(Color.yb.textSecondary)
                }
                Text("Rest done. Barbell row, set 4 of 4 — 80 kg × 8.")
                    .ybTextStyle(.bodyM)
                    .foregroundStyle(Color.yb.text)
            }
        }
        .padding(Tokens.Space.md)
        .background(Color.yb.surfaceRaised, in: RoundedRectangle(cornerRadius: Tokens.Radius.lg))
        .accessibilityElement(children: .combine)
        .accessibilityLabel(Text("Example alert: Rest done. Barbell row, set 4 of 4, 80 kg × 8."))
    }

    private static let iconScale = 1.5
    /// The name on the home screen (changes per environment: "YeahBuddy Dev").
    private static var appName: String {
        Bundle.main.object(forInfoDictionaryKey: "CFBundleDisplayName") as? String ?? "YeahBuddy"
    }
}

#if DEBUG
    #Preview("Prompt · dark") {
        NotificationPromptView(onAllow: {}, onNotNow: {})
            .preferredColorScheme(.dark)
    }

    #Preview("Prompt · light, large type") {
        NotificationPromptView(onAllow: {}, onNotNow: {})
            .preferredColorScheme(.light)
            .environment(\.dynamicTypeSize, .accessibility3)
    }
#endif
