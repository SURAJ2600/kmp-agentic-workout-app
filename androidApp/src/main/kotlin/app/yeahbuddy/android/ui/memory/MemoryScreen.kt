// Profile › Memory (s-memory, M11): what the coach remembers, in six groups (Injuries, Goals, Equipment, Preferences,
// Diet, Other), each row with its source ("From chat, 16 Nov"), an optional "Until Fri" and 48 dp Edit and Delete
// outline buttons in the muted colour whose TalkBack labels name the fact ("Edit Left knee injured"); the count ("8
// items") sits in the top bar and group headings line up with the card edge, as in the design. "Delete all memory" sits
// at the end and asks first. Instead of the list a gate can show (no consent, offline, an older server, a failure) with
// its button. Every text and show/hide rule comes from MemoryUiState (M11 B6); this file only draws.
package app.yeahbuddy.android.ui.memory

import android.content.res.Configuration
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.yeahbuddy.android.R
import app.yeahbuddy.android.ui.components.YbButton
import app.yeahbuddy.android.ui.components.YbButtonStyle
import app.yeahbuddy.android.ui.components.YbListDivider
import app.yeahbuddy.android.ui.components.YbListGroup
import app.yeahbuddy.android.ui.profile.DetailScaffold
import app.yeahbuddy.android.ui.theme.LocalSpacing
import app.yeahbuddy.android.ui.theme.Sizes
import app.yeahbuddy.android.ui.theme.YbColors
import app.yeahbuddy.android.ui.theme.YeahBuddyTheme
import app.yeahbuddy.memory.MemoryEvent
import app.yeahbuddy.memory.MemoryGate
import app.yeahbuddy.memory.MemoryGroupUi
import app.yeahbuddy.memory.MemoryItemUi
import app.yeahbuddy.memory.MemoryText
import app.yeahbuddy.memory.MemoryUiState
import app.yeahbuddy.model.memory.MemoryCategory
import app.yeahbuddy.testing.TestIds
import org.koin.compose.viewmodel.koinViewModel

/**
 * [onOpenConsent]: "Review consent" on the gate (Profile shows s-consent over the pane). [reload] changes when the
 * list must be read again (back from s-consent).
 */
@Composable
fun MemoryRoute(
    onBack: (() -> Unit)?,
    onOpenConsent: () -> Unit,
    reload: Int,
    modifier: Modifier = Modifier,
    viewModel: MemoryViewModel = koinViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val openConsent by rememberUpdatedState(onOpenConsent)
    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                is MemoryEvent.Toast -> Toast.makeText(context, event.text, Toast.LENGTH_LONG).show()
                MemoryEvent.OpenConsent -> openConsent()
            }
        }
    }
    LaunchedEffect(reload) { if (reload > 0) viewModel.refresh() }
    MemoryScreen(state, viewModel.actions, onBack, modifier)
}

@Composable
fun MemoryScreen(state: MemoryUiState, actions: MemoryActions, onBack: (() -> Unit)?, modifier: Modifier = Modifier) {
    DetailScaffold(
        title = MemoryText.TITLE,
        onBack = onBack,
        modifier = modifier.testTag(TestIds.MEMORY_SCREEN),
        action = state.countText.takeIf { !state.loading && state.gateText == null }, // "8 items" in the bar
    ) {
        when {
            state.loading -> Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }

            state.gateText != null -> Gate(state, actions)

            else -> MemoryList(state, actions)
        }
        if (!state.loading && state.showClearAll) {
            YbButton(
                MemoryText.CLEAR_ALL,
                onClick = actions.onClearAll,
                style = YbButtonStyle.DANGER,
                icon = R.drawable.ic_delete_forever,
                modifier = Modifier.testTag(TestIds.MEMORY_CLEAR_ALL),
            )
        }
    }
    state.editing?.let { MemoryEditSheet(it, state.busy, actions) }
    if (state.confirmClearAll) {
        ClearAllDialog(
            onConfirm = actions.onConfirmClearAll,
            onCancel = actions.onCancelClearAll,
        )
    }
}

/** The consent, offline, unavailable or error message with its button ("Review consent" / "Retry"). */
@Composable
private fun Gate(state: MemoryUiState, actions: MemoryActions) {
    val consent = state.gate == MemoryGate.NEEDS_CONSENT
    val tag = when (state.gate) {
        MemoryGate.NEEDS_CONSENT -> TestIds.MEMORY_CONSENT_GATE
        MemoryGate.OFFLINE -> TestIds.MEMORY_OFFLINE
        else -> null
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(LocalSpacing.current.md)) {
        Text(
            state.gateText.orEmpty(),
            style = MaterialTheme.typography.bodyLarge,
            modifier =
            tag?.let { Modifier.testTag(it) } ?: Modifier,
        )
        state.gateActionText?.let { label ->
            YbButton(
                label,
                onClick = if (consent) actions.onReviewConsent else actions.onRetry,
                style = YbButtonStyle.TONAL,
                modifier = Modifier.testTag(if (consent) TestIds.MEMORY_CONSENT_REVIEW else TestIds.MEMORY_RETRY),
            )
        }
    }
}

