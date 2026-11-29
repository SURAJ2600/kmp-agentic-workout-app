// s-create-companion: "Create your companion" (first open) or "Edit companion" (the chat's menu, as a sheet): a name
// (required, placeholder "e.g. Rex"), one of six faces, a coach style (five cards: name, description, selected) and a
// live preview line in the chosen style's voice (the tone slider is gone since the M10 coach styles follow-up). Rules,
// defaults and every word come from the shared CompanionSetupStore; this view only
// draws them. Android twin: ui/companion/CompanionSetupScreen.kt.
// M17: editing an existing companion ends with "Reset companion" (s-companion-settings): a 3-choice alert asks first
// (reset, reset and delete memory, Cancel as the bold default). A reset closes the screen like a save.
import Shared
import SwiftUI

struct CompanionSetupView: View {
    let model: CompanionSetupModel
    /// The sheet's close button (edit); nil on the tab's first-time setup.
    let onClose: (() -> Void)?

    var body: some View {
        CompanionSetupContent(
            state: model.state,
            actions: SetupActions(
                name: { model.setName($0) },
                emoji: { model.setEmoji($0) },
                persona: { model.setPersona($0) },
                save: { model.save() },
                resetAlert: { model.resetAlert($0) }
            )
        )
        .alert(
            Text(verbatim: model.state.resetTitle),
            isPresented: Binding(get: { model.state.confirmingReset }, set: { shown in
                if !shown, model.state.confirmingReset {
                    model.resetAlert(false)
                }
            })
        ) {
            Button(role: .destructive) { model.reset(deleteMemory: false) } label: {
                Text(verbatim: CompanionText.shared.RESET_KEEP_MEMORY)
            }
            .accessibilityIdentifier(TestIds.shared.COMPANION_RESET_KEEP_MEMORY)
            Button(role: .destructive) { model.reset(deleteMemory: true) } label: {
                Text(verbatim: CompanionText.shared.RESET_DELETE_MEMORY)
            }
            .accessibilityIdentifier(TestIds.shared.COMPANION_RESET_DELETE_MEMORY)
            Button(role: .cancel) { model.resetAlert(false) } label: {
                Text(verbatim: CompanionText.shared.RESET_CANCEL)
            }
        } message: {
            Text(verbatim: CompanionText.shared.RESET_BODY)
        }
        .navigationTitle(Text(verbatim: model.state.title))
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            if let onClose {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Cancel", action: onClose)
                }
            }
        }
        .task { await model.observeState() }
        .task { await model.observeEvents() }
    }
}

/// The setup screen's taps (closures, not method references: Swift 6.2.1 crashes on those).
struct SetupActions {
    var name: (String) -> Void = { _ in }
    var emoji: (String) -> Void = { _ in }
    var persona: (String) -> Void = { _ in }
    var save: () -> Void = {}
    /// "Reset companion" (true) or the alert's Cancel (false).
    var resetAlert: (Bool) -> Void = { _ in }
}

struct CompanionSetupContent: View {
    let state: CompanionSetupUiState
    let actions: SetupActions

