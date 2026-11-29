// A segmented control (design `.seg`): equal segments on a surface track, the picked one raised (surfaceRaised,
// text colour), the others in textSecondary. Never orange. Each segment is a radio button for TalkBack and at
// least 48dp tall (the design draws 36–40; the touch target wins).
package app.yeahbuddy.android.ui.components

import android.content.res.Configuration
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.Dp
import app.yeahbuddy.android.ui.theme.LocalSpacing
import app.yeahbuddy.android.ui.theme.Sizes
import app.yeahbuddy.android.ui.theme.YeahBuddyTheme
import app.yeahbuddy.android.ui.theme.generated.YbTokens

/** [selected] may match no segment (nothing picked yet). */
@Composable
fun <T> YbSegmented(
    segments: List<YbSegment<T>>,
    selected: T?,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    height: Dp = Sizes.touchMin,
) {
    val trackShape = RoundedCornerShape(YbTokens.Radius.sm)
    Row(
        modifier
            .fillMaxWidth()
            .height(height)
            .clip(trackShape)
            .background(MaterialTheme.colorScheme.surfaceContainer, trackShape)
            .padding(SEGMENT_INSET)
            .selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(LocalSpacing.current.xxs),
    ) {
        segments.forEach { segment ->
            val isSelected = segment.value == selected
            val shape = RoundedCornerShape(YbTokens.Radius.sm - SEGMENT_INSET)
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clip(shape)
                    .background(segmentColor(isSelected), shape)
                    .selectable(selected = isSelected, role = Role.RadioButton, onClick = { onSelect(segment.value) })
                    .then(segment.tag?.let { Modifier.testTag(it) } ?: Modifier),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    segment.label,
                    style = MaterialTheme.typography.labelLarge,
                    color = if (isSelected) {
                        MaterialTheme.colorScheme.onSurface
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun segmentColor(selected: Boolean) =
    if (selected) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.surfaceContainer

private val SEGMENT_INSET = YbTokens.Space.xxs + YbTokens.Border.hairline // the design's 3px track padding

@PreviewLightDark
@Preview(name = "Font 2.0", fontScale = 2f, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun YbSegmentedPreview() = YeahBuddyTheme {
    YbSegmented(
        listOf(YbSegment(30, "30"), YbSegment(45, "45"), YbSegment(60, "60"), YbSegment(75, "75+")),
        selected = 60,
        onSelect = {},
    )
}

/** One segment: [label] shown, [tag] its test tag (null = none). */
data class YbSegment<T>(val value: T, val label: String, val tag: String? = null)
