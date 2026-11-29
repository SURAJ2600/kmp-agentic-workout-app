// "Please sign in again": the account's session ended (disabled, deleted or signed out everywhere) and a fresh token
// didn't help; the phone's data was already cleared, like a sign-out. An account can sign in again (email filled
// in) or start over as someone new; a guest can't be restored, so it can only start over. No Back button.
// M06: the ownership sheet's "Sign in as a@x.com" opens it too (toBackUp), titled "Sign in as a@x.com to back up your
// workouts"; that earlier account's workouts are still on the phone.
// Android twin: ui/auth/SignInAgainScreen.kt.
import Shared
import SwiftUI

struct SignInAgainView: View {
    let account: SignedOutAccount
    /// M06: opened by the ownership sheet's "Sign in as …" to back up that account's workouts.
    var toBackUp = false
    let onSignIn: () -> Void
    let onStartOver: () -> Void

    var body: some View {
        AuthScaffold(title: nil) {
            Text(title)
                .ybTextStyle(.headlineM)
                .foregroundStyle(Color.yb.text)
                .accessibilityAddTraits(.isHeader)
            if backUpEmail == nil {
                YBBanner(text: message)
            }
        } bottom: {
            if !account.isGuest {
                Button(action: onSignIn) {
                    YBButtonLabel(title: "Sign in")
                }
                .buttonStyle(YBButtonStyle())
                .accessibilityIdentifier(TestIds.shared.SIGN_IN_AGAIN_SIGN_IN)
            }
            Button(action: onStartOver) {
                YBButtonLabel(title: "Start over")
            }
            .buttonStyle(YBButtonStyle(kind: account.isGuest ? .filled : .tonal))
            .accessibilityIdentifier(TestIds.shared.SIGN_IN_AGAIN_START_OVER)
        }
        .accessibilityIdentifier(TestIds.shared.SIGN_IN_AGAIN_SCREEN)
    }

    /// The earlier account's email when this screen is there to back up its workouts.
    var backUpEmail: String? {
        toBackUp && !account.isGuest ? account.email : nil
    }

    var title: LocalizedStringResource {
        if let email = backUpEmail {
            return "Sign in as \(email) to back up your workouts"
        }
        return "Signed out"
    }

    var message: LocalizedStringResource {
        if account.isGuest {
            return "You’ve been signed out. A guest session can’t be restored, so please start over."
        }
        if let email = account.email {
            return "You’ve been signed out of \(email). Please sign in again."
        }
        return "You’ve been signed out. Please sign in again."
    }
}

#if DEBUG
    #Preview("Account · dark") {
        SignInAgainView(
            account: SignedOutAccount(email: "sam.lee@mail.com", isGuest: false),
            onSignIn: {},
            onStartOver: {}
        )
        .preferredColorScheme(.dark)
    }

    #Preview("Back up · dark") {
        SignInAgainView(
            account: SignedOutAccount(email: "a@x.com", isGuest: false),
            toBackUp: true,
            onSignIn: {},
            onStartOver: {}
        )
        .preferredColorScheme(.dark)
    }

    #Preview("Guest · light") {
        SignInAgainView(account: SignedOutAccount(email: nil, isGuest: true), onSignIn: {}, onStartOver: {})
            .preferredColorScheme(.light)
    }
#endif
