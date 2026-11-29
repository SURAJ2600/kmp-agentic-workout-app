// The design's neutral buttons (docs/design/design-system.html `.btn`). Orange (`primary`) is only for
// Start/Complete, so sign-in and account screens use these instead of M3's default Button:
//  - filled:  text-coloured fill, background-coloured label (the main action of a screen), 56dp
//  - tonal:   surfaceRaised fill, optional outlineStrong hairline (Google, email), 48dp
//  - danger:  error-tinted fill, error label (Sign out), 48dp
//  - accent:  the orange fill (`.btn.primary`), only for Start workout / Complete set, 56dp
package app.yeahbuddy.android.ui.components

import android.content.res.Configuration
import androidx.annotation.DrawableRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.Dp
import app.yeahbuddy.android.R
import app.yeahbuddy.android.ui.theme.LocalSpacing
import app.yeahbuddy.android.ui.theme.Sizes
import app.yeahbuddy.android.ui.theme.YbColors
import app.yeahbuddy.android.ui.theme.YeahBuddyTheme
import app.yeahbuddy.android.ui.theme.generated.YbTokens

/**
 * A full-width button with a text label (and an optional leading icon). [busy] shows a spinner instead.
 * [fillWidth] false hugs the label (the design's inline `.btn` without `.full`, e.g. s-states' "Browse programs").
 */
@Composable
fun YbButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    style: YbButtonStyle = YbButtonStyle.FILLED,
    enabled: Boolean = true,
    busy: Boolean = false,
    minHeight: Dp = if (style == YbButtonStyle.FILLED || style == YbButtonStyle.ACCENT) {
        Sizes.buttonPrimary
    } else {
        Sizes.buttonSecondary
    },
    @DrawableRes icon: Int? = null,
    fillWidth: Boolean = true,
) {
    YbButtonFrame(
        onClick,
        style,
        enabled && !busy,
        minHeight,
        modifier.then(if (fillWidth) Modifier.fillMaxWidth() else Modifier),
    ) {
        if (busy) {
            CircularProgressIndicator(
                modifier = Modifier.size(Sizes.iconSmall),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                strokeWidth = YbTokens.Border.strong,
            )
        } else {
            icon?.let {
                Icon(painterResource(it), contentDescription = null, Modifier.padding(end = LocalSpacing.current.sm))
            }
            Text(text, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center)
        }
    }
}

@Composable
private fun YbButtonFrame(
    onClick: () -> Unit,
    style: YbButtonStyle,
    enabled: Boolean,
    minHeight: Dp,
    modifier: Modifier = Modifier,
    content: @Composable RowScope.() -> Unit,
) {
    Button(
        onClick = onClick,
        modifier = modifier.heightIn(min = minHeight),
        enabled = enabled,
        shape = RoundedCornerShape(YbTokens.Radius.md),
        colors = colorsFor(style),
        border = if (style == YbButtonStyle.TONAL_OUTLINED) {
            BorderStroke(YbTokens.Border.hairline, MaterialTheme.colorScheme.outline)
        } else {
            null
        },
        content = content,
    )
}

@Composable
private fun colorsFor(style: YbButtonStyle): ButtonColors {
    val scheme = MaterialTheme.colorScheme
    // Disabled: text at 12% (fill) and 45% (label), as in the design's `.btn[disabled]`.
    val disabledContainer = scheme.onSurface.copy(alpha = DISABLED_FILL_ALPHA)
    val disabledContent = scheme.onSurface.copy(alpha = DISABLED_LABEL_ALPHA)
    val (container, content) = when (style) {
        YbButtonStyle.FILLED -> scheme.onSurface to scheme.background

        YbButtonStyle.TONAL, YbButtonStyle.TONAL_OUTLINED -> scheme.surfaceContainerHigh to scheme.onSurface

        YbButtonStyle.DANGER -> scheme.error.copy(alpha = DANGER_TINT_ALPHA).compositeOver(YbColors.surface) to
            scheme.error

        YbButtonStyle.ACCENT -> scheme.primary to scheme.onPrimary
    }
    return ButtonDefaults.buttonColors(
        containerColor = container,
        contentColor = content,
        disabledContainerColor = disabledContainer,
        disabledContentColor = disabledContent,
    )
}

private const val DISABLED_FILL_ALPHA = 0.12f
private const val DISABLED_LABEL_ALPHA = 0.45f
private const val DANGER_TINT_ALPHA = 0.14f

@PreviewLightDark
@Preview(name = "Font 2.0", fontScale = 2f, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun YbButtonPreview() = YeahBuddyTheme {
    Column(
        Modifier.padding(LocalSpacing.current.xl),
        verticalArrangement = Arrangement.spacedBy(LocalSpacing.current.sm),
    ) {
        YbButton("Create account", onClick = {})
        YbButton("Create account", onClick = {}, enabled = false)
        YbButton("Continue with Google", onClick = {}, style = YbButtonStyle.TONAL_OUTLINED)
        YbButton("Continue with email", onClick = {}, style = YbButtonStyle.TONAL, icon = R.drawable.ic_mail)
        YbButton("Sign out", onClick = {}, style = YbButtonStyle.DANGER)
        YbButton("Sign in", onClick = {}, busy = true)
        YbButton("Complete set", onClick = {}, style = YbButtonStyle.ACCENT, icon = R.drawable.ic_check)
    }
}
