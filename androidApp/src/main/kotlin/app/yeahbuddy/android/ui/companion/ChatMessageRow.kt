// One chat message (s-chat): the user's on the right in a raised bubble (one that failed: "!" + tap to send it
// again); the coach's on the left under "🦖 Bolt", plain text only (M10 §5.10: no links or markdown). A reply can be
// reported with a long-press AND with a TalkBack custom action ("Report this reply"; long-press alone is not
// reachable for everyone). TalkBack reads a reply once, when it is done: while it streams the text is hidden from
// accessibility, then it becomes a polite live region.
package app.yeahbuddy.android.ui.companion

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import app.yeahbuddy.android.R
import app.yeahbuddy.android.ui.theme.LocalSpacing
import app.yeahbuddy.android.ui.theme.Sizes
import app.yeahbuddy.android.ui.theme.generated.YbTokens
import app.yeahbuddy.companion.ChatHeader
import app.yeahbuddy.companion.ChatItem
import app.yeahbuddy.companion.CompanionText
import app.yeahbuddy.testing.TestIds

/** Bubbles stay narrower than the 680 dp chat column, leaving room on the other side like every chat. */
private val BubbleMaxWidth: Dp = YbTokens.Layout.MaxWidth.form

/**
 * A message that didn't go through ([ChatItem.User.failed]) shows a red "!" and "Not sent. Tap to retry.", and the
 * whole row becomes one button that sends it again with the same id (TalkBack: the text, the caption, "button").
 */
@Composable
fun UserMessageRow(item: ChatItem.User, onRetry: () -> Unit, modifier: Modifier = Modifier) {
    val spacing = LocalSpacing.current
    val retry = if (item.failed) {
        Modifier.clickable(role = Role.Button, onClickLabel = CompanionText.RETRY, onClick = onRetry)
    } else {
        Modifier
    }
    Column(modifier.fillMaxWidth().then(retry), horizontalAlignment = Alignment.End) {
        Row(horizontalArrangement = Arrangement.spacedBy(spacing.xs), verticalAlignment = Alignment.Bottom) {
            if (item.failed) {
                Icon(
                    painterResource(R.drawable.ic_error_outline),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(Sizes.icon),
                )
            }
            Text(
                item.text,
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier
                    .widthIn(max = BubbleMaxWidth)
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(YbTokens.Radius.md))
                    .padding(horizontal = spacing.md, vertical = spacing.sm)
                    .testTag(TestIds.CHAT_MESSAGE_USER),
            )
        }
        if (item.failed) {
            Text(
                CompanionText.NOT_SENT,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(top = spacing.xxs),
            )
        }
    }
}

/** [onReport] null = this reply can't be reported (a notice, or already reported). */
@Composable
fun AssistantMessageRow(
    item: ChatItem.Assistant,
    header: ChatHeader,
    onReport: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val spacing = LocalSpacing.current
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(spacing.xs)) {
        Row(horizontalArrangement = Arrangement.spacedBy(spacing.xs), verticalAlignment = Alignment.CenterVertically) {
            Text(
                header.emoji,
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.semantics { hideFromAccessibility() },
            )
            Text(
                header.name,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(
            item.text,
            style = MaterialTheme.typography.bodyLarge,
            // A notice (blocked) reads quieter than a reply.
            color = with(MaterialTheme.colorScheme) { if (item.blocked) onSurfaceVariant else onSurface },
            modifier = Modifier
                .widthIn(max = BubbleMaxWidth)
                .background(MaterialTheme.colorScheme.surfaceContainer, RoundedCornerShape(YbTokens.Radius.md))
                .padding(horizontal = spacing.md, vertical = spacing.sm)
                .reportGesture(onReport)
                .announceWhenDone(item.streaming, onReport)
                .testTag(TestIds.CHAT_MESSAGE_ASSISTANT),
        )
        if (item.reported) {
            Text(
                CompanionText.REPORTED,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private fun Modifier.reportGesture(onReport: (() -> Unit)?): Modifier = if (onReport == null) {
    this
} else {
    pointerInput(onReport) { detectTapGestures(onLongPress = { onReport() }) }
}

private fun Modifier.announceWhenDone(streaming: Boolean, onReport: (() -> Unit)?): Modifier = semantics {
    if (streaming) {
        hideFromAccessibility()
    } else {
        liveRegion = LiveRegionMode.Polite
    }
    if (onReport != null) {
        customActions = listOf(CustomAccessibilityAction(CompanionText.REPORT_TITLE) { onReport().let { true } })
    }
}
