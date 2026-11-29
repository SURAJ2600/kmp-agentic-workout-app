// Onboarding (s-goal, s-experience, s-schedule, s-location, s-injuries, s-body-stats, with s-consent before the
// injury and body questions): one question per screen, shown by RootView instead of the app while the shared
// OnboardingGate says so. The frame: back arrow (hidden on the first question, an approved design delta) and "Skip"
// on top, six progress segments, "Question n of 6", the question, and Continue pinned at the bottom (neutral, not
// orange: orange is only for Start/Complete). Forms are centred at 560pt on wide screens.
// Android twin: ui/onboarding/OnboardingRoute.kt + QuestionScaffold.kt.
import Shared
import SwiftUI

struct OnboardingView: View {
    let model: OnboardingModel

    var body: some View {
        Group {
            if model.state.step == .consent, let consent = model.healthConsent {
                HealthConsentView(model: consent, onBack: { model.back() })
            } else {
                OnboardingQuestion(model: model)
            }
        }
        .task { await model.observeState() }
        .task { await model.observeEvents() }
    }
}

/// One question screen: the frame plus the step's content.
private struct OnboardingQuestion: View {
    let model: OnboardingModel

    private var state: OnboardingUiState {
        model.state
    }

    var body: some View {
        VStack(spacing: 0) {
            // Opaque and above the questions: scrolled content ends at its bottom edge, a gap below the bars.
            VStack(spacing: 0) {
                OnboardingTopBar(
                    onBack: state.canGoBack ? { model.back() } : nil,
                    onSkip: { model.skip() }
                )
                OnboardingProgress(current: model.questionNumber, total: OnboardingModel.questionCount)
                    .padding(.top, Tokens.Space.sm)
            }
            .padding(.bottom, Tokens.Space.sm)
            .background(Color.yb.background)
            .zIndex(1)
            ScrollView {
                VStack(alignment: .leading, spacing: 0) {
                    OnboardingStepContent(model: model)
                }
                .padding(.vertical, Tokens.Space.xl2)
            }
            .scrollDismissesKeyboard(.interactively)
        }
        .padding(.horizontal, Tokens.Space.xl)
        .frame(maxWidth: Tokens.Layout.MaxWidth.form)
        .frame(maxWidth: .infinity)
        // On the question only: an id on the whole screen would hide the bottom buttons' own ids. A container, so
        // Back and Skip in the top bar keep theirs (QA M10 #3).
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(TestIds.shared.ONBOARDING_SCREEN)
        .safeAreaInset(edge: .bottom) { bottomButtons }
        .background(Color.yb.background)
    }

    private var bottomButtons: some View {
        VStack(spacing: Tokens.Space.sm) {
            if let field = state.invalidField {
                YBBanner(text: ProfileTexts.invalidField(field), tone: .error)
            }
            Button { model.next() } label: {
                YBButtonLabel(title: state.isLastStep ? "Finish setup" : "Continue", busy: state.busy)
            }
            .buttonStyle(YBButtonStyle())
            .disabled(!state.canContinue)
            .accessibilityIdentifier(TestIds.shared.ONBOARDING_CONTINUE)
            if state.isLastStep {
                Button { model.skip() } label: { YBButtonLabel(title: "Skip for now") }
                    .buttonStyle(.plain)
                    .foregroundStyle(Color.yb.text)
                    .frame(minHeight: Tokens.Size.touchMin)
                    .disabled(state.busy)
            }
        }
        .padding(.horizontal, Tokens.Space.xl)
        .padding(.top, Tokens.Space.sm)
        .padding(.bottom, Tokens.Space.lg)
        .frame(maxWidth: Tokens.Layout.MaxWidth.form)
        .frame(maxWidth: .infinity)
        .background(Color.yb.background)
    }
}

/// The step's question, help text and answers.
private struct OnboardingStepContent: View {
    let model: OnboardingModel

    var body: some View {
        switch model.state.step {
        case .goal:
            OptionQuestion(
                number: model.questionNumber,
                title: "What’s your main goal?",
                help: "We use this to suggest today’s session. You can change it later.",
                options: ProfileTexts.goals,
                selected: model.state.answers.goal,
                onSelect: { model.selectGoal($0) }
            )
        case .experience:
            OptionQuestion(
                number: model.questionNumber,
                title: "How long have you been lifting?",
                help: "Sets the starting weights and how much we explain.",
                options: ProfileTexts.experiences,
                selected: model.state.answers.experience,
                onSelect: { model.selectExperience($0) }
            )
        case .schedule:
            ScheduleStep(model: model)
        case .location:
            // The design's gym-photo banner is left out until gym photos exist (M13), an approved design delta.
            OptionQuestion(
                number: model.questionNumber,
                title: "Where do you train?",
                help: "Every program has a version for each. Pick your usual one.",
                options: ProfileTexts.locations,
                selected: model.state.answers.locationType,
                onSelect: { model.selectLocation($0) }
            )
        case .injuries:
            InjuriesStep(model: model)
        case .bodyStats:
            BodyStatsStep(model: model)
        case .consent:
            EmptyView() // OnboardingView shows the consent screen instead
        }
    }
}

