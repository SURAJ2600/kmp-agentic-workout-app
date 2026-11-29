// "Save your progress" (s-save-progress): a sheet offering Apple, Google or email to turn the guest into an account
// (same UID). Opens from Profile › Account and when a guest taps the Companion tab. "Not now" closes it.
// The sheet is as tall as its content (design and Android); at accessibility text sizes it opens full height and
// scrolls.
// Android twin: ui/auth/SaveProgressSheet.kt.
import Shared
import SwiftUI

struct SaveProgressSheet: View {
    let model: AuthModel
    let onDismiss: () -> Void
    let onContinueWithEmail: () -> Void
    @State private var contentHeight: CGFloat?
    @State private var bottomInset: CGFloat = 0
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize

    var body: some View {
        SaveProgressContent(
            model: model,
            onContinueWithEmail: onContinueWithEmail,
            onNotNow: onDismiss,
            onContentHeight: { contentHeight = $0 }
        )
        .onGeometryChange(for: CGFloat.self) { $0.safeAreaInsets.bottom } action: { bottomInset = $0 }
        .task { await model.observe() }
        .onAuthDestination(model, onDone: onDismiss)
        .switchAccountAlert(model)
        .presentationDetents(Self.detents(
            contentHeight: contentHeight,
            bottomInset: bottomInset,
            largeText: dynamicTypeSize.isAccessibilitySize
        ))
        .presentationDragIndicator(.visible)
        .presentationBackground(Color.yb.surfaceRaised)
    }

    /// Fits the content (plus the home-indicator inset) once it's measured; full height before that and at
    /// accessibility text sizes. The system caps a taller `.height` at full height, and the content then scrolls.
    static func detents(contentHeight: CGFloat?, bottomInset: CGFloat, largeText: Bool) -> Set<PresentationDetent> {
        guard let contentHeight, !largeText else { return [.large] }
        return [.height(contentHeight + bottomInset)]
    }
}

struct SaveProgressContent: View {
    let model: AuthModel
    let onContinueWithEmail: () -> Void
    let onNotNow: () -> Void
    /// The content's natural height, for the sheet's detent.
    var onContentHeight: (CGFloat) -> Void = { _ in }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: Tokens.Space.sm) {
                Text("Save your progress")
                    .ybTextStyle(.titleL)
                    .foregroundStyle(Color.yb.text)
                    .accessibilityAddTraits(.isHeader)
                Text("Create an account so your history and Rex’s memory survive a new phone.")
                    .ybTextStyle(.bodyM)
                    .foregroundStyle(Color.yb.textSecondary)
                    .padding(.bottom, Tokens.Space.md)
                AuthMessageBanner(banner: model.banner)
                IdpButtons(
                    enabled: !model.busy,
                    appleTestId: TestIds.shared.SAVE_PROGRESS_APPLE,
                    googleTestId: TestIds.shared.SAVE_PROGRESS_GOOGLE,
                    onProvider: { model.continueWith($0) }
                )
                Button(action: onContinueWithEmail) {
                    YBButtonLabel(title: "Continue with email", systemImage: "envelope")
                }
                .buttonStyle(YBButtonStyle(kind: .tonal))
                .disabled(model.busy)
                .accessibilityIdentifier(TestIds.shared.SAVE_PROGRESS_EMAIL)
                Button(action: onNotNow) {
                    Text("Not now")
                        .ybTextStyle(.labelL)
                        .foregroundStyle(Color.yb.text)
                        .frame(maxWidth: .infinity, minHeight: Tokens.Size.touchMin)
                        .contentShape(Rectangle())
                }
                .accessibilityIdentifier(TestIds.shared.SAVE_PROGRESS_NOT_NOW)
            }
            .padding(.horizontal, Tokens.Space.xl)
            .padding(.top, Tokens.Space.xl2)
            .padding(.bottom, Tokens.Space.lg)
            .frame(maxWidth: Tokens.Layout.MaxWidth.form)
            .frame(maxWidth: .infinity)
            .onGeometryChange(for: CGFloat.self) { $0.size.height } action: { onContentHeight($0) }
        }
        .scrollBounceBehavior(.basedOnSize)
        .accessibilityIdentifier(TestIds.shared.SAVE_PROGRESS_SHEET)
    }
}

#if DEBUG
    #Preview("Save progress · dark") {
        SaveProgressContent(model: .preview(), onContinueWithEmail: {}, onNotNow: {})
            .background(Color.yb.surfaceRaised)
            .preferredColorScheme(.dark)
    }

    #Preview("Light · large type") {
        SaveProgressContent(model: .preview(), onContinueWithEmail: {}, onNotNow: {})
            .background(Color.yb.surfaceRaised)
            .preferredColorScheme(.light)
            .environment(\.dynamicTypeSize, .accessibility3)
    }
#endif
