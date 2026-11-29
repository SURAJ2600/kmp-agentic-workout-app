// One program (s-program-detail): a header in the split's tint and band, the Gym / Home / Bodyweight switch (only
// when siblings exist), level and length, a numbered list "Barbell row · 80 kg · 4 × 8", "1 exercise unavailable"
// when the catalog hid some, and one orange "Start workout". Android twin: ui/workout/ProgramDetailScreen.kt.
import Shared
import SwiftUI

struct ProgramDetailView: View {
    let model: ProgramDetailModel
    let programId: String
    let onStart: (String) -> Void
    /// The program was hidden or removed: go back to the list.
    var onNotFound: () -> Void = {}

    var body: some View {
        ProgramDetailContentView(
            content: model.content,
            onSelectVariant: { model.selectVariant($0) },
            onStart: onStart
        )
        .task(id: programId) { await model.show(programId) }
        .onChange(of: model.content.isNotFound) { _, gone in
            if gone {
                onNotFound()
            }
        }
    }
}

struct ProgramDetailContentView: View {
    let content: ProgramDetailContent
    var onSelectVariant: (String) -> Void = { _ in }
    var onStart: (String) -> Void = { _ in }

    var body: some View {
        Group {
            switch content {
            case .loading:
                ProgressView().tint(Color.yb.textSecondary)
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
            case .notFound:
                Text("This program is no longer available.")
                    .ybTextStyle(.bodyL)
                    .foregroundStyle(Color.yb.text)
                    .padding(Tokens.Space.xl)
                    .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
            case let .program(program):
                ProgramBody(program: program, onSelectVariant: onSelectVariant)
                    .safeAreaInset(edge: .bottom, spacing: 0) {
                        Button {
                            onStart(program.id)
                        } label: {
                            YBButtonLabel(title: "Start workout", systemImage: "play.fill")
                        }
                        .buttonStyle(YBButtonStyle(kind: .accent))
                        .accessibilityIdentifier(TestIds.shared.PROGRAM_START)
                        .padding(.horizontal, Tokens.Space.xl)
                        .padding(.vertical, Tokens.Space.md)
                        .background(Color.yb.background)
                    }
            }
        }
        .background(Color.yb.background)
        .navigationBarTitleDisplayMode(.inline)
        .accessibilityIdentifier(TestIds.shared.PROGRAM_DETAIL)
    }
}

private struct ProgramBody: View {
    let program: ProgramDetail
    let onSelectVariant: (String) -> Void

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: Tokens.Space.lg) {
                header
                if program.variants.count > 1 {
                    Picker("Equipment", selection: Binding(
                        get: { program.variants.first(where: \.selected)?.programId ?? program.id },
                        set: { onSelectVariant($0) }
                    )) {
                        ForEach(program.variants, id: \.programId) { variant in
                            Text(verbatim: variant.label).tag(variant.programId)
                        }
                    }
                    .pickerStyle(.segmented)
                    .accessibilityIdentifier(TestIds.shared.PROGRAM_VARIANT)
                }
                HStack(spacing: Tokens.Space.sm) {
                    Label { Text(verbatim: program.level) } icon: { Image(systemName: "stairs") }
                    Text(verbatim: "·").accessibilityHidden(true)
                    Text(verbatim: program.summary)
                }
                .ybTextStyle(.bodyM)
                .foregroundStyle(Color.yb.textSecondary)
                if let unavailable = program.unavailable {
                    YBBanner(text: "\(unavailable)", tone: .warning)
                }
                VStack(spacing: Tokens.Space.sm) {
                    ForEach(program.items, id: \.number) { item in
                        ProgramItemRowView(item: item)
                    }
                }
            }
            .padding(.horizontal, Tokens.Space.xl)
            .padding(.bottom, Tokens.Space.lg)
            .frame(maxWidth: Tokens.Layout.MaxWidth.reading)
            .frame(maxWidth: .infinity)
        }
    }

    private var header: some View {
        let hue = SplitArt.color(program.split) ?? Color.yb.outlineStrong
        return HStack(spacing: Tokens.Space.lg) {
            SplitRoundel(split: program.split, size: Tokens.Size.stepper)
            VStack(alignment: .leading, spacing: Tokens.Space.xxs) {
                Text(verbatim: program.name)
                    .ybTextStyle(.headlineM)
                    .foregroundStyle(Color.yb.text)
                    .accessibilityAddTraits(.isHeader)
                Text(verbatim: [program.splitLabel, program.muscles].compactMap(\.self).joined(separator: " · "))
                    .ybTextStyle(.bodyM)
                    .foregroundStyle(Color.yb.textSecondary)
            }
            Spacer(minLength: 0)
        }
        .padding(Tokens.Space.lg)
        .background(hue.opacity(Tokens.Color.Split.tintAlpha), in: RoundedRectangle(cornerRadius: Tokens.Radius.md))
        .overlay(alignment: .leading) {
            UnevenRoundedRectangle(topLeadingRadius: Tokens.Radius.md, bottomLeadingRadius: Tokens.Radius.md)
                .fill(hue)
                .frame(width: Tokens.Border.splitBand)
        }
        .padding(.top, Tokens.Space.sm)
    }
}

private struct ProgramItemRowView: View {
    let item: ProgramItemRow

    var body: some View {
        HStack(spacing: Tokens.Space.md) {
            Text(verbatim: "\(item.number)")
                .ybTextStyle(.labelL)
                .foregroundStyle(Color.yb.textSecondary)
                .frame(width: SetTableLayout.number, alignment: .leading)
            VStack(alignment: .leading, spacing: Tokens.Space.xxs) {
                Text(verbatim: item.name)
                    .ybTextStyle(.titleM)
                    .foregroundStyle(Color.yb.text)
                if let weight = item.weight {
                    Text(verbatim: weight)
                        .ybTextStyle(.bodyM)
                        .foregroundStyle(Color.yb.textSecondary)
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            Text(verbatim: item.setsReps)
                .ybTextStyle(.titleM)
                .monospacedDigit()
                .foregroundStyle(Color.yb.text)
        }
        .padding(.horizontal, Tokens.Space.lg)
        .frame(minHeight: Tokens.Size.setRow)
        .background(Color.yb.surface, in: RoundedRectangle(cornerRadius: Tokens.Radius.sm))
        .accessibilityElement(children: .combine)
    }
}

extension ProgramDetailContent {
    var isNotFound: Bool {
        if case .notFound = self {
            return true
        }
        return false
    }
}

#if DEBUG
    #Preview("Program detail · dark") {
        NavigationStack {
            ProgramDetailContentView(content: .program(WorkoutPreviewData.programDetail()))
        }
        .preferredColorScheme(.dark)
    }

    #Preview("Program detail · light, large type") {
        NavigationStack {
            ProgramDetailContentView(content: .program(WorkoutPreviewData.programDetail()))
        }
        .preferredColorScheme(.light)
        .environment(\.dynamicTypeSize, .accessibility3)
    }
#endif