/// "Question n of 6", the question as a header, and its help line.
struct QuestionHeader: View {
    let caption: LocalizedStringResource?
    let title: LocalizedStringResource
    var help: LocalizedStringResource?

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            if let caption {
                Text(caption)
                    .ybTextStyle(.caption)
                    .foregroundStyle(Color.yb.textSecondary)
                    .padding(.bottom, Tokens.Space.xs + Tokens.Space.xxs)
            }
            Text(title)
                .ybTextStyle(.headlineM)
                .foregroundStyle(Color.yb.text)
                .fixedSize(horizontal: false, vertical: true)
                .accessibilityAddTraits(.isHeader)
            if let help {
                Text(help)
                    .ybTextStyle(.bodyM)
                    .foregroundStyle(Color.yb.textSecondary)
                    .fixedSize(horizontal: false, vertical: true)
                    .padding(.top, Tokens.Space.sm)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    static func question(_ number: Int, optional: Bool = false) -> LocalizedStringResource {
        optional
            ? "Question \(number) of \(OnboardingModel.questionCount) · optional"
            : "Question \(number) of \(OnboardingModel.questionCount)"
    }
}

/// A single-choice question with radio cards (goal, experience, location).
private struct OptionQuestion: View {
    let number: Int
    let title: LocalizedStringResource
    let help: LocalizedStringResource
    let options: [ProfileOption]
    let selected: String?
    let onSelect: (String) -> Void

    var body: some View {
        QuestionHeader(caption: QuestionHeader.question(number), title: title, help: help)
            .padding(.bottom, Tokens.Space.xl2)
        OptionList(options: options, selected: selected, onSelect: onSelect)
    }
}

/// The radio cards of a single-choice question (also Profile › Training).
struct OptionList: View {
    let options: [ProfileOption]
    let selected: String?
    let onSelect: (String) -> Void

    var body: some View {
        VStack(spacing: Tokens.Space.sm) {
            ForEach(options) { option in
                YBOptionCard(
                    title: option.title,
                    subtitle: option.subtitle,
                    systemImage: option.systemImage,
                    isSelected: option.value == selected,
                    testId: "\(TestIds.shared.ONBOARDING_OPTION)_\(option.value)",
                    action: { onSelect(option.value) }
                )
            }
        }
    }
}

/// Back on the left (none on the first question), Skip on the right.
struct OnboardingTopBar: View {
    let onBack: (() -> Void)?
    var onSkip: (() -> Void)?

    var body: some View {
        HStack {
            if let onBack {
                Button(action: onBack) {
                    Label("Back", systemImage: "chevron.backward")
                        .labelStyle(.iconOnly)
                        .font(.title3)
                        .foregroundStyle(Color.yb.text)
                        .frame(minWidth: Tokens.Size.touchMin, minHeight: Tokens.Size.touchMin)
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityIdentifier(TestIds.shared.ONBOARDING_BACK)
            }
            Spacer()
            if let onSkip {
                Button(action: onSkip) {
                    Text("Skip")
                        .ybTextStyle(.labelL)
                        .foregroundStyle(Color.yb.text)
                        .frame(minWidth: Tokens.Size.touchMin, minHeight: Tokens.Size.touchMin)
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityIdentifier(TestIds.shared.ONBOARDING_SKIP)
            }
        }
        .frame(minHeight: Tokens.Size.touchMin)
        .padding(.horizontal, -Tokens.Space.sm)
    }
}

/// Six 4pt segments; the answered ones in the text colour.
struct OnboardingProgress: View {
    let current: Int
    let total: Int

    var body: some View {
        HStack(spacing: Tokens.Space.xs) {
            ForEach(1 ... total, id: \.self) { index in
                RoundedRectangle(cornerRadius: Tokens.Radius.xs)
                    .fill(index <= current ? Color.yb.text : Color.yb.outline)
                    .frame(height: Tokens.Space.xs)
            }
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(Text("Progress"))
        .accessibilityValue(Text("Question \(current) of \(total)"))
    }
}
