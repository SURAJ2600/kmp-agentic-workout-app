// The memory viewer's edit sheet (M11): the fact's text, its group as chips (Injuries … Other), Save (on only when
// something changed and the text is valid: MemoryEditUi.canSave) and Delete (at once, Q10). An offline save shows the
// Store's message under the text. Every text and rule is the shared MemoryStore's; this file only draws.
// Android twin: ui/memory/MemoryEditSheet.kt.
import Shared
import SwiftUI

/// The sheet's taps (closures, not method references: Swift 6.2.1 crashes on those).
struct MemoryEditActions {
    var text: (String) -> Void = { _ in }
    var category: (String) -> Void = { _ in }
    var save: () -> Void = {}
    var delete: (String) -> Void = { _ in }
    var cancel: () -> Void = {}
}

struct MemoryEditSheet: View {
    let edit: MemoryEditUi
    let busy: Bool
    let actions: MemoryEditActions

    private var copy: MemoryText {
        MemoryText.shared
    }

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: Tokens.Space.lg) {
                    field
                    Text(verbatim: copy.CATEGORY)
                        .ybTextStyle(.labelM)
                        .foregroundStyle(Color.yb.textSecondary)
                        .accessibilityAddTraits(.isHeader)
                    FlowLayout(spacing: Tokens.Space.sm) {
                        ForEach(MemoryCategory_.shared.GROUP_ORDER, id: \.self) { category in
                            YBChip(
                                label: .shared(copy.GROUP_TITLES[category] ?? category),
                                selected: edit.category == category
                            ) { actions.category(category) }
                                .accessibilityIdentifier(TestIds.shared.memoryEditCategory(category: category))
                        }
                    }
                    Button(action: actions.save) { YBButtonLabel(title: .shared(copy.SAVE), busy: busy) }
                        .buttonStyle(YBButtonStyle())
                        .disabled(!edit.canSave)
                        .accessibilityIdentifier(TestIds.shared.MEMORY_EDIT_SAVE)
                    Button { actions.delete(edit.id) } label: {
                        YBButtonLabel(title: .shared(copy.DELETE), systemImage: "trash")
                    }
                    .buttonStyle(YBButtonStyle(kind: .danger))
                    .accessibilityIdentifier(TestIds.shared.MEMORY_EDIT_DELETE)
                }
                .padding(Tokens.Space.xl)
                .frame(maxWidth: Tokens.Layout.MaxWidth.form)
                .frame(maxWidth: .infinity)
            }
            .scrollDismissesKeyboard(.interactively)
            .background(Color.yb.background)
            .navigationTitle(Text(verbatim: copy.EDIT_TITLE))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(action: actions.cancel) { Text(verbatim: copy.CANCEL) }
                }
            }
        }
        .tint(Color.yb.text)
        .accessibilityIdentifier(TestIds.shared.MEMORY_EDIT_SHEET)
    }

    private var field: some View {
        VStack(alignment: .leading, spacing: Tokens.Space.xs) {
            TextField(
                text: Binding(get: { edit.text }, set: { actions.text($0) }),
                axis: .vertical
            ) { Text(verbatim: copy.EDIT_TITLE) }
                .lineLimit(1 ... Self.maxLines)
                .ybTextStyle(.bodyL)
                .foregroundStyle(Color.yb.text)
                .tint(Color.yb.text)
                .padding(.horizontal, Tokens.Space.lg)
                .padding(.vertical, Tokens.Space.md)
                .frame(minHeight: Tokens.Size.buttonPrimary)
                .background(Color.yb.surfaceRaised, in: RoundedRectangle(cornerRadius: Tokens.Radius.sm))
                .overlay {
                    RoundedRectangle(cornerRadius: Tokens.Radius.sm)
                        .strokeBorder(
                            edit.error == nil ? Color.yb.outline : Color.yb.error,
                            lineWidth: edit.error == nil ? Tokens.Border.hairline : Tokens.Border.strong
                        )
                }
                .accessibilityHint(edit.error.map { Text(verbatim: $0) } ?? Text(verbatim: ""))
                .accessibilityIdentifier(TestIds.shared.MEMORY_EDIT_TEXT)
            if let error = edit.error {
                Text(verbatim: error)
                    .ybTextStyle(.caption)
                    .foregroundStyle(Color.yb.error)
                    .accessibilityHidden(true) // the field's hint reads it
            }
        }
    }

    private static let maxLines = 5
}

#if DEBUG
    #Preview("Edit · dark") {
        MemoryEditSheet(
            edit: MemoryEditUi(
                id: "m1", text: "Left knee — no deep knee bends", category: MemoryCategory_.shared.INJURY,
                canSave: true, error: nil
            ),
            busy: false,
            actions: MemoryEditActions()
        )
        .preferredColorScheme(.dark)
    }

    #Preview("Edit offline · light") {
        MemoryEditSheet(
            edit: MemoryEditUi(
                id: "m1", text: "Vegetarian", category: MemoryCategory_.shared.DIET, canSave: true,
                error: MemoryText.shared.OFFLINE
            ),
            busy: false,
            actions: MemoryEditActions()
        )
        .preferredColorScheme(.light)
    }
#endif
