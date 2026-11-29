// The 3 welcome pages (s-welcome-1…3), shown on first start and after signing out. Swipe or the main button moves
// on ("Get started" on page 1, "Continue" on page 2, as in the design); on the last page "Get started" and, on every
// page, "Skip" open the app as a guest; "I already have an account" opens Sign in. M17: after the account was deleted
// (or a sign-in found it being deleted) a one-time banner says so above the pages.
// The buttons stay put below the pager; each page scrolls on its own when a large text size makes it taller.
// Android twin: ui/welcome/WelcomePager.kt.
import Shared
import SwiftUI

enum WelcomePage: Int, CaseIterable, Identifiable {
    case logging, companion, injuries

    var id: Self {
        self
    }

    var title: LocalizedStringResource {
        switch self {
        case .logging: "Log a set in three seconds."
        case .companion: "A coach that remembers you."
        case .injuries: "Train around what hurts."
        }
    }

    var body: LocalizedStringResource {
        switch self {
        case .logging: "Big numbers, steppers for weight and reps, one thumb. Free forever, and it works offline."
        case .companion:
            """
            Rex learns your injuries, gear and last seven days, then plans today around them. \
            Optional — logging is free forever.
            """
        case .injuries:
            """
            Mark sore spots once. Exercises that load them get a caution and a safer swap. \
            Training support, not medical advice.
            """
        }
    }

    var isLast: Bool {
        self == Self.allCases.last
    }

    /// The main button (design s-welcome-1…3): "Get started" on page 1 and "Continue" on page 2 move to the next
    /// page; "Get started" on the last page opens the app as a guest. Tests tap it by id, never by label.
    var primaryTitle: LocalizedStringResource {
        self == .companion ? "Continue" : "Get started"
    }

    var primaryTestId: String {
        isLast ? TestIds.shared.WELCOME_GET_STARTED : TestIds.shared.WELCOME_NEXT
    }

    var next: WelcomePage? {
        WelcomePage(rawValue: rawValue + 1)
    }
}

struct WelcomeView: View {
    let onGetStarted: () -> Void
    let onHaveAccount: () -> Void
    /// M17: "This account is being deleted. It'll be gone by …" (shared PrivacyText), once, above the pages.
    var notice: String?
    @State private var page: WelcomePage = .logging
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        VStack(spacing: 0) {
            if let notice {
                YBBanner(text: .shared(notice))
                    .padding(.top, Tokens.Space.md)
                    .accessibilityIdentifier(TestIds.shared.WELCOME_NOTICE)
            }
            HStack {
                Spacer()
                Button(action: onGetStarted) {
                    Text("Skip")
                        .ybTextStyle(.labelM)
                        .foregroundStyle(Color.yb.text)
                        .frame(minWidth: Tokens.Size.touchMin, minHeight: Tokens.Size.touchMin)
                        .contentShape(Rectangle())
                }
                .accessibilityIdentifier(TestIds.shared.WELCOME_SKIP)
            }
            TabView(selection: $page) {
                ForEach(WelcomePage.allCases) { page in
                    WelcomePageContent(page: page).tag(page)
                }
            }
            .tabViewStyle(.page(indexDisplayMode: .never))
            .accessibilityIdentifier(TestIds.shared.WELCOME_PAGER)
            Button(action: primaryAction) {
                YBButtonLabel(title: page.primaryTitle)
            }
            .buttonStyle(YBButtonStyle())
            .padding(.top, Tokens.Space.xl3)
            .accessibilityIdentifier(page.primaryTestId)
            Button(action: onHaveAccount) {
                Text("I already have an account")
                    .ybTextStyle(.labelL)
                    .foregroundStyle(Color.yb.text)
                    .frame(maxWidth: .infinity, minHeight: Tokens.Size.touchMin)
                    .contentShape(Rectangle())
            }
            .padding(.vertical, Tokens.Space.sm)
            .accessibilityIdentifier(TestIds.shared.WELCOME_HAVE_ACCOUNT)
        }
        .padding(.horizontal, Tokens.Space.xl)
        .frame(maxWidth: Tokens.Layout.MaxWidth.form)
        .frame(maxWidth: .infinity)
        .background(Color.yb.background)
        .toolbar(.hidden, for: .navigationBar)
    }

    private func primaryAction() {
        guard let next = page.next else { return onGetStarted() }
        withAnimation(reduceMotion ? nil : .easeOut(duration: Tokens.Motion.base)) { page = next }
    }
}

/// Art centred in the space above the text; the whole page scrolls if a large text size makes it too tall.
/// The art and texts keep their full height (`fixedSize`): squeezed into the page they'd cut their copy short.
private struct WelcomePageContent: View {
    let page: WelcomePage

    var body: some View {
        GeometryReader { proxy in
            ScrollView {
                VStack(alignment: .leading, spacing: 0) {
                    Spacer(minLength: 0)
                    art
                        .fixedSize(horizontal: false, vertical: true)
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, Tokens.Space.lg)
                    Spacer(minLength: 0)
                    PageIndicator(current: page.rawValue, count: WelcomePage.allCases.count)
                    Text(page.title)
                        .ybTextStyle(.headlineM)
                        .foregroundStyle(Color.yb.text)
                        .padding(.top, Tokens.Space.xl)
                        .padding(.bottom, Tokens.Space.sm)
                        .fixedSize(horizontal: false, vertical: true)
                        .accessibilityAddTraits(.isHeader)
                    Text(page.body)
                        .ybTextStyle(.bodyL)
                        .foregroundStyle(Color.yb.textSecondary)
                        .fixedSize(horizontal: false, vertical: true)
                }
                .frame(maxWidth: .infinity, minHeight: proxy.size.height, alignment: .leading)
            }
            .scrollBounceBehavior(.basedOnSize)
        }
    }

    @ViewBuilder private var art: some View {
        switch page {
        case .logging: AthletesArt()
        case .companion: CompanionArt()
        case .injuries: BodyMapArt()
        }
    }
}

/// Three short bars, the current one in the text colour (design `.progress`). VoiceOver reads "Page 1 of 3".
private struct PageIndicator: View {
    let current: Int
    let count: Int

    var body: some View {
        HStack(spacing: Tokens.Space.xs) {
            ForEach(0 ..< count, id: \.self) { index in
                RoundedRectangle(cornerRadius: Tokens.Radius.xs)
                    .fill(index == current ? Color.yb.text : Color.yb.outline)
                    .frame(height: Tokens.Space.xs)
            }
        }
        .frame(width: Tokens.Space.xl6 + Tokens.Space.sm) // 72pt, as in the design
        .accessibilityElement()
        .accessibilityLabel(Text("Page \(current + 1) of \(count)"))
    }
}

#Preview("Welcome · dark") {
    WelcomeView(onGetStarted: {}, onHaveAccount: {})
        .preferredColorScheme(.dark)
}

#Preview("Welcome · light") {
    WelcomeView(onGetStarted: {}, onHaveAccount: {})
        .preferredColorScheme(.light)
}

#Preview("Welcome · deleted notice") {
    WelcomeView(
        onGetStarted: {},
        onHaveAccount: {},
        notice: "This account is being deleted. It'll be gone by 27 Dec 2026."
    )
    .preferredColorScheme(.dark)
}

#Preview("Welcome · large type") {
    WelcomeView(onGetStarted: {}, onHaveAccount: {})
        .environment(\.dynamicTypeSize, .accessibility3)
}
