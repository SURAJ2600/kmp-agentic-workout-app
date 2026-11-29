// Presents the dev-only "Emulator account" sheet whenever the fake Google/Apple source asks for an account (see
// FakeIdpCredentialSource.swift). Without it, "Continue with Google/Apple" would wait forever in dev builds.
// The sheet must come from the top presentation layer (the root, the save-progress sheet or the full-screen auth
// screen), so each layer attaches this modifier and only the active one presents.
import SwiftUI

extension View {
    func emulatorAccountSheet(_ prompt: EmulatorAccountPrompt?, isActive: Bool) -> some View {
        sheet(item: EmulatorAccountPresentation.binding(prompt, isActive: isActive)) { request in
            #if DEBUG
                EmulatorAccountSheet(
                    provider: request.provider,
                    onContinue: { prompt?.choose(email: $0) },
                    onCancel: { prompt?.cancel() }
                )
            #else
                EmptyView()
            #endif
        }
    }
}

enum EmulatorAccountPresentation {
    /// The pending request while this layer is active; closing the sheet (swipe down) cancels the request, so the
    /// shared AuthStore stops waiting.
    @MainActor
    static func binding(_ prompt: EmulatorAccountPrompt?, isActive: Bool) -> Binding<EmulatorAccountPrompt.Request?> {
        guard let prompt, isActive else { return .constant(nil) }
        return Binding(
            get: { prompt.request },
            set: { newValue in
                if newValue == nil {
                    prompt.cancel()
                }
            }
        )
    }
}
