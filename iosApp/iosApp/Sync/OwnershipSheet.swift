// M06: the ownership sheet (D2 / D3), over the whole app while the shared LocalDataOwner has a conflict.
// D2: "Add 3 workouts from this phone to sam@mail.com?" [Add to account] [Delete from this phone]
// D3: "2 workouts from a@x.com aren't backed up." [Sign in as a@x.com] [Delete them and continue]
// Drawn as a bottom card over a scrim, not a system sheet: it must not be swiped away (sync waits for an answer),
// and it can appear just as a sign-in sheet or cover closes, which a system sheet can't be presented over reliably.
// Android twin: ui/root/OwnershipSheet.kt.
import Shared
import SwiftUI

struct OwnershipSheet: View {
    let prompt: OwnershipPrompt
    let busy: Bool
    let onAddToAccount: () -> Void
    let onDeleteLocal: () -> Void
    let onSignInPrevious: () -> Void

    var body: some View {
        ZStack(alignment: .bottom) {
            Color.yb.scrim
                .ignoresSafeArea()
                .accessibilityHidden(true)
            ViewThatFits(in: .vertical) { // as tall as its content; scrolls only at very large text sizes
                card
                ScrollView { card }.scrollBounceBehavior(.basedOnSize)
            }
            .background(
                Color.yb.surfaceRaised,
                in: UnevenRoundedRectangle(topLeadingRadius: Tokens.Radius.lg, topTrailingRadius: Tokens.Radius.lg)
            )
            .background(alignment: .bottom) { // the card's colour runs under the home indicator
                Color.yb.surfaceRaised.frame(height: Tokens.Space.xl).ignoresSafeArea(edges: .bottom)
            }
            .accessibilityElement(children: .contain)
            .accessibilityAddTraits(.isModal) // VoiceOver stays in the card
            .accessibilityIdentifier(TestIds.shared.OWNERSHIP_SHEET)
        }
    }

    private var card: some View {
        VStack(alignment: .leading, spacing: Tokens.Space.sm) {
            Text(verbatim: prompt.title)
                .ybTextStyle(.titleL)
                .foregroundStyle(Color.yb.text)
                .fixedSize(horizontal: false, vertical: true)
                .accessibilityAddTraits(.isHeader)
            VStack(spacing: Tokens.Space.sm) { buttons }
                .padding(.top, Tokens.Space.lg)
                .disabled(busy)
        }
        .padding(.horizontal, Tokens.Space.xl)
        .padding(.top, Tokens.Space.xl2)
        .padding(.bottom, Tokens.Space.xl)
        .frame(maxWidth: Tokens.Layout.MaxWidth.form)
        .frame(maxWidth: .infinity)
    }

    @ViewBuilder private var buttons: some View {
        switch prompt {
        case .guestData:
            Button(action: onAddToAccount) { YBButtonLabel(title: "Add to account") }
                .buttonStyle(YBButtonStyle())
                .accessibilityIdentifier(TestIds.shared.OWNERSHIP_ADD_TO_ACCOUNT)
            Button(action: onDeleteLocal) { YBButtonLabel(title: "Delete from this phone") }
                .buttonStyle(YBButtonStyle(kind: .danger))
                .accessibilityIdentifier(TestIds.shared.OWNERSHIP_DELETE_LOCAL)
        case .otherAccount:
            Button(action: onSignInPrevious) {
                if let email = prompt.previousEmail {
                    YBButtonLabel(title: "Sign in as \(email)")
                } else {
                    YBButtonLabel(title: "Sign in to that account")
                }
            }
            .buttonStyle(YBButtonStyle())
            .accessibilityIdentifier(TestIds.shared.OWNERSHIP_SIGN_IN_PREVIOUS)
            Button(action: onDeleteLocal) { YBButtonLabel(title: "Delete them and continue") }
                .buttonStyle(YBButtonStyle(kind: .danger))
                .accessibilityIdentifier(TestIds.shared.OWNERSHIP_DELETE_LOCAL)
        }
    }
}

#if DEBUG
    #Preview("Guest data · dark") {
        OwnershipSheet(
            prompt: .guestData(workouts: 3, accountEmail: "sam.lee@mail.com"),
            busy: false, onAddToAccount: {}, onDeleteLocal: {}, onSignInPrevious: {}
        )
        .background(Color.yb.background)
        .preferredColorScheme(.dark)
    }

    #Preview("Other account · light") {
        OwnershipSheet(
            prompt: .otherAccount(unsyncedWorkouts: 1, previousEmail: "a@x.com"),
            busy: false, onAddToAccount: {}, onDeleteLocal: {}, onSignInPrevious: {}
        )
        .background(Color.yb.background)
        .preferredColorScheme(.light)
    }

    #Preview("Other account · large type") {
        OwnershipSheet(
            prompt: .otherAccount(unsyncedWorkouts: 2, previousEmail: "a.very.long.address@example.com"),
            busy: false, onAddToAccount: {}, onDeleteLocal: {}, onSignInPrevious: {}
        )
        .background(Color.yb.background)
        .environment(\.dynamicTypeSize, .accessibility3)
    }
#endif
