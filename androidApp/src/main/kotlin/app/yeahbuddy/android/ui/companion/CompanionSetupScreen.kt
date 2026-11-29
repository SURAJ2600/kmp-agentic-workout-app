// "Create your companion" / "Edit companion" (s-create-companion, M10 D6/D7): a name (required, placeholder "e.g.
// Rex"), one of six faces, one of five coach styles, and a live preview line in the chosen style's voice ("🦖 Bolt:
// Look at you go!"). M10 follow-up: each style is a card with its name and description; the style decides how hard
// the coach pushes, so the Gentle ↔ Tough slider is gone. Save is on only when the form is valid;
// CompanionSetupStore decides all of it. Opened from first setup, the chat menu, and Profile › Coach.
// M17: editing an existing companion ends with "Reset companion" (s-companion-settings): a 3-choice alert asks first.
package app.yeahbuddy.android.ui.companion

import android.content.res.Configuration
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.yeahbuddy.android.R
import app.yeahbuddy.android.ui.components.YbButton
import app.yeahbuddy.android.ui.components.YbButtonStyle
import app.yeahbuddy.android.ui.components.YbScreenColumn
import app.yeahbuddy.android.ui.components.YbTextField
import app.yeahbuddy.android.ui.components.YbTopBar
import app.yeahbuddy.android.ui.theme.LocalSpacing
import app.yeahbuddy.android.ui.theme.Sizes
import app.yeahbuddy.android.ui.theme.YeahBuddyTheme
import app.yeahbuddy.android.ui.theme.generated.YbTokens
import app.yeahbuddy.companion.CompanionSetupUiState
import app.yeahbuddy.companion.CompanionText
import app.yeahbuddy.model.companion.PersonaPresetDto
import app.yeahbuddy.testing.TestIds

/**
 * [onSave] runs once the server saved it, or reset it (either way the screen is done). [onBack] null = no back arrow
 * (first setup: nothing is behind it).
 */
@Composable
fun CompanionSetupRoute(
    onSave: () -> Unit,
    onBack: (() -> Unit)?,
    viewModel: CompanionSetupViewModel,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val saved by rememberUpdatedState(onSave)
    LaunchedEffect(viewModel) { viewModel.events.collect { saved() } } // SetupEvent.Saved or SetupEvent.Reset
    CompanionSetupScreen(
        state,
        SetupActions(
            viewModel::onName,
            viewModel::onEmoji,
            viewModel::onPersona,
            viewModel::save,
            onBack,
            viewModel::onResetAlert,
            viewModel::reset,
        ),
        modifier,
    )
}

class SetupActions(
    val onName: (String) -> Unit = {},
    val onEmoji: (String) -> Unit = {},
    val onPersona: (String) -> Unit = {},
    val onSave: () -> Unit = {},
    val onBack: (() -> Unit)? = null,
    /** "Reset companion" (true) or the alert's Cancel (false). */
    val onResetAlert: (Boolean) -> Unit = {},
    /** One of the alert's reset buttons: true = also delete memory. */
    val onReset: (Boolean) -> Unit = {},
)

@Composable
fun CompanionSetupScreen(state: CompanionSetupUiState, actions: SetupActions, modifier: Modifier = Modifier) {
    val spacing = LocalSpacing.current
    YbScreenColumn(gap = spacing.lg, scrollable = true, modifier = modifier.testTag(TestIds.COMPANION_SETUP_SCREEN)) {
        actions.onBack?.let { YbTopBar(title = "", onBack = it, centred = false) }
        Text(state.title, style = MaterialTheme.typography.headlineMedium, modifier = Modifier.semantics { heading() })
        if (state.loading) {
            Box(Modifier.fillMaxWidth().heightIn(min = Sizes.setRow), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
        } else {
            SetupForm(state, actions)
        }
    }
}

@Composable
private fun SetupForm(state: CompanionSetupUiState, actions: SetupActions) {
    val spacing = LocalSpacing.current
    Column(verticalArrangement = Arrangement.spacedBy(spacing.lg)) {
        YbTextField(
            value = state.name,
            onValueChange = actions.onName,
            label = CompanionText.NAME_LABEL,
            placeholder = CompanionText.NAME_PLACEHOLDER,
            inputModifier = Modifier.testTag(TestIds.COMPANION_NAME),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
        )
        Section(CompanionText.FACE_LABEL) { FacePicker(state.faces, state.emoji, actions.onEmoji) }
        Section(CompanionText.STYLE_LABEL) { StylePicker(state.personas, state.personaId, actions.onPersona) }
        if (state.previewLine.isNotEmpty()) {
            Text(
                state.previewLine,
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.testTag(TestIds.COMPANION_PREVIEW),
            )
        }
        state.error?.let {
            Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
        }
        YbButton(
            text = CompanionText.SAVE,
            onClick = actions.onSave,
            enabled = state.canSave,
            busy = state.busy,
            modifier = Modifier.padding(top = spacing.sm).testTag(TestIds.COMPANION_SAVE),
        )
        if (state.isEdit) {
            YbButton(
                text = CompanionText.RESET_ROW,
                onClick = { actions.onResetAlert(true) },
                enabled = state.canReset,
                style = YbButtonStyle.DANGER,
                icon = R.drawable.ic_restart_alt,
                modifier = Modifier.padding(top = spacing.lg).testTag(TestIds.COMPANION_RESET_ROW),
            )
            Text(
                CompanionText.RESET_HINT,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = spacing.xs),
            )
        }
    }
    if (state.confirmingReset) {
        ResetCompanionDialog(
            title = state.resetTitle,
            onReset = actions.onReset,
            onCancel = { actions.onResetAlert(false) },
        )
    }
}

