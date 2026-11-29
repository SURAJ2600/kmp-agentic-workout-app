// s-chat: the companion's chat. Header = face, name, persona (credits stay hidden until M08: showCredits), and a menu
// with "Edit companion". Messages oldest first (older pages load near the top), the reply streams in, plan cards sit
// under it, "Rex is thinking…" while a turn has no text yet, starter chips on an empty chat, a banner for every
// failure (with Retry when it failed), and the input with its counter from 1,800 characters. A reply is reported by a
// long-press or the VoiceOver action. All text and show/hide decisions are the shared CompanionChatStore's.
// Android twin: ui/companion/ChatScreen.kt.
import Shared
import SwiftUI

struct ChatView: View {
    @Bindable var model: CompanionChatModel
    let onEditCompanion: () -> Void

    var body: some View {
        ChatContent(
            state: model.state,
            actions: ChatActions(
                input: { model.setInput($0) },
                send: { model.send() },
                suggestion: { model.suggestion($0) },
                retry: { model.retry($0) },
                startPlan: { model.startPlan($0) },
                dismissPlan: { model.dismissPlan($0) },
                undoMemory: { model.undoMemory($0) },
                report: { model.askReport($0) },
                loadOlder: { model.loadOlder() }
            )
        )
        .toolbar {
            ToolbarItem(placement: .principal) { ChatHeaderView(header: model.state.header) }
            ToolbarItem(placement: .primaryAction) {
                Menu {
                    Button(action: onEditCompanion) {
                        Label { Text(verbatim: CompanionText.shared.EDIT_COMPANION) } icon: {
                            Image(systemName: "pencil")
                        }
                    }
                    .accessibilityIdentifier(TestIds.shared.CHAT_EDIT_COMPANION)
                } label: {
                    Label("More", systemImage: "ellipsis.circle")
                        .labelStyle(.iconOnly)
                        .frame(minWidth: Tokens.Size.touchMin, minHeight: Tokens.Size.touchMin)
                }
                .accessibilityIdentifier(TestIds.shared.CHAT_MENU)
            }
        }
        .navigationBarTitleDisplayMode(.inline)
        .overlay(alignment: .top) { TimedNotice(text: model.notice, count: model.noticeCount) { model.noticeShown() } }
        .sheet(item: $model.reportTarget) { _ in
            ReportSheet(
                onSend: { reason, comment in model.sendReport(reason: reason, comment: comment) },
                onCancel: { model.reportTarget = nil }
            )
        }
        .task { await model.observeState() }
        .task { await model.observeEvents() }
    }
}

/// The chat's taps (closures, not method references: Swift 6.2.1 crashes on those).
struct ChatActions {
    var input: (String) -> Void = { _ in }
    var send: () -> Void = {}
    var suggestion: (Int) -> Void = { _ in }
    var retry: (String) -> Void = { _ in }
    var startPlan: (String) -> Void = { _ in }
    var dismissPlan: (String) -> Void = { _ in }
    var undoMemory: (String) -> Void = { _ in }
    var report: (String) -> Void = { _ in }
    var loadOlder: () -> Void = {}
}

struct ChatContent: View {
    let state: ChatUiState
    let actions: ChatActions

    var body: some View {
        VStack(spacing: 0) {
            if let banner = state.banner {
                ChatBannerView(banner: banner, onRetry: actions.retry)
                    .padding(.horizontal, Tokens.Space.lg)
                    .padding(.vertical, Tokens.Space.sm)
            }
            messages
            ChatInputBar(state: state, onInput: actions.input, onSend: actions.send)
        }
        .frame(maxWidth: Tokens.Layout.MaxWidth.reading)
        .frame(maxWidth: .infinity)
        .background(Color.yb.background)
    }

    private var messages: some View {
        ScrollViewReader { proxy in
            ScrollView {
                LazyVStack(alignment: .leading, spacing: Tokens.Space.md) {
                    if state.canLoadOlder {
                        ProgressView()
                            .frame(maxWidth: .infinity)
                            .onAppear { actions.loadOlder() }
                    }
                    ForEach(state.messages, id: \.key) { item in
                        ChatRow(item: item, header: state.header, actions: actions)
                    }
                    if state.typing {
                        Text(verbatim: state.typingText)
                            .ybTextStyle(.bodyM)
                            .foregroundStyle(Color.yb.textSecondary)
                            .accessibilityIdentifier(TestIds.shared.CHAT_TYPING)
                    }
                    if !state.suggestions.isEmpty {
                        SuggestionChips(suggestions: state.suggestions, onTap: actions.suggestion)
                    }
                    Color.clear.frame(height: 1).id(Self.bottom)
                }
                .padding(.horizontal, Tokens.Space.lg)
                .padding(.vertical, Tokens.Space.md)
            }
            .defaultScrollAnchor(.bottom)
            .scrollDismissesKeyboard(.interactively)
            .overlay {
                if state.loading {
                    ProgressView()
                }
            }
            .onChange(of: state.messages.last?.key) { _, _ in proxy.scrollTo(Self.bottom, anchor: .bottom) }
            .onChange(of: state.typing) { _, _ in proxy.scrollTo(Self.bottom, anchor: .bottom) }
        }
        .accessibilityIdentifier(TestIds.shared.CHAT_SCREEN)
    }

    private static let bottom = "chat-bottom"
}

/// Face, name and persona in the navigation bar.
private struct ChatHeaderView: View {
    let header: ChatHeader

