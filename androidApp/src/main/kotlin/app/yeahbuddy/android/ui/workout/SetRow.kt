// The set table under the steppers (`.setrows`): a small header, then one 64dp row per set in three looks —
// done (no fill, check filled), current (raised, 2dp text-coloured ring: the set the steppers edit) and upcoming
// (surface, dimmed numbers). Tap kg or reps to type a value; tap the circle to tick / un-tick; long-press (or the
// TalkBack action) to remove a set. Done is shown with an icon AND colour, never colour alone.
package app.yeahbuddy.android.ui.workout

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import app.yeahbuddy.android.R
import app.yeahbuddy.android.ui.theme.LocalSpacing
import app.yeahbuddy.android.ui.theme.Sizes
import app.yeahbuddy.android.ui.theme.YbColors
import app.yeahbuddy.android.ui.theme.generated.YbTokens
import app.yeahbuddy.testing.TestIds
import app.yeahbuddy.workout.CurrentExercise
import app.yeahbuddy.workout.SetRow

private val NumberColumn = Sizes.touchMin - YbTokens.Space.xl // 28dp, the design's first column
private val WeightColumn = Sizes.setRow
private val RepsColumn = Sizes.touchMin
private val TickVisual = YbTokens.Space.xl4 // 40dp circle inside a 48dp target

/** What a row can ask for. */
internal class SetRowActions(
    val onToggle: (SetRow) -> Unit,
    val onEditWeight: (SetRow) -> Unit,
    val onEditReps: (SetRow) -> Unit,
    val onRemove: (SetRow) -> Unit,
)

@Composable
internal fun SetTable(exercise: CurrentExercise, unit: String, actions: SetRowActions, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(LocalSpacing.current.xs)) {
        SetHeader(unit, exercise.timeBased)
        exercise.sets.forEach { set ->
            key(set.setId) {
                SetRowItem(set, current = set.setId == exercise.nextSetId, timeBased = exercise.timeBased, actions)
            }
        }
    }
}

@Composable
private fun SetHeader(unit: String, timeBased: Boolean) {
    val style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium)
    val color = YbColors.textTertiary
    RowFrame(Modifier.heightIn(min = LocalSpacing.current.xl2)) {
        Text(stringResource(R.string.session_col_set), Modifier.width(NumberColumn), style = style, color = color)
        Text(stringResource(R.string.session_col_previous), Modifier.weight(1f), style = style, color = color)
        if (timeBased) {
            HeaderCell(stringResource(R.string.session_col_time), WeightColumn + RepsColumn, style, color)
        } else {
            HeaderCell(unit, WeightColumn, style, color)
            HeaderCell(stringResource(R.string.session_col_reps), RepsColumn, style, color)
        }
        Box(Modifier.width(Sizes.touchMin))
    }
}

@Composable
private fun HeaderCell(text: String, width: Dp, style: TextStyle, color: Color) =
    Text(text, Modifier.width(width), style = style, color = color, textAlign = TextAlign.End)

@Composable
private fun SetRowItem(set: SetRow, current: Boolean, timeBased: Boolean, actions: SetRowActions) {
    val removeLabel = stringResource(R.string.session_remove_set)
    val shape = RoundedCornerShape(YbTokens.Radius.sm)
    val background = when {
        set.completed -> Color.Transparent
        current -> MaterialTheme.colorScheme.surfaceContainerHigh
        else -> MaterialTheme.colorScheme.surfaceContainer
    }
    RowFrame(
        Modifier
            .heightIn(min = Sizes.setRow)
            .clip(shape)
            .background(background)
            .then(
                if (current) {
                    Modifier.border(
                        YbTokens.Border.strong,
                        MaterialTheme.colorScheme.onSurface,
                        shape,
                    )
                } else {
                    Modifier
                },
            )
            .pointerInput(set.setId) { detectTapGestures(onLongPress = { actions.onRemove(set) }) }
            .semantics {
                customActions = listOf(
                    CustomAccessibilityAction(removeLabel) {
                        actions.onRemove(set)
                        true
                    },
                )
            }
            .testTag(TestIds.SESSION_SET_ROW),
    ) {
        Text(
            "${set.number}",
            Modifier.width(NumberColumn),
            style = numeralAt(MaterialTheme.typography.titleLarge),
            color = if (current) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            set.previous.orEmpty(),
            Modifier.weight(1f),
            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Normal),
            color = YbColors.textTertiary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        SetValues(set, current, timeBased, actions)
        Tick(set, current) { actions.onToggle(set) }
    }
}

/** kg and reps (or the time), each tappable to type a value. */
@Composable
private fun SetValues(set: SetRow, current: Boolean, timeBased: Boolean, actions: SetRowActions) {
    val valueColor = when {
        set.completed -> MaterialTheme.colorScheme.onSurfaceVariant
        current -> MaterialTheme.colorScheme.onSurface
        else -> YbColors.textTertiary
    }
    if (timeBased) {
        ValueCell(set.duration, WeightColumn + RepsColumn, valueColor, null, null)
    } else {
        ValueCell(set.weight, WeightColumn, valueColor, stringResource(R.string.session_weight_type)) {
            actions.onEditWeight(set)
        }
        ValueCell(set.repsText, RepsColumn, valueColor, stringResource(R.string.session_reps_type)) {
            actions.onEditReps(set)
        }
    }
}

@Composable
private fun RowFrame(modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) {
    val spacing = LocalSpacing.current
    Row(
        modifier.fillMaxWidth().padding(start = spacing.md, end = spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(spacing.sm),
        content = content,
    )
}

@Composable
private fun ValueCell(text: String, width: Dp, color: Color, editLabel: String?, onClick: (() -> Unit)?) {
    Box(
        Modifier
            .width(width)
            .heightIn(min = Sizes.touchMin)
            .then(if (onClick != null) Modifier.clickable(onClickLabel = editLabel, onClick = onClick) else Modifier),
        contentAlignment = Alignment.CenterEnd,
    ) {
        Text(text.ifEmpty { "–" }, style = numeralAt(MaterialTheme.typography.titleLarge), color = color)
    }
}

@Composable
private fun Tick(set: SetRow, current: Boolean, onToggle: () -> Unit) {
    val label = stringResource(R.string.session_set_label, set.number)
    val state = stringResource(if (set.completed) R.string.session_set_done else R.string.session_set_not_done)
    val ring = if (current) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outline
    Box(
        Modifier
            .size(Sizes.touchMin)
            .toggleable(value = set.completed, role = Role.Checkbox, onValueChange = { onToggle() })
            .semantics {
                contentDescription = label
                stateDescription = state
            }
            .testTag(TestIds.SESSION_SET_CHECK),
        contentAlignment = Alignment.Center,
    ) {
        val circle = Modifier.size(TickVisual).clip(CircleShape)
        if (set.completed) {
            Box(circle.background(MaterialTheme.colorScheme.primary), contentAlignment = Alignment.Center) {
                Icon(painterResource(R.drawable.ic_check), null, tint = MaterialTheme.colorScheme.onPrimary)
            }
        } else {
            Box(circle.border(YbTokens.Border.strong, ring, CircleShape), contentAlignment = Alignment.Center) {
                if (current) {
                    Icon(
                        painterResource(R.drawable.ic_check),
                        null,
                        tint = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
        }
    }
}
