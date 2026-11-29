// s-privacy (M04 + M17): the four consent switches, "Your data" (export) and Delete account. Every text and show/hide
// rule comes from the shared PrivacyUiState; this file only draws it. The route also polls the export only while the
// screen is resumed (the store stops when it pauses), opens s-consent when AI use is turned on, and below API 29
// opens the system's "Save as" for a downloaded export (API 29+ saves straight to Downloads).
package app.yeahbuddy.android.ui.profile

import android.content.res.Configuration
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.yeahbuddy.android.R
import app.yeahbuddy.android.ui.components.YbListDivider
import app.yeahbuddy.android.ui.components.YbListGroup
import app.yeahbuddy.android.ui.components.YbListRow
import app.yeahbuddy.android.ui.theme.LocalSpacing
import app.yeahbuddy.android.ui.theme.Sizes
import app.yeahbuddy.android.ui.theme.YbColors
import app.yeahbuddy.android.ui.theme.YeahBuddyTheme
import app.yeahbuddy.memory.MemoryText
import app.yeahbuddy.privacy.ExportPhase
import app.yeahbuddy.privacy.PrivacyEvent
import app.yeahbuddy.privacy.PrivacyRows
import app.yeahbuddy.privacy.PrivacyText
import app.yeahbuddy.privacy.PrivacyToggle
import app.yeahbuddy.privacy.PrivacyUiState
import app.yeahbuddy.testing.TestIds
import org.koin.compose.viewmodel.koinViewModel

@Composable
fun PrivacyRoute(
    onTurnOnHealth: () -> Unit,
    onBack: (() -> Unit)?,
    modifier: Modifier = Modifier,
    viewModel: PrivacyViewModel = koinViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val resolver = LocalContext.current.contentResolver
    val openConsent by rememberUpdatedState(onTurnOnHealth)
    val saveAs = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(JSON)) { uri ->
        viewModel.onPicked(uri, resolver)
    }
    LifecycleResumeEffect(viewModel) {
        viewModel.onVisible()
        onPauseOrDispose { viewModel.onHidden() }
    }
    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                PrivacyEvent.OpenHealthConsent -> openConsent()

                is PrivacyEvent.SaveExport -> {
                    viewModel.awaitPicker(event.file)
                    saveAs.launch(event.file.fileName)
                }

                PrivacyEvent.OpenAdSettings -> Unit // iOS only (ATT)
            }
        }
    }
    PrivacyDetail(state, viewModel.actions, onBack, modifier)
}

@Composable
fun PrivacyDetail(
    state: PrivacyUiState,
    actions: PrivacyActions,
    onBack: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    DetailScaffold(title = stringResource(R.string.privacy_title), onBack = onBack, modifier = modifier) {
        YbListGroup(header = state.consentGroup, footer = state.consentFooter) {
            state.toggles.forEachIndexed { index, toggle ->
                if (index > 0) YbListDivider()
                ToggleRow(toggle, actions.onToggle)
            }
        }
        YbListGroup(header = state.dataGroup) { ExportRow(state, actions.onExport) }
        YbListGroup { DeleteRow(state, actions.onDelete) }
    }
    if (state.confirmWithdraw) WithdrawDialog(actions.onConfirmWithdraw, actions.onCancelWithdraw)
    if (state.confirmDelete) DeleteAccountDialog(state, actions.onConfirmDelete, actions.onCancelDelete)
}

/** The whole row is the switch (one TalkBack stop: title, subtitle, on/off), at least 48 dp tall. */
@Composable
private fun ToggleRow(toggle: PrivacyToggle, onToggle: (kind: String, on: Boolean) -> Unit) {
    YbListRow(
        toggle.title,
        subtitle = toggle.subtitle,
        modifier = Modifier
            .testTag(toggle.testId)
            .toggleable(value = toggle.checked, role = Role.Switch) { onToggle(toggle.kind, it) },
    ) {
        Switch(checked = toggle.checked, onCheckedChange = null, colors = ybSwitchColors())
    }
}

