// The memory chip under a reply (s-chat `.memchip`, M11): a bookmark, "Saved: Left knee injured" and a separate 48 dp
// "Undo" button; after an undo, "Undone". TalkBack reads the chip once as "Saved to memory: …" and Undo as its own
// button. What it says and whether Undo shows come from MemoryChipUi (CompanionChatStore decides).
package app.yeahbuddy.android.ui.companion

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import app.yeahbuddy.android.R
import app.yeahbuddy.android.ui.components.YbTextButton
import app.yeahbuddy.android.ui.theme.LocalSpacing
import app.yeahbuddy.android.ui.theme.Sizes
import app.yeahbuddy.android.ui.theme.generated.YbTokens
import app.yeahbuddy.companion.MemoryChipUi
import app.yeahbuddy.memory.MemoryText
import app.yeahbuddy.testing.TestIds

@Composable
fun MemoryChip(chip: MemoryChipUi, onUndo: () -> Unit, modifier: Modifier = Modifier) {
    val spacing = LocalSpacing.current
    Surface(
        modifier.fillMaxWidth().testTag(TestIds.CHAT_MEMORY_CHIP),
        shape = RoundedCornerShape(YbTokens.Radius.sm),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(YbTokens.Border.hairline, MaterialTheme.colorScheme.outline),
    ) {
        Row(
            Modifier.heightIn(min = Sizes.touchMin).padding(start = spacing.md, end = spacing.xs),
            horizontalArrangement = Arrangement.spacedBy(spacing.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painterResource(R.drawable.ic_bookmark),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(Sizes.iconSmall),
            )
            Text(
                chip.text,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier
                    .weight(1f)
                    .padding(vertical = spacing.sm)
                    .semantics { contentDescription = chip.a11yText },
            )
            if (chip.showUndo) {
                YbTextButton(onClick = onUndo, modifier = Modifier.testTag(TestIds.CHAT_MEMORY_UNDO)) {
                    Text(MemoryText.UNDO, style = MaterialTheme.typography.labelLarge)
                }
            }
            chip.statusText?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = spacing.md),
                )
            }
        }
    }
}
