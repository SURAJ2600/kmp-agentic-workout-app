// The session's steppers (`.stepper`): 56dp round − and + buttons around a 64sp numeral with its unit. One tap = one
// step (2.5 kg / 5 lb, 1 rep, 15 s — the shared store decides). Tapping the number opens the number keyboard
// (NumberEntryDialog) to type a value like "62.5" instead of stepping to it.
package app.yeahbuddy.android.ui.workout

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import app.yeahbuddy.android.R
import app.yeahbuddy.android.ui.theme.LocalSpacing
import app.yeahbuddy.android.ui.theme.Sizes
import app.yeahbuddy.testing.TestIds

/** [value] "" (nothing set yet) shows a dash. [onValueClick] null = the number can't be typed. */
@Composable
internal fun Stepper(
    value: String,
    unit: String,
    spec: StepperSpec,
    onStep: (steps: Int) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onValueClick: (() -> Unit)? = null,
) {
    val spacing = LocalSpacing.current
    Row(
        modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(spacing.sm),
    ) {
        StepButton(R.drawable.ic_remove, stringResource(spec.decreaseLabel), enabled, spec.minusTag) { onStep(-1) }
        val editLabel = if (spec.editLabel != 0) stringResource(spec.editLabel) else null
        Row(
            Modifier
                .weight(1f)
                .heightIn(min = Sizes.stepper)
                .then(
                    if (onValueClick != null && enabled) {
                        Modifier.clickable(onClickLabel = editLabel, onClick = onValueClick)
                    } else {
                        Modifier
                    },
                )
                .testTag(spec.valueTag),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                value.ifEmpty { EMPTY },
                style = MaterialTheme.typography.displayLarge,
                color = if (value.isEmpty()) {
                    MaterialTheme.colorScheme.onSurfaceVariant
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
                textAlign = TextAlign.Center,
            )
            if (unit.isNotEmpty()) {
                Text(
                    " $unit",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.align(Alignment.Bottom),
                )
            }
        }
        StepButton(R.drawable.ic_add, stringResource(spec.increaseLabel), enabled, spec.plusTag) { onStep(1) }
    }
}

@Composable
private fun StepButton(icon: Int, label: String, enabled: Boolean, tag: String, onClick: () -> Unit) {
    FilledIconButton(
        onClick = onClick,
        enabled = enabled,
        shape = CircleShape,
        colors = IconButtonDefaults.filledIconButtonColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            contentColor = MaterialTheme.colorScheme.onSurface,
        ),
        modifier = Modifier.size(Sizes.stepper).testTag(tag),
    ) {
        Icon(painterResource(icon), contentDescription = label)
    }
}

/**
 * The number keyboard for a weight or reps value. [initial] is pre-selected so typing replaces it. The shared store
 * parses the text ("62,5" works) and ignores anything that isn't a number.
 */
@Composable
internal fun NumberEntryDialog(
    title: String,
    initial: String,
    decimal: Boolean,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var text by rememberSaveable(stateSaver = TextFieldValue.Saver) {
        mutableStateOf(TextFieldValue(initial, TextRange(0, initial.length)))
    }
    val focus = remember { FocusRequester() }
    val done = {
        onConfirm(text.text)
        onDismiss()
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.semantics { testTagsAsResourceId = true },
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                singleLine = true,
                textStyle = MaterialTheme.typography.displayMedium,
                keyboardOptions = KeyboardOptions(
                    keyboardType = if (decimal) KeyboardType.Decimal else KeyboardType.Number,
                    imeAction = ImeAction.Done,
                ),
                keyboardActions = KeyboardActions(onDone = { done() }),
                modifier = Modifier.focusRequester(focus).testTag(TestIds.SESSION_KEYPAD_FIELD),
            )
        },
        confirmButton = {
            TextButton(onClick = done, modifier = Modifier.testTag(TestIds.SESSION_KEYPAD_DONE)) {
                Text(stringResource(R.string.session_keypad_done), color = MaterialTheme.colorScheme.onSurface)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.session_cancel), color = MaterialTheme.colorScheme.onSurface)
            }
        },
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
    )
    LaunchedEffect(Unit) { focus.requestFocus() }
}

private const val EMPTY = "–"

/** What one stepper edits: its labels for TalkBack and its E2E ids. */
internal data class StepperSpec(
    val decreaseLabel: Int,
    val increaseLabel: Int,
    val editLabel: Int,
    val minusTag: String,
    val valueTag: String,
    val plusTag: String,
) {
    companion object {
        val Weight = StepperSpec(
            R.string.session_weight_decrease,
            R.string.session_weight_increase,
            R.string.session_weight_type,
            TestIds.SESSION_WEIGHT_MINUS,
            TestIds.SESSION_WEIGHT_VALUE,
            TestIds.SESSION_WEIGHT_PLUS,
        )
        val Reps = StepperSpec(
            R.string.session_reps_decrease,
            R.string.session_reps_increase,
            R.string.session_reps_type,
            TestIds.SESSION_REPS_MINUS,
            TestIds.SESSION_REPS_VALUE,
            TestIds.SESSION_REPS_PLUS,
        )
        val Duration = StepperSpec(
            R.string.session_time_decrease,
            R.string.session_time_increase,
            0, // time is stepped only (no typing)
            TestIds.SESSION_DURATION_MINUS,
            TestIds.SESSION_DURATION_VALUE,
            TestIds.SESSION_DURATION_PLUS,
        )
    }
}