/** "Export my data · JSON", then "Preparing your file…" (spinner), "Download your data / Ready until 4 Dec", … */
@Composable
private fun ExportRow(state: PrivacyUiState, onExport: () -> Unit) {
    val row = state.export
    val spacing = LocalSpacing.current
    Row(
        Modifier
            .testTag(TestIds.PRIVACY_EXPORT_ROW)
            .fillMaxWidth()
            .heightIn(min = Sizes.touchMin)
            .clickable(enabled = !row.busy, role = Role.Button, onClick = onExport)
            .padding(horizontal = spacing.lg, vertical = spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(spacing.md),
    ) {
        Icon(
            painterResource(R.drawable.ic_download),
            null,
            Modifier.size(Sizes.icon),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Column(Modifier.weight(1f)) {
            Text(row.title, style = MaterialTheme.typography.bodyLarge)
            row.status?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = YbColors.textTertiary,
                    modifier = Modifier.testTag(TestIds.PRIVACY_EXPORT_STATUS),
                )
            }
        }
        if (row.busy) {
            CircularProgressIndicator(Modifier.size(Sizes.icon), strokeWidth = spacing.xxs)
        } else {
            row.trailing?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Icon(painterResource(R.drawable.ic_chevron_right), null, tint = YbColors.textTertiary)
        }
    }
}

/** Last, red, and says what goes (design s-privacy); disabled while the request is on its way. */
@Composable
private fun DeleteRow(state: PrivacyUiState, onDelete: () -> Unit) {
    val spacing = LocalSpacing.current
    val red = MaterialTheme.colorScheme.error
    Row(
        Modifier
            .testTag(TestIds.PRIVACY_DELETE_ROW)
            .fillMaxWidth()
            .heightIn(min = Sizes.touchMin)
            .clickable(enabled = !state.deleting, role = Role.Button, onClick = onDelete)
            .padding(horizontal = spacing.lg, vertical = spacing.md)
            .semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(spacing.md),
    ) {
        Icon(painterResource(R.drawable.ic_person_remove), null, Modifier.size(Sizes.icon), tint = red)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(spacing.xxs)) {
            Text(state.deleteTitle, style = MaterialTheme.typography.labelLarge, color = red)
            Text(state.deleteSubtitle, style = MaterialTheme.typography.bodySmall, color = YbColors.textTertiary)
            state.deleteStatus?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = red) }
        }
        if (state.deleting) CircularProgressIndicator(Modifier.size(Sizes.icon), strokeWidth = spacing.xxs)
    }
}

/** Switches use the text colour when on, never orange (design s-privacy). */
@Composable
private fun ybSwitchColors() = SwitchDefaults.colors(
    checkedThumbColor = MaterialTheme.colorScheme.background,
    checkedTrackColor = MaterialTheme.colorScheme.onSurface,
    checkedBorderColor = MaterialTheme.colorScheme.onSurface,
    uncheckedThumbColor = MaterialTheme.colorScheme.outline,
    uncheckedTrackColor = MaterialTheme.colorScheme.surfaceContainerHigh,
    uncheckedBorderColor = MaterialTheme.colorScheme.outline,
)

private const val JSON = "application/json"

@PreviewLightDark
@Preview(name = "Font 2.0", fontScale = 2f, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun PrivacyDetailPreview() = YeahBuddyTheme {
    // The export mid-way: the spinner and its status line.
    PrivacyDetail(PreviewPrivacy.state.copy(export = PrivacyRows.export(ExportPhase.PREPARING)), PrivacyActions(), {})
}

internal object PreviewPrivacy {
    val state = PrivacyUiState(
        toggles = PrivacyRows.toggles(on = setOf("health_ai"), ios = false),
        consentFooter = MemoryText.privacyFooter("Rex"),
        deleteSubtitle = PrivacyText.deleteSubtitle(ios = false),
    )
}
