// Profile › Account, the sign-in part of s-account: who is signed in and how (AccountSection), and "Save your
// progress" for guests and Sign out (AccountActions, at the bottom of the Account screen). Signing out as a guest warns
// that the phone's workouts will be
// lost. Dev builds also show the Firebase user id, which the E2E flows read to prove linking kept the same UID.
// M06: under the card, the backup line ("Last backed up 5 minutes ago", SyncStatusModel from the environment).
// Android twin: ui/profile/AccountSection.kt.
import Shared
import SwiftUI

/// What the section shows for an account (kept apart from the view so tests can check the texts).
struct AccountDisplay {
    let account: Account

    var signedInAs: String {
        account.email ?? String(localized: "Guest")
    }

    var provider: LocalizedStringResource {
        switch account.provider {
        case AuthProvider.shared.ANONYMOUS: "No account yet"
        case AuthProvider.shared.GOOGLE: "Google"
        case AuthProvider.shared.APPLE: "Apple"
        case AuthProvider.shared.PASSWORD: "Email and password"
        default: "Other" // a newer server value: never crash
        }
    }

    var uid: String {
        account.uid ?? String(localized: "Not created yet")
    }

    /// The sign-out confirmation: a guest loses what's on this phone, an account keeps everything.
    var signOutMessage: LocalizedStringResource {
        account.isGuest
            ? """
            You’re a guest, so the workouts on this phone will be lost when you sign out. \
            Save your progress first to keep them.
            """
            : "Your account and history stay safe. You can sign in again any time."
    }

    var showsSaveProgress: Bool {
        account.isGuest
    }
}

struct AccountSection: View {
    let account: Account
    let showUid: Bool
    let onSaveProgress: () -> Void
    let onSignOut: () -> Void
    /// False when the screen puts AccountActions somewhere else (s-account: at the bottom).
    var showsActions = true
    /// M06: nil in previews and tests without the app's model: no backup line.
    @Environment(SyncStatusModel.self) private var sync: SyncStatusModel?

    private var display: AccountDisplay {
        AccountDisplay(account: account)
    }

    var body: some View {
        VStack(alignment: .leading, spacing: Tokens.Space.sm) {
            Text("Signed in")
                .ybTextStyle(.labelM)
                .foregroundStyle(Color.yb.textSecondary)
                .accessibilityAddTraits(.isHeader)
            VStack(spacing: 0) {
                AccountRow(
                    label: "Signed in as",
                    value: display.signedInAs,
                    testId: TestIds.shared.ACCOUNT_SIGNED_IN_AS
                )
                Divider().overlay(Color.yb.outline)
                AccountRow(
                    label: "Signed in with",
                    value: String(localized: display.provider),
                    testId: TestIds.shared.ACCOUNT_PROVIDER
                )
                if showUid {
                    Divider().overlay(Color.yb.outline)
                    AccountRow(label: "User ID", value: display.uid, testId: TestIds.shared.ACCOUNT_UID)
                }
            }
            .background(Color.yb.surface, in: RoundedRectangle(cornerRadius: Tokens.Radius.md))
            if let sync {
                BackupLineView(model: sync)
            }
            if showsActions {
                AccountActions(account: account, onSaveProgress: onSaveProgress, onSignOut: onSignOut)
                    .padding(.top, Tokens.Space.sm)
            }
        }
    }
}

/// "Save your progress" (guests) and Sign out, which asks first.
struct AccountActions: View {
    let account: Account
    let onSaveProgress: () -> Void
    let onSignOut: () -> Void
    @State private var confirmSignOut = false

    private var display: AccountDisplay {
        AccountDisplay(account: account)
    }

    var body: some View {
        VStack(spacing: Tokens.Space.sm) {
            if display.showsSaveProgress {
                Button(action: onSaveProgress) { YBButtonLabel(title: "Save your progress") }
                    .buttonStyle(YBButtonStyle())
                    .accessibilityIdentifier(TestIds.shared.ACCOUNT_SAVE_PROGRESS)
            }
            Button { confirmSignOut = true } label: { YBButtonLabel(title: "Sign out") }
                .buttonStyle(YBButtonStyle(kind: .danger))
                .accessibilityIdentifier(TestIds.shared.ACCOUNT_SIGN_OUT)
        }
        .alert("Sign out?", isPresented: $confirmSignOut) {
            Button("Sign out", role: .destructive, action: onSignOut)
                .accessibilityIdentifier(TestIds.shared.SIGN_OUT_CONFIRM)
            Button("Cancel", role: .cancel) {}
        } message: {
            Text(display.signOutMessage)
        }
    }
}

/// "Last backed up 5 minutes ago" (refreshed every minute), "Backing up…", "Not backed up yet — you're offline", or
/// nothing when this phone never backed up and nothing waits.
private struct BackupLineView: View {
    let model: SyncStatusModel

    var body: some View {
        TimelineView(.periodic(from: .now, by: 60)) { context in
            if let text = model.backupLine(now: context.date) {
                Text(verbatim: text)
                    .ybTextStyle(.caption)
                    .foregroundStyle(Color.yb.textSecondary)
                    .padding(.horizontal, Tokens.Space.lg)
                    .accessibilityIdentifier(TestIds.shared.ACCOUNT_LAST_BACKUP)
            }
        }
    }
}

/// Label on the left, value on the right; stacked at large text sizes. The value carries the E2E id, so a flow
/// reads just the value.
private struct AccountRow: View {
    let label: LocalizedStringResource
    let value: String
    let testId: String

    var body: some View {
        ViewThatFits(in: .horizontal) {
            HStack(spacing: Tokens.Space.md) {
                labelText
                Spacer(minLength: Tokens.Space.md)
                valueText.multilineTextAlignment(.trailing)
            }
            VStack(alignment: .leading, spacing: Tokens.Space.xxs) { labelText; valueText }
                .frame(maxWidth: .infinity, alignment: .leading)
        }
        .padding(.horizontal, Tokens.Space.lg)
        .padding(.vertical, Tokens.Space.md)
        .frame(minHeight: Tokens.Size.touchMin)
    }

    private var labelText: some View {
        Text(label).ybTextStyle(.bodyL).foregroundStyle(Color.yb.text)
    }

    private var valueText: some View {
        Text(verbatim: value)
            .ybTextStyle(.bodyM)
            .foregroundStyle(Color.yb.textSecondary)
            .textSelection(.enabled)
            .accessibilityIdentifier(testId)
    }
}
