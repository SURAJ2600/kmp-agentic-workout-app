// The active session on a wide window (s-ad-session: iPad, iPhone Duo open flat, landscape Split View ≥ 840 pt):
// the course becomes a vertical supporting pane on the left (every exercise, done ones in the split hue, where you
// are, Add exercise) and logging stays on the right with the same steppers, rows and the one orange action.
// SessionView picks it from the size class + the real width, never from the device.
// Not built: the tabletop posture (s-ad-tabletop / s-ad-rest, numbers above the hinge, controls below). It needs
// SwiftUI's `onHingeChange`, which the installed SDK (Xcode 26.1.1) doesn't have yet; tracked for when it ships.
// Android twin: ui/workout/SessionLayouts.kt.
import Shared
import SwiftUI

struct SessionCoursePane: View {
    let session: ActiveSession
    let onSelect: (String) -> Void
    let onAddExercise: () -> Void

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: Tokens.Space.xs) {
                ForEach(session.course, id: \.workoutExerciseId) { step in
                    CoursePaneRow(step: step, hue: SplitArt.color(session.split) ?? Color.yb.text) {
                        onSelect(step.workoutExerciseId)
                    }
                }
                Button(action: onAddExercise) {
                    YBButtonLabel(title: "Add exercise", systemImage: "plus")
                }
                .buttonStyle(YBButtonStyle(kind: .tonal))
                .accessibilityIdentifier(TestIds.shared.SESSION_ADD_EXERCISE)
                .padding(.top, Tokens.Space.md)
            }
            .padding(.horizontal, Tokens.Space.lg)
            .padding(.vertical, Tokens.Space.lg)
        }
        .background(Color.yb.surface)
        .accessibilityIdentifier(TestIds.shared.SESSION_COURSE)
    }
}

/// "③ Barbell row · Now": a number in a circle (filled in the split hue when done, ringed when current).
private struct CoursePaneRow: View {
    let step: CourseStep
    let hue: Color
    let onTap: () -> Void

    var body: some View {
        Button(action: onTap) {
            HStack(spacing: Tokens.Space.md) {
                Text(verbatim: "\(step.number)")
                    .ybTextStyle(.labelL)
                    .foregroundStyle(step.done ? Color.yb.background : Color.yb.text)
                    .frame(width: Tokens.Size.pictogram, height: Tokens.Size.pictogram)
                    .background(step.done ? hue : Color.yb.surfaceRaised, in: Circle())
                    .overlay {
                        Circle().strokeBorder(
                            step.current ? hue : Color.yb.outline,
                            lineWidth: step.current ? Tokens.Border.strong : Tokens.Border.hairline
                        )
                    }
                Text(verbatim: step.name)
                    .ybTextStyle(.titleM)
                    .foregroundStyle(Color.yb.text)
                    .frame(maxWidth: .infinity, alignment: .leading)
                if step.current {
                    Text("Now")
                        .ybTextStyle(.labelM)
                        .foregroundStyle(Color.yb.text)
                } else if step.done {
                    Image(systemName: "checkmark")
                        .foregroundStyle(Color.yb.textSecondary)
                        .accessibilityHidden(true)
                }
            }
            .padding(.horizontal, Tokens.Space.sm)
            .frame(minHeight: Tokens.Size.setRow)
            .background(
                step.current ? Color.yb.surfaceRaised : Color.clear,
                in: RoundedRectangle(cornerRadius: Tokens.Radius.md)
            )
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel(Text("Exercise \(step.number), \(step.name)"))
        .accessibilityValue(step.done ? Text("Done") : Text(verbatim: ""))
        .accessibilityAddTraits(step.current ? .isSelected : [])
    }
}

#if DEBUG
    #Preview("Wide session · dark", traits: .landscapeLeft) {
        SessionContent(session: WorkoutPreviewData.session(), isWide: true)
            .preferredColorScheme(.dark)
    }
#endif