@Composable
private fun Section(label: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(LocalSpacing.current.sm)) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        content()
    }
}

@Composable
private fun FacePicker(faces: List<String>, selected: String, onEmoji: (String) -> Unit) {
    Row(
        Modifier.fillMaxWidth().selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(LocalSpacing.current.sm),
    ) {
        faces.forEachIndexed { i, face ->
            val on = face == selected
            Surface(
                shape = RoundedCornerShape(YbTokens.Radius.sm),
                color = optionColor(on),
                border = optionBorder(on),
                modifier = Modifier.weight(1f).heightIn(min = Sizes.touchMin)
                    .selectable(selected = on, role = Role.RadioButton, onClick = { onEmoji(face) })
                    .testTag(TestIds.companionFace(i)),
            ) {
                Box(Modifier.size(Sizes.touchMin), contentAlignment = Alignment.Center) {
                    Text(face, style = MaterialTheme.typography.titleLarge)
                }
            }
        }
    }
}

/** The coach styles, one full-width card each (five fit in the scroll; a description needs the width). */
@Composable
private fun StylePicker(styles: List<PersonaPresetDto>, selected: String?, onStyle: (String) -> Unit) {
    Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(LocalSpacing.current.sm)) {
        styles.forEach { style -> StyleCard(style, style.id == selected, onStyle) }
    }
}

/** TalkBack reads it as one radio button: "Friend, Warm and fun. …, selected". */
@Composable
private fun StyleCard(style: PersonaPresetDto, on: Boolean, onStyle: (String) -> Unit) {
    Surface(
        shape = RoundedCornerShape(YbTokens.Radius.md),
        color = optionColor(on),
        border = optionBorder(on),
        modifier = Modifier.fillMaxWidth().heightIn(min = Sizes.touchMin)
            .selectable(selected = on, role = Role.RadioButton, onClick = { onStyle(style.id) })
            .testTag(TestIds.companionPersona(style.key)),
    ) {
        Column(Modifier.padding(LocalSpacing.current.md)) {
            Text(style.name, style = MaterialTheme.typography.titleSmall)
            Text(
                style.description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** The selected face or style: raised, with a strong outline (like YbOptionCard). */
@Composable
private fun optionColor(on: Boolean) =
    if (on) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.surfaceContainer

@Composable
private fun optionBorder(on: Boolean) =
    if (on) BorderStroke(YbTokens.Border.strong, MaterialTheme.colorScheme.onSurface) else null

@Preview(name = "Dark", uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun CompanionSetupPreview() = YeahBuddyTheme {
    CompanionSetupScreen(
        CompanionSetupUiState(
            personas = listOf(
                PersonaPresetDto("p1", "friend", "Friend", "Warm and fun. Cheers every win, big or small."),
                PersonaPresetDto("p2", "motivator", "Motivator", "High energy. Keeps you going when it gets hard."),
                PersonaPresetDto("p3", "coach", "Real coach", "Honest and demanding. Pushes you, explains the plan."),
            ),
            name = "Bolt",
            personaId = "p1",
            previewLine = CompanionText.preview("🦖", "Bolt", "Look at you go! Every rep counts."),
            canSave = true,
            loading = false,
        ),
        SetupActions(),
        Modifier.fillMaxSize(),
    )
}