    private var text: CompanionText {
        CompanionText.shared
    }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: Tokens.Space.xl2) {
                YBTextField(
                    label: .shared(text.NAME_LABEL),
                    text: Binding(get: { state.name }, set: { actions.name($0) }),
                    placeholder: .shared(text.NAME_PLACEHOLDER),
                    testId: TestIds.shared.COMPANION_NAME
                )
                faces
                personas
                if !state.previewLine.isEmpty {
                    Text(verbatim: state.previewLine)
                        .ybTextStyle(.bodyL)
                        .foregroundStyle(Color.yb.text)
                        .padding(Tokens.Space.lg)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .background(Color.yb.surface, in: RoundedRectangle(cornerRadius: Tokens.Radius.md))
                        .accessibilityIdentifier(TestIds.shared.COMPANION_PREVIEW)
                }
                if let error = state.error {
                    YBBanner(text: .shared(error), tone: .error)
                }
                if state.isEdit {
                    Button { actions.resetAlert(true) } label: {
                        YBButtonLabel(title: .shared(text.RESET_ROW), systemImage: "arrow.counterclockwise")
                    }
                    .buttonStyle(YBButtonStyle(kind: .danger))
                    .disabled(!state.canReset)
                    .accessibilityIdentifier(TestIds.shared.COMPANION_RESET_ROW)
                    .padding(.top, Tokens.Space.lg)
                    Text(verbatim: text.RESET_HINT)
                        .ybTextStyle(.caption)
                        .foregroundStyle(Color.yb.textSecondary)
                }
            }
            .padding(.horizontal, Tokens.Space.xl)
            .padding(.vertical, Tokens.Space.xl2)
            .frame(maxWidth: Tokens.Layout.MaxWidth.form, alignment: .leading)
            .frame(maxWidth: .infinity)
        }
        .overlay {
            if state.loading {
                ProgressView()
            }
        }
        .safeAreaInset(edge: .bottom) {
            Button(action: actions.save) { YBButtonLabel(title: .shared(text.SAVE), busy: state.busy) }
                .buttonStyle(YBButtonStyle())
                .disabled(!state.canSave)
                .accessibilityIdentifier(TestIds.shared.COMPANION_SAVE)
                .padding(.horizontal, Tokens.Space.xl)
                .padding(.vertical, Tokens.Space.md)
                .frame(maxWidth: Tokens.Layout.MaxWidth.form)
                .frame(maxWidth: .infinity)
                .background(Color.yb.background)
        }
        .background(Color.yb.background)
        // A container: without it the screen id replaces the Save button's own id (QA M10 #3).
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(TestIds.shared.COMPANION_SETUP_SCREEN)
    }

    private var faces: some View {
        SetupSection(title: text.FACE_LABEL) {
            HStack(spacing: Tokens.Space.sm) {
                ForEach(Array(state.faces.enumerated()), id: \.offset) { index, face in
                    FaceButton(
                        face: face,
                        isSelected: face == state.emoji,
                        testId: TestIds.shared.companionFace(index: Int32(index))
                    ) {
                        actions.emoji(face)
                    }
                }
            }
        }
    }

    private var personas: some View {
        SetupSection(title: text.STYLE_LABEL) {
            VStack(spacing: Tokens.Space.sm) {
                ForEach(state.personas, id: \.id) { persona in
                    YBOptionCard(
                        title: .shared(persona.name),
                        subtitle: .shared(persona.description_),
                        systemImage: nil,
                        isSelected: persona.id == state.personaId,
                        testId: TestIds.shared.companionPersona(key: persona.key)
                    ) { actions.persona(persona.id) }
                }
            }
        }
    }
}

/// A label over a group of controls.
private struct SetupSection<Content: View>: View {
    let title: String
    @ViewBuilder let content: Content

    var body: some View {
        VStack(alignment: .leading, spacing: Tokens.Space.sm) {
            Text(verbatim: title)
                .ybTextStyle(.labelM)
                .foregroundStyle(Color.yb.textSecondary)
                .accessibilityAddTraits(.isHeader)
            content
        }
    }
}

/// One emoji face: a 48pt round button, ringed when chosen.
private struct FaceButton: View {
    let face: String
    let isSelected: Bool
    let testId: String
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            Text(verbatim: face)
                .font(.title2)
                .frame(width: Tokens.Size.touchMin, height: Tokens.Size.touchMin)
                .background(isSelected ? Color.yb.surfaceRaised : Color.yb.surface, in: Circle())
                .overlay {
                    Circle().strokeBorder(
                        isSelected ? Color.yb.text : Color.yb.outline,
                        lineWidth: isSelected ? Tokens.Border.strong : Tokens.Border.hairline
                    )
                }
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(isSelected ? [.isButton, .isSelected] : .isButton)
        .accessibilityIdentifier(testId)
    }
}

#if DEBUG
    #Preview("Create · dark") {
        NavigationStack {
            CompanionSetupContent(state: CompanionPreviewData.setup(), actions: SetupActions())
        }
        .preferredColorScheme(.dark)
    }

    #Preview("Edit · reset row · dark") {
        NavigationStack {
            CompanionSetupContent(state: CompanionPreviewData.setup(isEdit: true), actions: SetupActions())
        }
        .preferredColorScheme(.dark)
    }

    #Preview("Create · large type") {
        CompanionSetupContent(state: CompanionPreviewData.setup(), actions: SetupActions())
            .environment(\.dynamicTypeSize, .accessibility3)
    }
#endif