    var body: some View {
        HStack(spacing: Tokens.Space.sm) {
            Text(verbatim: header.emoji)
                .frame(width: Self.face, height: Self.face)
                .background(Color.yb.surfaceRaised, in: Circle())
                .accessibilityHidden(true)
            VStack(alignment: .leading, spacing: 0) {
                Text(verbatim: header.name).ybTextStyle(.titleM).foregroundStyle(Color.yb.text)
                if let persona = header.personaName {
                    Text(verbatim: persona).ybTextStyle(.caption).foregroundStyle(Color.yb.textSecondary)
                }
            }
        }
        .accessibilityElement(children: .combine)
        .accessibilityAddTraits(.isHeader)
    }

    private static let face: CGFloat = 36
}

/// The failure banner; "Retry" when the turn failed.
private struct ChatBannerView: View {
    let banner: ChatBanner
    let onRetry: (String) -> Void

    var body: some View {
        HStack(spacing: Tokens.Space.sm) {
            YBBanner(text: .shared(banner.text), tone: banner.kind == .reconnecting ? .info : .warning)
            if let label = banner.actionLabel, let messageId = banner.retryMessageId {
                Button { onRetry(messageId) } label: { YBButtonLabel(title: .shared(label)) }
                    .buttonStyle(YBButtonStyle(kind: .tonal))
                    .fixedSize()
                    .accessibilityIdentifier(TestIds.shared.CHAT_RETRY)
            }
        }
        .accessibilityIdentifier(TestIds.shared.CHAT_BANNER)
    }
}

/// The starter chips on an empty chat.
private struct SuggestionChips: View {
    let suggestions: [String]
    let onTap: (Int) -> Void

    var body: some View {
        VStack(alignment: .trailing, spacing: Tokens.Space.sm) {
            ForEach(Array(suggestions.enumerated()), id: \.offset) { index, suggestion in
                Button { onTap(index) } label: {
                    Text(verbatim: suggestion)
                        .ybTextStyle(.labelL)
                        .foregroundStyle(Color.yb.text)
                        .padding(.horizontal, Tokens.Space.lg)
                        .frame(minHeight: Tokens.Size.touchMin)
                        .overlay {
                            Capsule().strokeBorder(Color.yb.outlineStrong, lineWidth: Tokens.Border.hairline)
                        }
                        .contentShape(Capsule())
                }
                .buttonStyle(.plain)
                .accessibilityIdentifier(TestIds.shared.chatSuggestion(index: Int32(index)))
            }
        }
        .frame(maxWidth: .infinity, alignment: .trailing)
    }
}

/// The message box, its counter and Send.
private struct ChatInputBar: View {
    let state: ChatUiState
    let onInput: (String) -> Void
    let onSend: () -> Void

    var body: some View {
        VStack(alignment: .trailing, spacing: Tokens.Space.xxs) {
            HStack(alignment: .bottom, spacing: Tokens.Space.sm) {
                TextField(
                    text: Binding(get: { state.input }, set: { onInput($0) }),
                    prompt: Text(verbatim: state.inputPlaceholder).foregroundStyle(Color.yb.textTertiary),
                    axis: .vertical
                ) { Text(verbatim: state.inputPlaceholder) }
                    .lineLimit(1 ... Self.maxLines)
                    .ybTextStyle(.bodyL)
                    .foregroundStyle(Color.yb.text)
                    .tint(Color.yb.text)
                    .padding(.horizontal, Tokens.Space.lg)
                    .padding(.vertical, Tokens.Space.md)
                    .frame(minHeight: Tokens.Size.touchMin)
                    .background(Color.yb.surfaceRaised, in: RoundedRectangle(cornerRadius: Tokens.Size.touchMin / 2))
                    .accessibilityIdentifier(TestIds.shared.CHAT_INPUT)
                Button(action: onSend) {
                    Label("Send", systemImage: "arrow.up")
                        .labelStyle(.iconOnly)
                        .font(.headline)
                        .foregroundStyle(state.canSend ? Color.yb.background : Color.yb.textTertiary)
                        .frame(width: Tokens.Size.touchMin, height: Tokens.Size.touchMin)
                        .background(state.canSend ? Color.yb.text : Color.yb.surfaceRaised, in: Circle())
                }
                .buttonStyle(.plain)
                .disabled(!state.canSend)
                .accessibilityIdentifier(TestIds.shared.CHAT_SEND)
            }
            if let counter = state.inputCounter {
                Text(verbatim: counter)
                    .ybTextStyle(.caption)
                    .monospacedDigit()
                    .foregroundStyle(Color.yb.textSecondary)
            }
        }
        .padding(.horizontal, Tokens.Space.lg)
        .padding(.vertical, Tokens.Space.sm)
    }

    private static let maxLines = 5
}

/// A short notice at the top ("Thanks — we'll review it.", "This memory was deleted."), gone after a few seconds.
struct TimedNotice: View {
    let text: String?
    let count: Int
    let onShown: () -> Void

    var body: some View {
        if let text {
            YBBanner(text: .shared(text))
                .padding(.horizontal, Tokens.Space.lg)
                .padding(.top, Tokens.Space.sm)
                .transition(.opacity)
                .task(id: count) {
                    try? await Task.sleep(for: .seconds(Self.seconds))
                    if !Task.isCancelled {
                        onShown()
                    }
                }
        }
    }

    private static let seconds = 3
}

#if DEBUG
    #Preview("Chat · dark") {
        NavigationStack {
            ChatContent(state: CompanionPreviewData.chat(), actions: ChatActions())
        }
        .preferredColorScheme(.dark)
    }

    #Preview("Empty chat · light") {
        NavigationStack {
            ChatContent(state: CompanionPreviewData.emptyChat(), actions: ChatActions())
        }
        .preferredColorScheme(.light)
    }
#endif
