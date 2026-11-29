// The frame of the full-screen auth screens (Create account, Sign in, One last step, Please sign in again): a
// navigation title, a scrolling form centred at the form width, and the main button pinned at the bottom (it rides
// above the keyboard). `onClose` adds a Back button for screens shown as a full-screen cover; inside the welcome
// NavigationStack the system Back button is used instead. No title (the screens with no way back, shown outside a
// NavigationStack): no navigation bar, and the form keeps the same top space.
import SwiftUI

struct AuthScaffold<Content: View, Bottom: View>: View {
    let title: LocalizedStringResource?
    var onClose: (() -> Void)?
    @ViewBuilder let content: Content
    @ViewBuilder let bottom: Bottom

    var body: some View {
        if let title {
            form
                .navigationTitle(Text(title))
                .navigationBarTitleDisplayMode(.inline)
                .toolbar {
                    if let onClose {
                        ToolbarItem(placement: .cancellationAction) {
                            Button(action: onClose) {
                                Label("Back", systemImage: "chevron.backward")
                                    .frame(minWidth: Tokens.Size.touchMin, minHeight: Tokens.Size.touchMin)
                            }
                        }
                    }
                }
        } else {
            form.safeAreaPadding(.top, Tokens.Size.touchMin) // where the navigation bar would be
        }
    }

    private var form: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: Tokens.Space.md) {
                content
            }
            .padding(.horizontal, Tokens.Space.xl)
            .padding(.vertical, Tokens.Space.sm)
            .frame(maxWidth: Tokens.Layout.MaxWidth.form)
            .frame(maxWidth: .infinity)
        }
        .scrollDismissesKeyboard(.interactively)
        .safeAreaInset(edge: .bottom) {
            VStack(spacing: Tokens.Space.sm) {
                bottom
            }
            .padding(.horizontal, Tokens.Space.xl)
            .padding(.top, Tokens.Space.sm)
            .padding(.bottom, Tokens.Space.lg)
            .frame(maxWidth: Tokens.Layout.MaxWidth.form)
            .frame(maxWidth: .infinity)
            .background(Color.yb.background)
        }
        .background(Color.yb.background)
    }
}