@Composable
private fun MemoryList(state: MemoryUiState, actions: MemoryActions) {
    val spacing = LocalSpacing.current
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(spacing.xl)) {
        Text(
            state.intro,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.testTag(TestIds.MEMORY_INTRO),
        )
        state.emptyText?.let {
            Text(it, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.testTag(TestIds.MEMORY_EMPTY))
        }
        state.groups.forEach { MemoryGroup(it, actions) }
    }
}

@Composable
private fun MemoryGroup(group: MemoryGroupUi, actions: MemoryActions) {
    val spacing = LocalSpacing.current
    Column(Modifier.testTag(TestIds.memoryGroup(group.category))) {
        // s-memory: the heading lines up with the card's edge (YbListGroup's sits over the row text).
        Text(
            group.title,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(bottom = spacing.xs + spacing.xxs).semantics { heading() },
        )
        YbListGroup {
            group.items.forEachIndexed { i, item ->
                if (i > 0) YbListDivider()
                MemoryRow(item, onEdit = { actions.onEdit(item.id) }, onDelete = { actions.onDelete(item.id) })
            }
        }
    }
}

/** The fact, its source and end; Edit and Delete are 48 dp icon buttons labelled with the fact. */
@Composable
private fun MemoryRow(item: MemoryItemUi, onEdit: () -> Unit, onDelete: () -> Unit) {
    val spacing = LocalSpacing.current
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = Sizes.touchMin)
            .padding(start = spacing.lg, end = spacing.xs, top = spacing.xs, bottom = spacing.xs)
            .testTag(TestIds.MEMORY_ITEM),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(item.text, style = MaterialTheme.typography.bodyLarge)
            Caption(item.sourceText)
            item.untilText?.let { Caption(it) }
        }
        RowIcon(R.drawable.ic_edit_outline, item.editLabel, onEdit, TestIds.MEMORY_ITEM_EDIT)
        RowIcon(R.drawable.ic_delete_outline, item.deleteLabel, onDelete, TestIds.MEMORY_ITEM_DELETE)
    }
}

@Composable
private fun Caption(text: String) =
    Text(text, style = MaterialTheme.typography.bodySmall, color = YbColors.textTertiary)

@Composable
private fun RowIcon(icon: Int, label: String, onClick: () -> Unit, tag: String) {
    IconButton(onClick = onClick, modifier = Modifier.size(Sizes.touchMin).testTag(tag)) {
        Icon(
            painterResource(icon),
            contentDescription = label,
            tint = MaterialTheme.colorScheme.onSurfaceVariant, // s-memory: outline icons in the muted colour
            modifier = Modifier.size(Sizes.icon),
        )
    }
}

@PreviewLightDark
@Preview(name = "Font 2.0", fontScale = 2f, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun MemoryScreenPreview() = YeahBuddyTheme {
    MemoryScreen(MemoryPreviewData.list, MemoryActions(), onBack = {})
}

@Preview(name = "Consent gate, dark", uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun MemoryGatePreview() = YeahBuddyTheme {
    MemoryScreen(MemoryPreviewData.consent, MemoryActions(), onBack = {})
}

/** Fixed states for previews and tests. */
internal object MemoryPreviewData {
    private fun item(id: String, text: String, source: String, until: String? = null) =
        MemoryItemUi(id, text, source, until, MemoryText.editA11y(text), MemoryText.deleteA11y(text))

    val list = MemoryUiState(
        loading = false,
        intro = MemoryText.intro("Rex"),
        countText = MemoryText.itemCount(3),
        groups = listOf(
            MemoryGroupUi(
                MemoryCategory.INJURY,
                "Injuries",
                listOf(item("m1", "Left knee — no deep knee bends", MemoryText.fromChat("16 Nov"))),
            ),
            MemoryGroupUi(
                MemoryCategory.EQUIPMENT,
                "Equipment",
                listOf(item("m2", "Riverside Gym: cables, dumbbells 30 kg", MemoryText.fromPhoto("8 Nov"))),
            ),
            MemoryGroupUi(
                MemoryCategory.OTHER,
                "Other",
                listOf(item("m3", "Sore back today", MemoryText.fromChat("24 Nov"), MemoryText.until("Fri"))),
            ),
        ),
        showClearAll = true,
    )

    val consent = MemoryUiState(loading = false, gate = MemoryGate.NEEDS_CONSENT, showClearAll = true)
}
