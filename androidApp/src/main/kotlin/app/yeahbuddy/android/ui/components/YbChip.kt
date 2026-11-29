// A small chip (design `.chip`): 32dp tall with a hairline border and an optional leading icon, inside a 48dp touch
// target. WARNING colours the border and text (a picked injury, `.chip.warn`); [selected] makes it a toggle chip
// (surfaceRaised with a text-coloured border, `.chip.on`) that TalkBack reads as a checkbox.
package app.yeahbuddy.android.ui.components

import android.content.res.Configuration
import androidx.annotation.DrawableRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewLightDark
import app.yeahbuddy.android.R
import app.yeahbuddy.android.ui.theme.LocalSpacing
import app.yeahbuddy.android.ui.theme.YbColors
import app.yeahbuddy.android.ui.theme.YeahBuddyTheme
import app.yeahbuddy.android.ui.theme.generated.YbTokens

@Composable
fun YbChip(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    @DrawableRes icon: Int? = null,
    warning: Boolean = false,
    selected: Boolean? = null,
) {
    val scheme = MaterialTheme.colorScheme
    val content = if (warning) YbColors.warning else scheme.onSurface
    val border = when {
        warning -> YbColors.warning
        selected == true -> scheme.onSurface
        else -> scheme.outline
    }
    val shape = RoundedCornerShape(YbTokens.Radius.sm)
    val colorFill = if (selected == true) scheme.surfaceContainerHigh else Color.Transparent
    val body: @Composable () -> Unit = {
        Row(
            Modifier.heightIn(min = CHIP_HEIGHT).padding(horizontal = LocalSpacing.current.md),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LocalSpacing.current.xs),
        ) {
            icon?.let { Icon(painterResource(it), null, Modifier.size(YbTokens.Size.iconSmall - YbTokens.Space.xxs)) }
            Text(text, style = MaterialTheme.typography.labelMedium)
        }
    }
    if (selected == null) {
        Surface(
            onClick,
            modifier,
            shape = shape,
            color = colorFill,
            contentColor = content,
            border = BorderStroke(YbTokens.Border.hairline, border),
            content = body,
        )
    } else {
        Surface(
            selected = selected,
            onClick = onClick,
            modifier = modifier.semantics { role = Role.Checkbox },
            shape = shape,
            color = colorFill,
            contentColor = content,
            border = BorderStroke(YbTokens.Border.hairline, border),
            content = body,
        )
    }
}

private val CHIP_HEIGHT = YbTokens.Space.xl3 // 32, the design's chip height

@PreviewLightDark
@Preview(name = "Font 2.0", fontScale = 2f, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun YbChipPreview() = YeahBuddyTheme {
    Row(horizontalArrangement = Arrangement.spacedBy(LocalSpacing.current.sm)) {
        YbChip("Left knee", {}, icon = R.drawable.ic_close, warning = true)
        YbChip("Turn around", {}, icon = R.drawable.ic_sync)
        YbChip("Other", {}, selected = true)
    }
}
