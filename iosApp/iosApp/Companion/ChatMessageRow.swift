// One chat item (s-chat): the user's message on the right (one that failed: "!" + "Not sent. Tap to retry.", a
// tap sends it again), the coach's reply on the left under its face and name (long-press or the VoiceOver action
// "Report this reply"; "Reported" once sent), a plan card, or a memory chip with Undo (M11). VoiceOver reads a
// streaming reply once, when it is
// complete, not per word.
// Android twin: ui/companion/ChatMessageRow.kt.
import Shared
import SwiftUI

struct ChatRow: View {
    let item: ChatItem
    let header: ChatHeader
    let actions: ChatActions

    var body: some View {
        switch onEnum(of: item) {
        case let .user(message):
            UserBubble(message: message, onRetry: { actions.retry(message.id) })
        case let .assistant(reply):
            AssistantBubble(reply: reply, header: header, onReport: { actions.report(reply.id) })
        case let .plan(plan):
            PlanCardView(
                card: plan.card,
                onStart: { actions.startPlan(plan.card.cardId) },
                onDismiss: { actions.dismissPlan(plan.card.cardId) }
            )
        case let .memory(memory):
            MemoryChipView(chip: memory.chip, onUndo: { actions.undoMemory(memory.chip.cardId) })
        }
    }
}

private struct UserBubble: View {
    let message: ChatItemUser
    let onRetry: () -> Void

    var body: some View {
        VStack(alignment: .trailing, spacing: Tokens.Space.xxs) {
            HStack(alignment: .bottom, spacing: Tokens.Space.xs) {
                Spacer(minLength: Tokens.Space.xl4)
                if message.failed {
                    Image(systemName: "exclamationmark.circle")
                        .foregroundStyle(Color.yb.error)
                        .accessibilityHidden(true)
                }
                Text(verbatim: message.text)
                    .ybTextStyle(.bodyL)
                    .foregroundStyle(Color.yb.text)
                    .padding(.horizontal, Tokens.Space.lg)
                    .padding(.vertical, Tokens.Space.md)
                    .background(Color.yb.surfaceRaised, in: RoundedRectangle(cornerRadius: Tokens.Radius.lg))
                    .textSelection(.enabled)
            }
            if message.failed {
                Text(verbatim: CompanionText.shared.NOT_SENT)
                    .ybTextStyle(.caption)
                    .foregroundStyle(Color.yb.error)
            }
        }
        .contentShape(Rectangle())
        .onTapGesture {
            if message.failed {
                onRetry()
            }
        }
        .accessibilityElement(children: .combine) // VoiceOver: the text, then "Not sent. Tap to retry."
        .accessibilityAddTraits(message.failed ? .isButton : [])
        .accessibilityAction {
            if message.failed {
                onRetry()
            }
        }
        .accessibilityIdentifier(TestIds.shared.CHAT_MESSAGE_USER)
    }
}

private struct AssistantBubble: View {
    let reply: ChatItemAssistant
    let header: ChatHeader
    let onReport: () -> Void

    private var reportTitle: String {
        CompanionText.shared.REPORT_TITLE
    }

    var body: some View {
        VStack(alignment: .leading, spacing: Tokens.Space.xs) {
            Text(verbatim: "\(header.emoji) \(header.name)")
                .ybTextStyle(.labelM)
                .foregroundStyle(Color.yb.textSecondary)
                .accessibilityHidden(true)
            Text(verbatim: reply.text)
                .ybTextStyle(.bodyL)
                .foregroundStyle(reply.blocked ? Color.yb.textSecondary : Color.yb.text)
                .padding(.horizontal, Tokens.Space.lg)
                .padding(.vertical, Tokens.Space.md)
                .background(Color.yb.surface, in: RoundedRectangle(cornerRadius: Tokens.Radius.lg))
                .contextMenu {
                    if reply.canReport {
                        Button(action: onReport) {
                            Label { Text(verbatim: reportTitle) } icon: { Image(systemName: "flag") }
                        }
                    }
                }
            if reply.reported {
                Text(verbatim: CompanionText.shared.REPORTED)
                    .ybTextStyle(.caption)
                    .foregroundStyle(Color.yb.textTertiary)
            }
        }
        .padding(.trailing, Tokens.Space.xl4)
        .accessibilityElement(children: .combine)
        // While it streams, VoiceOver hears nothing new; once complete, the whole reply is announced once.
        .accessibilityHidden(reply.streaming)
        .onChange(of: reply.streaming) { wasStreaming, streaming in
            if wasStreaming, !streaming {
                AccessibilityNotification.Announcement(reply.text).post()
            }
        }
        .accessibilityActions {
            if reply.canReport {
                Button(reportTitle, action: onReport)
            }
        }
        .accessibilityIdentifier(TestIds.shared.CHAT_MESSAGE_ASSISTANT)
    }
}

#if DEBUG
    #Preview("Rows · dark") {
        let state = CompanionPreviewData.chat()
        ScrollView {
            VStack(alignment: .leading, spacing: Tokens.Space.md) {
                ForEach(state.messages, id: \.key) { item in
                    ChatRow(item: item, header: state.header, actions: ChatActions())
                }
            }
            .padding(Tokens.Space.lg)
        }
        .background(Color.yb.background)
        .preferredColorScheme(.dark)
    }
#endif
