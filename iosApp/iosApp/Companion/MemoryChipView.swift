// The memory chip under a reply (s-chat `.memchip`, M11): a bookmark, "Saved: Left knee injured" and a separate 48pt
// "Undo" button; after an undo, "Undone". VoiceOver reads the chip once as "Saved to memory: …" and Undo as its own
// button. What it says and whether Undo shows come from MemoryChipUi (CompanionChatStore decides).
// Android twin: ui/companion/MemoryChip.kt.
import Shared
import SwiftUI

struct MemoryChipView: View {
    let chip: MemoryChipUi
    let onUndo: () -> Void

    var body: some View {
        HStack(spacing: Tokens.Space.sm) {
            HStack(spacing: Tokens.Space.sm) {
                Image(systemName: "bookmark")
                    .foregroundStyle(Color.yb.textSecondary)
                Text(verbatim: chip.text)
                    .ybTextStyle(.bodyM)
                    .foregroundStyle(Color.yb.text)
                    .padding(.vertical, Tokens.Space.sm)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .accessibilityElement(children: .ignore)
            .accessibilityLabel(Text(verbatim: chip.a11yText))
            if chip.showUndo {
                Button(action: onUndo) {
                    Text(verbatim: MemoryText.shared.UNDO)
                        .ybTextStyle(.labelL)
                        .foregroundStyle(Color.yb.text)
                        .padding(.horizontal, Tokens.Space.md)
                        .frame(minWidth: Tokens.Size.touchMin, minHeight: Tokens.Size.touchMin)
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityIdentifier(TestIds.shared.CHAT_MEMORY_UNDO)
            }
            if let status = chip.statusText {
                Text(verbatim: status)
                    .ybTextStyle(.labelL)
                    .foregroundStyle(Color.yb.textSecondary)
                    .padding(.horizontal, Tokens.Space.md)
            }
        }
        .padding(.leading, Tokens.Space.md)
        .padding(.trailing, Tokens.Space.xs)
        .frame(minHeight: Tokens.Size.touchMin)
        .background(Color.yb.surface, in: RoundedRectangle(cornerRadius: Tokens.Radius.sm))
        .overlay {
            RoundedRectangle(cornerRadius: Tokens.Radius.sm)
                .strokeBorder(Color.yb.outline, lineWidth: Tokens.Border.hairline)
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(TestIds.shared.CHAT_MEMORY_CHIP)
    }
}

#if DEBUG
    #Preview("Memory chip · dark") {
        VStack(spacing: Tokens.Space.md) {
            MemoryChipView(chip: CompanionPreviewData.memoryChip(state: .idle), onUndo: {})
            MemoryChipView(chip: CompanionPreviewData.memoryChip(state: .undone), onUndo: {})
        }
        .padding(Tokens.Space.lg)
        .background(Color.yb.background)
        .preferredColorScheme(.dark)
    }

    #Preview("Memory chip · light") {
        MemoryChipView(chip: CompanionPreviewData.memoryChip(state: .idle), onUndo: {})
            .padding(Tokens.Space.lg)
            .background(Color.yb.background)
            .preferredColorScheme(.light)
    }
#endif
