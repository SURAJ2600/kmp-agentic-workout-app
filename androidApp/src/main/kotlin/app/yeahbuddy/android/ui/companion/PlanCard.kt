// The plan card under a coach reply (s-chat, M10 D12): title, "4 exercises · about 50 min", one row per exercise ("3 ×
// 8–12 · 60 kg", a caution in the warning colour on a row kept with its risk; a swapped row is named after the exercise
// Start uses, with a grey "Safer swap for <old> (knee)"), then Start (the orange action, ≥ 48 dp) and Dismiss. After
// Start it says "Started". More than 6 rows collapse behind "Show all" (small screens). All text comes from shared.
package app.yeahbuddy.android.ui.companion

import android.content.res.Configuration
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import app.yeahbuddy.android.R
import app.yeahbuddy.android.ui.components.YbButton
import app.yeahbuddy.android.ui.components.YbButtonStyle
import app.yeahbuddy.android.ui.components.YbTextButton
import app.yeahbuddy.android.ui.theme.LocalSpacing
import app.yeahbuddy.android.ui.theme.Sizes
import app.yeahbuddy.android.ui.theme.YbColors
import app.yeahbuddy.android.ui.theme.YeahBuddyTheme
import app.yeahbuddy.android.ui.theme.generated.YbTokens
import app.yeahbuddy.companion.ChatRules
import app.yeahbuddy.companion.CompanionText
import app.yeahbuddy.companion.PlanCardStatus
import app.yeahbuddy.companion.PlanCardUi
import app.yeahbuddy.companion.PlanRowUi
import app.yeahbuddy.testing.TestIds

@Composable
fun PlanCard(card: PlanCardUi, onStart: () -> Unit, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    val spacing = LocalSpacing.current
    var showAll by rememberSaveable(card.cardId) { mutableStateOf(false) }
    val rows = if (showAll) card.rows else card.rows.take(ChatRules.PLAN_ROWS_SHOWN)
    Surface(
        shape = RoundedCornerShape(YbTokens.Radius.md),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(YbTokens.Border.hairline, MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier.fillMaxWidth().testTag(TestIds.PLAN_CARD),
    ) {
        Column(Modifier.padding(spacing.lg), verticalArrangement = Arrangement.spacedBy(spacing.sm)) {
            // Title and summary are one heading for TalkBack (and one node for the test id).
            Column(Modifier.semantics(mergeDescendants = true) { heading() }.testTag(TestIds.PLAN_CARD_TITLE)) {
                Text(card.title, style = MaterialTheme.typography.titleMedium)
                Text(
                    card.summary,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            rows.forEach { PlanRow(it) }
            if (!showAll && card.rows.size > ChatRules.PLAN_ROWS_SHOWN) {
                YbTextButton(onClick = { showAll = true }) {
                    Text(CompanionText.SHOW_ALL, style = MaterialTheme.typography.labelLarge)
                }
            }
            PlanActions(card, onStart, onDismiss)
        }
    }
}

@Composable
private fun PlanRow(row: PlanRowUi) {
    Column(
        Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.testTag(TestIds.PLAN_CARD_EXERCISE),
    ) {
        Row(verticalAlignment = Alignment.Top) {
            Text(row.name, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            Text(
                row.detail,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.End,
                modifier = Modifier.padding(start = LocalSpacing.current.sm),
            )
        }
        row.caution?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = YbColors.warning) }
        row.swapNote?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun PlanActions(card: PlanCardUi, onStart: () -> Unit, onDismiss: () -> Unit) {
    val spacing = LocalSpacing.current
    if (card.showActions) {
        Row(
            Modifier.fillMaxWidth().padding(top = spacing.xs),
            horizontalArrangement = Arrangement.spacedBy(spacing.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            YbButton(
                text = CompanionText.START,
                onClick = onStart,
                style = YbButtonStyle.ACCENT,
                enabled = card.actionsEnabled,
                busy = card.status == PlanCardStatus.STARTING,
                minHeight = Sizes.buttonSecondary,
                icon = R.drawable.ic_play_arrow,
                modifier = Modifier.weight(1f).testTag(TestIds.PLAN_CARD_START),
            )
            YbTextButton(
                onClick = onDismiss,
                enabled = card.actionsEnabled,
                modifier = Modifier.heightIn(min = Sizes.touchMin).testTag(TestIds.PLAN_CARD_DISMISS),
            ) {
                Text(CompanionText.DISMISS, style = MaterialTheme.typography.labelLarge)
            }
        }
    } else {
        card.statusText?.let { StartedLine(it) }
    }
}

/** "Started" with a check (not colour alone). */
@Composable
private fun StartedLine(text: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(LocalSpacing.current.xs),
    ) {
        Icon(painterResource(R.drawable.ic_check), contentDescription = null, Modifier.size(Sizes.iconSmall))
        Text(text, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Preview(name = "Dark", uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun PlanCardPreview() = YeahBuddyTheme {
    PlanCard(ChatPreviewData.plan, onStart = {}, onDismiss = {})
}
