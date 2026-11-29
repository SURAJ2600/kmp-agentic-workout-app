// The Companion tab (M10): the shared CompanionGateStore decides what it shows — the consent gate ("Your coach needs
// your OK" → s-consent), "Create your companion", a paused / not-available / offline notice (pull to try again), or
// the chat. Guests never get here: the shell opens the save-progress sheet instead. Over the chat: "Edit companion"
// (the setup screen as a sheet) and s-consent again when the server says the consent is missing.
// Android twin: ui/companion/CompanionTab.kt.
import Shared
import SwiftUI

struct CompanionTab: View {
    let makeModels: @MainActor () -> CompanionModels
    @State private var models: CompanionModels?

    var body: some View {
        Group {
            if let models {
                CompanionGateView(models: models)
            } else {
                Color.yb.background.ignoresSafeArea()
            }
        }
        .onAppear {
            if let models {
                models.gate.refresh() // the tab came back: the companion or the server may have changed
            } else {
                models = makeModels()
            }
        }
    }
}

/// The one sheet over the Companion tab.
enum CompanionSheet: Identifiable {
    case consent(HealthConsentModel)
    case edit(CompanionSetupModel)

    var id: String {
        switch self {
        case let .consent(model): "consent-\(ObjectIdentifier(model).hashValue)"
        case let .edit(model): "edit-\(ObjectIdentifier(model).hashValue)"
        }
    }
}

private struct CompanionGateView: View {
    let models: CompanionModels
    /// The screens' models live while their screen shows (each closes its Store when released).
    @State private var setup: CompanionSetupModel?
    @State private var chat: CompanionChatModel?
    @State private var sheet: CompanionSheet?

    private var gate: CompanionGateModel {
        models.gate
    }

    var body: some View {
        NavigationStack {
            content
                .background(Color.yb.background)
        }
        .task { await gate.observeState() }
        .onAppear { chat?.refreshHeader() } // back from Profile › Coach: the new name, face and style
        .onChange(of: gate.screen, initial: true) { _, screen in prepare(screen) }
        .onChange(of: chat?.isConsentRequested ?? false) { _, requested in
            if requested {
                chat?.isConsentRequested = false
                showConsent()
            }
        }
        .sheet(item: $sheet) { sheet in
            switch sheet {
            case let .consent(consent):
                HealthConsentView(
                    model: consent,
                    onBack: { self.sheet = nil },
                    notice: CompanionText.shared.CONSENT_EXTRA
                )
            case let .edit(model):
                NavigationStack {
                    CompanionSetupView(model: model, onClose: { self.sheet = nil })
                }
            }
        }
    }

    @ViewBuilder private var content: some View {
        switch gate.screen {
        case .loading:
            ProgressView()
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .accessibilityIdentifier(TestIds.shared.COMPANION_SCREEN)
        case .guest:
            Color.yb.background // the shell opens the save-progress sheet before this tab
        case .consent:
            CompanionConsentGate(onReview: { showConsent() })
        case .setup:
            if let setup {
                CompanionSetupView(model: setup, onClose: nil)
            }
        case let .notice(text):
            CompanionNotice(text: text, onRefresh: { gate.refresh() })
        case .chat:
            if let chat {
                ChatView(model: chat, onEditCompanion: { editCompanion() })
            }
        }
    }

    /// Makes the model the new screen needs and lets the old one go (which closes its Store).
    private func prepare(_ screen: CompanionScreen) {
        if screen == .setup, setup == nil {
            let model = models.makeSetup()
            model.onSaved = { gate.refresh() }
            setup = model
        } else if screen != .setup {
            setup = nil
        }
        if screen == .chat, chat == nil {
            chat = models.makeChat()
        } else if screen != .chat {
            chat = nil
        }
    }

    private func showConsent() {
        let consent = models.makeHealthConsent()
        consent.onAnswer = { _ in sheet = nil } // the gate follows the consent by itself
        sheet = .consent(consent)
    }

    private func editCompanion() {
        let model = models.makeSetup()
        model.onSaved = {
            sheet = nil
            chat?.refreshHeader() // the header shows the new name and face (same chat, same messages)
            gate.refresh()
        }
        sheet = .edit(model)
    }
}

/// "Your coach needs your OK": why the coach needs the health consent, and the way to s-consent (which shows the
/// D23 line about the AI provider above "I agree", as on Android).
struct CompanionConsentGate: View {
    let onReview: () -> Void

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: Tokens.Space.lg) {
                Text(verbatim: CompanionText.shared.CONSENT_DECLINED_TITLE)
                    .ybTextStyle(.headlineM)
                    .foregroundStyle(Color.yb.text)
                    .accessibilityAddTraits(.isHeader)
                Text(verbatim: CompanionText.shared.CONSENT_DECLINED_BODY)
                    .ybTextStyle(.bodyL)
                    .foregroundStyle(Color.yb.textSecondary)
            }
            .accessibilityElement(children: .contain)
            .accessibilityIdentifier(TestIds.shared.COMPANION_CONSENT_GATE)
            .padding(.horizontal, Tokens.Space.xl)
            .padding(.vertical, Tokens.Space.xl2)
            .frame(maxWidth: Tokens.Layout.MaxWidth.form, alignment: .leading)
            .frame(maxWidth: .infinity)
        }
        .safeAreaInset(edge: .bottom) {
            Button(action: onReview) { YBButtonLabel(title: .shared(CompanionText.shared.CONSENT_REVIEW)) }
                .buttonStyle(YBButtonStyle())
                .accessibilityIdentifier(TestIds.shared.COMPANION_CONSENT_REVIEW)
                .padding(.horizontal, Tokens.Space.xl)
                .padding(.vertical, Tokens.Space.md)
                .frame(maxWidth: Tokens.Layout.MaxWidth.form)
                .frame(maxWidth: .infinity)
        }
    }
}

/// Paused, not available, or offline: the shared sentence; pull down to ask again.
struct CompanionNotice: View {
    let text: String
    let onRefresh: () -> Void

    var body: some View {
        ScrollView {
            VStack(spacing: Tokens.Space.lg) {
                Image(systemName: "bubble.left.and.bubble.right")
                    .font(.largeTitle)
                    .foregroundStyle(Color.yb.textTertiary)
                    .accessibilityHidden(true)
                Text(verbatim: text)
                    .ybTextStyle(.bodyL)
                    .foregroundStyle(Color.yb.textSecondary)
                    .multilineTextAlignment(.center)
            }
            .padding(Tokens.Space.xl2)
            .frame(maxWidth: Tokens.Layout.MaxWidth.form)
            .frame(maxWidth: .infinity)
            .padding(.top, Tokens.Space.xl6)
        }
        .refreshable { onRefresh() }
        .accessibilityIdentifier(TestIds.shared.COMPANION_SCREEN)
    }
}

extension LocalizedStringResource {
    /// Text that shared code already wrote (CompanionText): shown as it is, never a catalog key of its own.
    static func shared(_ text: String) -> LocalizedStringResource {
        LocalizedStringResource(stringLiteral: text)
    }
}

#if DEBUG
    #Preview("Consent gate · dark") {
        CompanionConsentGate(onReview: {})
            .background(Color.yb.background)
            .preferredColorScheme(.dark)
    }

    #Preview("Paused · light") {
        CompanionNotice(text: CompanionText.shared.paused(name: "Rex"), onRefresh: {})
            .background(Color.yb.background)
            .preferredColorScheme(.light)
    }
#endif
