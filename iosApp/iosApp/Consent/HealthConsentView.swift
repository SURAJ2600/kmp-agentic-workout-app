// s-consent: "Can your coach use your health details?" A separate, explicit screen before anything health-related is
// stored: what, why, where and your control, an unticked "I'm 16 or older" box for anyone who hasn't confirmed it
// (the owner's answer 1), and two equal choices: "I agree" waits for the box; "Not now" keeps the logger working. Shown in
// onboarding before the injury questions, from Profile before body stats, and again (dismissible) after the text
// changed. "Read the privacy policy" shows once GET /v1/config gave its link (hidden offline).
// Android twin: ui/consent/HealthConsentScreen.kt.
import Shared
import SwiftUI

struct HealthConsentView: View {
    let model: HealthConsentModel
    /// The back arrow: onboarding goes to the previous question, elsewhere it closes the screen. Nil hides it.
    let onBack: (() -> Void)?
    /// An extra line under the four answers, above "I agree" (M10 D23: what the companion sends to the AI provider).
    var notice: String?

    private var state: HealthConsentUiState {
        model.state
    }

    var body: some View {
        VStack(spacing: 0) {
            OnboardingTopBar(onBack: onBack)
            ScrollView {
                VStack(alignment: .leading, spacing: 0) {
                    QuestionHeader(
                        caption: nil,
                        title: "Can your coach use your health details?",
                        help: state.isReconsent
                            ? "We’ve updated how we use them. Say no and the logger works exactly the same."
                            : "Separate from the Terms. Say no and the logger works exactly the same."
                    )
                    .padding(.bottom, Tokens.Space.xl)
                    VStack(alignment: .leading, spacing: Tokens.Space.lg) {
                        ForEach(Self.points, id: \.title.key) { point in
                            ConsentPoint(point: point)
                        }
                    }
                    if let notice {
                        YBBanner(text: .shared(notice))
                            .padding(.top, Tokens.Space.lg)
                    }
                    if state.showAgeCheck {
                        YBCheckboxRow(
                            isOn: state.ageConfirmed,
                            label: AttributedString(localized: "I’m 16 or older"),
                            testId: TestIds.shared.HEALTH_CONSENT_AGE_CHECK,
                            onToggle: { model.setAgeConfirmed($0) }
                        )
                        .padding(.top, Tokens.Space.xl)
                    }
                }
                .padding(.vertical, Tokens.Space.lg)
            }
        }
        .padding(.horizontal, Tokens.Space.xl)
        .frame(maxWidth: Tokens.Layout.MaxWidth.form)
        .frame(maxWidth: .infinity)
        // On the text only: an id on the whole screen would hide the buttons' own ids. A container, so Back keeps its
        // id too (QA M10 #3).
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(TestIds.shared.HEALTH_CONSENT_SCREEN)
        .safeAreaInset(edge: .bottom) { buttons }
        .background(Color.yb.background)
        .task { await model.observeState() }
        .task { await model.observeAnswers() }
        .task { await model.observePrivacyLink() }
    }

    /// Two equal choices (same size), so neither is pushed.
    private var buttons: some View {
        VStack(spacing: Tokens.Space.sm) {
            if let url = model.privacyURL {
                Link(destination: url) {
                    Text("Read the privacy policy")
                        .ybTextStyle(.labelL)
                        .underline()
                        .foregroundStyle(Color.yb.text)
                        .frame(minHeight: Tokens.Size.touchMin)
                }
            }
            Button { model.agree() } label: { YBButtonLabel(title: "I agree", busy: state.busy) }
                .buttonStyle(YBButtonStyle())
                .disabled(!state.canAgree)
                .accessibilityIdentifier(TestIds.shared.HEALTH_CONSENT_AGREE)
            Button { model.notNow() } label: { YBButtonLabel(title: "Not now") }
                .buttonStyle(YBButtonStyle(kind: .tonalOutlined, minHeight: Tokens.Size.buttonPrimary))
                .disabled(state.busy)
                .accessibilityIdentifier(TestIds.shared.HEALTH_CONSENT_NOT_NOW)
        }
        .padding(.horizontal, Tokens.Space.xl)
        .padding(.top, Tokens.Space.sm)
        .padding(.bottom, Tokens.Space.lg)
        .frame(maxWidth: Tokens.Layout.MaxWidth.form)
        .frame(maxWidth: .infinity)
        .background(Color.yb.background)
    }

    struct Point {
        let systemImage: String
        let title: LocalizedStringResource
        let text: LocalizedStringResource
    }

    static let points: [Point] = [
        Point(
            systemImage: "cross.case",
            title: "What",
            text: "Injuries, pain, conditions and diet you mention, plus your setup answers."
        ),
        Point(
            systemImage: "lightbulb",
            title: "Why",
            text: "To plan around them and warn you before an exercise that could hurt."
        ),
        Point(
            systemImage: "server.rack",
            title: "Where",
            text: """
            Encrypted on our servers in the EU. Sent to our AI provider only to answer you — never stored or \
            trained on.
            """
        ),
        Point(
            systemImage: "switch.2",
            title: "Your control",
            text: "See, edit or delete any memory. Turn this off anytime in Profile → Privacy & data."
        ),
    ]
}

private struct ConsentPoint: View {
    let point: HealthConsentView.Point

    var body: some View {
        HStack(alignment: .firstTextBaseline, spacing: Tokens.Space.md) {
            Image(systemName: point.systemImage)
                .foregroundStyle(Color.yb.text)
                .frame(width: Tokens.Size.icon)
                .accessibilityHidden(true)
            VStack(alignment: .leading, spacing: Tokens.Space.xxs) {
                Text(point.title).ybTextStyle(.titleM).foregroundStyle(Color.yb.text)
                Text(point.text)
                    .ybTextStyle(.bodyM)
                    .foregroundStyle(Color.yb.textSecondary)
                    .fixedSize(horizontal: false, vertical: true)
            }
        }
        .accessibilityElement(children: .combine)
    }
}
