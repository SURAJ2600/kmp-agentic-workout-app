// One answer of a single-choice question (design `.radio`): icon, title and a line of detail on the surface, a radio
// dot on the right. Picked: surfaceRaised with a 2dp text-coloured outline and a filled dot. The whole card is one
// radio button for TalkBack; the colour change is backed by the dot, never colour alone.
package app.yeahbuddy.android.ui.components

import android.content.res.Configuration
import androidx.annotation.DrawableRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewLightDark
import app.yeahbuddy.android.R
import app.yeahbuddy.android.ui.theme.LocalSpacing
import app.yeahbuddy.android.ui.theme.Sizes
import app.yeahbuddy.android.ui.theme.YeahBuddyTheme
import app.yeahbuddy.android.ui.theme.generated.YbTokens

@Composable
fun YbOptionCard(
    title: String,
    detail: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    @DrawableRes icon: Int? = null,
) {
    val spacing = LocalSpacing.current
    val shape = RoundedCornerShape(YbTokens.Radius.md)
    Surface(
        shape = shape,
        color = if (selected) {
            MaterialTheme.colorScheme.surfaceContainerHigh
        } else {
            MaterialTheme.colorScheme.surfaceContainer
        },
        border = if (selected) BorderStroke(YbTokens.Border.strong, MaterialTheme.colorScheme.onSurface) else null,
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = Sizes.setRow)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick),
    ) {
        Row(
            Modifier.padding(horizontal = spacing.lg, vertical = spacing.md),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(spacing.md),
        ) {
            icon?.let { Icon(painterResource(it), contentDescription = null, Modifier.size(Sizes.icon)) }
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                if (detail.isNotEmpty()) { // M10's report reasons have a title only
                    Text(
                        detail,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            RadioDot(selected)
        }
    }
}

/** 24dp ring: 2dp outlineStrong when off, a 7dp text-coloured ring (a filled dot look) when on. */
@Composable
private fun RadioDot(selected: Boolean) {
    Box(
        Modifier
            .size(Sizes.icon)
            .border(
                width = if (selected) RADIO_ON_RING else YbTokens.Border.strong,
                color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outline,
                shape = CircleShape,
            ),
    )
}

// 7dp: the design's `.radio.on .rd` ring.
private val RADIO_ON_RING = YbTokens.Space.xs + YbTokens.Border.strong + YbTokens.Border.hairline

@PreviewLightDark
@Preview(name = "Font 2.0", fontScale = 2f, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun YbOptionCardPreview() = YeahBuddyTheme {
    Column(verticalArrangement = Arrangement.spacedBy(LocalSpacing.current.sm)) {
        YbOptionCard("Build muscle", "Hypertrophy, 8–12 reps", true, onClick = {}, icon = R.drawable.ic_fitness_center)
        YbOptionCard("Lose fat", "Keep muscle, add conditioning", selected = false, onClick = {})
    }
}
