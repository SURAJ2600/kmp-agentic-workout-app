// The chat's fixed parts around the messages: the header (face in a round chip, name, persona; the menu with
// "Edit companion") and the input row (field + Send, the "1850 / 2000" counter under it from 1,800 characters).
// No credits line: ChatHeader.showCredits stays false until M08 (M10 D2).
package app.yeahbuddy.android.ui.companion

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import app.yeahbuddy.android.R
import app.yeahbuddy.android.ui.components.YbTextField
import app.yeahbuddy.android.ui.theme.LocalSpacing
import app.yeahbuddy.android.ui.theme.Sizes
import app.yeahbuddy.companion.ChatHeader
import app.yeahbuddy.companion.ChatUiState
import app.yeahbuddy.companion.CompanionText
import app.yeahbuddy.testing.TestIds

@Composable
fun ChatHeaderBar(header: ChatHeader, onEditCompanion: () -> Unit, modifier: Modifier = Modifier) {
    val spacing = LocalSpacing.current
    Column(modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = Sizes.buttonPrimary).padding(start = spacing.xl, end = spacing.xs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(spacing.md),
        ) {
            Box(
                Modifier.size(Sizes.pictogram).background(MaterialTheme.colorScheme.surfaceContainerHigh, CircleShape)
                    .semantics { hideFromAccessibility() },
                contentAlignment = Alignment.Center,
            ) {
                Text(header.emoji, style = MaterialTheme.typography.titleMedium)
            }
            Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}) {
                Text(header.name, style = MaterialTheme.typography.titleMedium)
                header.personaName?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            ChatMenu(onEditCompanion)
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    }
}

@Composable
private fun ChatMenu(onEditCompanion: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }, modifier = Modifier.testTag(TestIds.CHAT_MENU)) {
            Icon(painterResource(R.drawable.ic_more_vert), contentDescription = CompanionText.MENU)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                text = { Text(CompanionText.EDIT_COMPANION) },
                onClick = {
                    open = false
                    onEditCompanion()
                },
                modifier = Modifier.testTag(TestIds.CHAT_EDIT_COMPANION),
            )
        }
    }
}

@Composable
fun ChatInput(state: ChatUiState, actions: ChatActions, modifier: Modifier = Modifier) {
    val spacing = LocalSpacing.current
    Column(modifier.padding(start = spacing.xl, end = spacing.sm, top = spacing.sm, bottom = spacing.sm)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(spacing.xs)) {
            YbTextField(
                value = state.input,
                onValueChange = actions.onInput,
                label = null,
                placeholder = state.inputPlaceholder,
                modifier = Modifier.weight(1f),
                inputModifier = Modifier.testTag(TestIds.CHAT_INPUT),
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.Sentences,
                    imeAction = ImeAction.Send,
                ),
                keyboardActions = KeyboardActions(onSend = { if (state.canSend) actions.onSend() }),
            )
            IconButton(
                onClick = actions.onSend,
                enabled = state.canSend,
                modifier = Modifier.size(Sizes.touchMin).testTag(TestIds.CHAT_SEND),
            ) {
                Icon(painterResource(R.drawable.ic_send), contentDescription = CompanionText.SEND)
            }
        }
        state.inputCounter?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = spacing.xs),
            )
        }
    }
}
