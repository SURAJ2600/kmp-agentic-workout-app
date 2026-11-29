// s-injuries: "Anything we should train around?" A front/back body map, the picked areas as named chips (tap ✕ to
// remove; the chips are also the map's text alternative), "Turn around" to flip the figure (a caption over it names
// the side shown), a free-text box and the
// "not medical advice" line. "Other" (anything not on the map) is a chip of its own. The store keeps one note per
// area, so the free text goes with the first picked area ("Added to Left knee."), as on Android; it waits for a pick.
// Android twin: ui/onboarding/InjuriesStep.kt.
import Shared
import SwiftUI

struct InjuriesStep: View {
    let model: OnboardingModel
    @State private var view: BodyView = .front
    @State private var note = ""

    private var injuries: [InjuryDto] {
        model.state.answers.injuries
    }

    var body: some View {
        QuestionHeader(
            caption: nil,
            title: "Anything we should train around?",
            help: "Tap areas that hurt or that you want to protect."
        )
        .padding(.bottom, Tokens.Space.md)
        // Which side is shown, with the figure; "Turn around" flips it.
        Text(InjuryNote.viewCaption(for: view))
            .ybTextStyle(.caption)
            .foregroundStyle(Color.yb.textSecondary)
            .frame(maxWidth: .infinity)
            .padding(.bottom, Tokens.Space.xs)
            .accessibilityIdentifier(TestIds.shared.ONBOARDING_BODY_MAP_VIEW)
        BodyMapView(view: view, injuries: injuries) { region in
            model.toggleInjury(bodyArea: region.bodyArea, side: region.side)
        }
        .frame(maxWidth: .infinity)
        HStack(alignment: .top, spacing: Tokens.Space.lg) {
            SelectedInjuries(
                injuries: injuries,
                onRemove: { injury in
                    // No side removes the whole entry, "both" included (BodyMap.toggleInjury).
                    model.toggleInjury(bodyArea: injury.bodyArea, side: nil)
                },
                onAddOther: { model.toggleInjury(bodyArea: InjuryNote.other, side: nil) }
            )
            Spacer(minLength: 0)
            Button {
                view = view == .front ? .back : .front
            } label: {
                Label("Turn around", systemImage: "arrow.triangle.2.circlepath")
                    .ybTextStyle(.labelM)
                    .foregroundStyle(Color.yb.text)
                    .padding(.horizontal, Tokens.Space.md)
                    .frame(minHeight: Tokens.Size.touchMin)
                    .overlay {
                        RoundedRectangle(cornerRadius: Tokens.Radius.sm)
                            .strokeBorder(Color.yb.outlineStrong, lineWidth: Tokens.Border.hairline)
                    }
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityLabel(Text("Turn around"))
            .accessibilityValue(Text(view == .front ? "Showing the front" : "Showing the back"))
            .accessibilityIdentifier(TestIds.shared.ONBOARDING_BODY_MAP_FLIP)
        }
        .padding(.top, Tokens.Space.md)
        YBTextField(
            label: "Anything else?",
            text: $note,
            placeholder: "E.g. sore on deep squats since March",
            help: InjuryNote.caption(for: InjuryNote.target(in: injuries)),
            testId: TestIds.shared.ONBOARDING_INJURY_NOTE
        )
        .disabled(InjuryNote.target(in: injuries) == nil)
        .padding(.top, Tokens.Space.lg)
        .onAppear { note = InjuryNote.target(in: injuries)?.note ?? "" }
        .onChange(of: InjuryNote.target(in: injuries)?.bodyArea) { _, _ in
            note = InjuryNote.target(in: injuries)?.note ?? "" // the first pick changed: show its note
        }
        .onChange(of: note) { _, text in
            if let target = InjuryNote.target(in: injuries), text != (target.note ?? "") {
                model.setInjuryNote(bodyArea: target.bodyArea, note: text)
            }
        }
        Text("Training support, not medical advice. Sharp or lasting pain: see a professional.")
            .ybTextStyle(.caption)
            .foregroundStyle(Color.yb.textSecondary)
            .padding(.top, Tokens.Space.sm)
    }
}

/// Where the free text goes: the note of the first picked area.
enum InjuryNote {
    /// The API's area for anything not on the map.
    static let other = "other"

    static func target(in injuries: [InjuryDto]) -> InjuryDto? {
        injuries.first
    }

    static func caption(for target: InjuryDto?) -> LocalizedStringResource {
        guard let target else { return "Pick an area first." }
        return "Added to \(ProfileTexts.injuryName(bodyArea: target.bodyArea, side: target.side))."
    }

    /// The caption over the figure: the side shown (the design's "Back of body" over the button read as a label
    /// for the view on screen; the owner, 2026-11-24).
    static func viewCaption(for view: BodyView) -> LocalizedStringResource {
        view == .front ? "Front of body" : "Back of body"
    }
}

/// "Selected" and a chip per picked area, each with ✕ to remove it.
private struct SelectedInjuries: View {
    let injuries: [InjuryDto]
    let onRemove: (InjuryDto) -> Void
    let onAddOther: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: Tokens.Space.sm) {
            Text("Selected").ybTextStyle(.caption).foregroundStyle(Color.yb.textSecondary)
            if injuries.isEmpty {
                Text("Nothing yet").ybTextStyle(.bodyM).foregroundStyle(Color.yb.textTertiary)
            }
            ForEach(injuries, id: \.bodyArea) { injury in
                let name = ProfileTexts.injuryName(bodyArea: injury.bodyArea, side: injury.side)
                Button {
                    onRemove(injury)
                } label: {
                    Label { Text(verbatim: name) } icon: { Image(systemName: "xmark") }
                        .ybTextStyle(.labelM)
                        .foregroundStyle(Color.yb.warning)
                        .padding(.horizontal, Tokens.Space.md)
                        .frame(minHeight: Self.chipHeight)
                        .overlay {
                            RoundedRectangle(cornerRadius: Tokens.Radius.sm)
                                .strokeBorder(Color.yb.warning, lineWidth: Tokens.Border.hairline)
                        }
                        .frame(minHeight: Tokens.Size.touchMin)
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityLabel(Text("Remove \(name)"))
                .accessibilityIdentifier("\(TestIds.shared.ONBOARDING_INJURY_CHIP)_\(injury.bodyArea)")
            }
            if !injuries.contains(where: { $0.bodyArea == InjuryNote.other }) {
                Button(action: onAddOther) {
                    Label("Other", systemImage: "plus")
                        .ybTextStyle(.labelM)
                        .foregroundStyle(Color.yb.text)
                        .padding(.horizontal, Tokens.Space.md)
                        .frame(minHeight: Self.chipHeight)
                        .overlay {
                            RoundedRectangle(cornerRadius: Tokens.Radius.sm)
                                .strokeBorder(Color.yb.outlineStrong, lineWidth: Tokens.Border.hairline)
                        }
                        .frame(minHeight: Tokens.Size.touchMin)
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityLabel(Text("Add other"))
                .accessibilityIdentifier("\(TestIds.shared.ONBOARDING_INJURY_CHIP)_\(InjuryNote.other)_add")
            }
        }
    }

    private static let chipHeight: CGFloat = 32
}
