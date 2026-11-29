// s-injuries: the body map (front, or back after "Turn around"), an "Other" chip for anything not on the map, the
// picked areas as named warning chips (the map's text alternative: tapping one removes it), a free-text note and the
// disclaimer. The caption over the figure names the side shown ("Front of body"); the design puts "Back of body" over
// "Turn around" as the button's target, which read as a label for the view on screen (the owner, 2026-11-24). At 2 dp
// per unit the map is 240dp wide, so on a phone the chips sit under it instead of beside it (design delta: the 48dp
// joint targets win); windows wide enough get the design's side-by-side layout.
package app.yeahbuddy.android.ui.onboarding

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.yeahbuddy.android.R
import app.yeahbuddy.android.ui.components.YbChip
import app.yeahbuddy.android.ui.components.YbTextField
import app.yeahbuddy.android.ui.theme.LocalSpacing
import app.yeahbuddy.android.ui.theme.YbColors
import app.yeahbuddy.model.account.InjuryDto
import app.yeahbuddy.profile.BodyMap
import app.yeahbuddy.profile.BodyView
import app.yeahbuddy.profile.ProfileRules
import app.yeahbuddy.testing.TestIds

@Composable
internal fun InjuriesFields(injuries: List<InjuryDto>, actions: InjuryActions, modifier: Modifier = Modifier) {
    val spacing = LocalSpacing.current
    var view by rememberSaveable { mutableStateOf(BodyView.FRONT) }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(spacing.md)) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val map = @Composable {
                // Which side is shown, with the figure ("Front of body" / "Back of body"); "Turn around" flips it.
                val shown = when (view) {
                    BodyView.FRONT -> R.string.injuries_front_of_body
                    BodyView.BACK -> R.string.injuries_back_of_body
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        stringResource(shown),
                        style = MaterialTheme.typography.bodySmall,
                        color = YbColors.textTertiary,
                        modifier = Modifier.padding(bottom = spacing.xs).testTag(TestIds.ONBOARDING_BODY_MAP_VIEW),
                    )
                    BodyMapCanvas(view, injuries, onToggle = { actions.onToggle(it.bodyArea, it.side) })
                }
            }
            val side = @Composable { mod: Modifier ->
                PickedColumn(injuries, actions, onFlip = { view = view.flipped() }, modifier = mod)
            }
            if (maxWidth >= SIDE_BY_SIDE_MIN) {
                Row(horizontalArrangement = Arrangement.spacedBy(spacing.lg)) {
                    map()
                    side(Modifier.weight(1f))
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(spacing.md)) {
                    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) { map() }
                    side(Modifier.fillMaxWidth())
                }
            }
        }
        NoteField(injuries, actions.onNoteChange)
        Text(
            stringResource(R.string.injuries_disclaimer),
            style = MaterialTheme.typography.bodySmall,
            color = YbColors.textTertiary,
        )
    }
}

/** "Selected" + the picked chips, then "Turn around" and "Other". */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PickedColumn(
    injuries: List<InjuryDto>,
    actions: InjuryActions,
    onFlip: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = LocalSpacing.current
    Column(modifier, verticalArrangement = Arrangement.spacedBy(spacing.sm)) {
        Caption(stringResource(R.string.injuries_selected))
        if (injuries.isEmpty()) {
            Text(
                stringResource(R.string.injuries_none),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(spacing.sm)) {
            injuries.forEach { injury ->
                val label = injuryLabel(injury.bodyArea, injury.side)
                YbChip(
                    text = label,
                    onClick = { removeInjury(injury, actions) },
                    icon = R.drawable.ic_close,
                    warning = true,
                    modifier = Modifier.testTag("${TestIds.ONBOARDING_INJURY_CHIP}_${injury.bodyArea}"),
                )
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(spacing.sm)) {
            YbChip(
                text = stringResource(R.string.injuries_turn_around),
                onClick = onFlip,
                icon = R.drawable.ic_sync,
                modifier = Modifier.testTag(TestIds.ONBOARDING_BODY_MAP_FLIP),
            )
            val otherPicked = injuries.any { it.bodyArea == OTHER }
            if (!otherPicked) {
                YbChip(
                    text = injuryLabel(OTHER, null),
                    onClick = { actions.onToggle(OTHER, null) },
                    selected = false,
                    modifier = Modifier.testTag("${TestIds.ONBOARDING_INJURY_CHIP}_${OTHER}_add"),
                )
            }
        }
    }
}

/** A chip removes its whole entry: both sides of a "both" one (each toggle takes one side off). */
private fun removeInjury(injury: InjuryDto, actions: InjuryActions) {
    if (injury.side == ProfileRules.SIDE_BOTH) {
        actions.onToggle(injury.bodyArea, ProfileRules.SIDE_LEFT)
        actions.onToggle(injury.bodyArea, ProfileRules.SIDE_RIGHT)
    } else {
        actions.onToggle(injury.bodyArea, injury.side)
    }
}

/** The note goes with the first picked area (the store keeps one note per area); it waits for a pick. */
@Composable
private fun NoteField(injuries: List<InjuryDto>, onNoteChange: (String, String) -> Unit) {
    val first = injuries.firstOrNull()
    YbTextField(
        value = first?.note.orEmpty(),
        onValueChange = { note -> first?.let { onNoteChange(it.bodyArea, note) } },
        label = stringResource(R.string.injuries_note),
        enabled = first != null,
        help = if (first == null) {
            stringResource(R.string.injuries_note_pick)
        } else {
            stringResource(R.string.injuries_note_for, injuryLabel(first.bodyArea, first.side))
        },
        inputModifier = Modifier.testTag(TestIds.ONBOARDING_INJURY_NOTE),
    )
}

@Composable
private fun Caption(text: String) =
    Text(text, style = MaterialTheme.typography.bodySmall, color = YbColors.textTertiary)

private fun BodyView.flipped() = if (this == BodyView.FRONT) BodyView.BACK else BodyView.FRONT

private const val OTHER = "other"

/** Map (240) + gap + a chip column of ~140dp. */
private val SIDE_BY_SIDE_MIN = (BodyMap.VIEW_WIDTH * BodyMap.MIN_SCALE).dp + 156.dp

internal class InjuryActions(
    val onToggle: (bodyArea: String, side: String?) -> Unit,
    val onNoteChange: (bodyArea: String, note: String) -> Unit,
)
