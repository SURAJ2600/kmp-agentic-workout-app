// The design's inset grouped list (`.list`, `.lrow.s`, `.grp-h`, `.grp-f`): a rounded surface block of 48dp rows with
// hairline dividers, a small header above and an optional footer below. A row is an optional icon, a title (and a
// smaller line under it), then on the right a value in textSecondary and a chevron, or any trailing control.
package app.yeahbuddy.android.ui.components

import android.content.res.Configuration
import androidx.annotation.DrawableRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewLightDark
import app.yeahbuddy.android.R
import app.yeahbuddy.android.ui.theme.LocalSpacing
import app.yeahbuddy.android.ui.theme.Sizes
import app.yeahbuddy.android.ui.theme.YbColors
import app.yeahbuddy.android.ui.theme.YeahBuddyTheme
import app.yeahbuddy.android.ui.theme.generated.YbTokens

/** A header (heading for TalkBack), the rows on one rounded surface, and an optional footer caption. */
@Composable
fun YbListGroup(
    modifier: Modifier = Modifier,
    header: String? = null,
    footer: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val spacing = LocalSpacing.current
    Column(modifier.fillMaxWidth()) {
        header?.let {
            Text(
                it,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = spacing.lg, bottom = spacing.xs + spacing.xxs).semantics {
                    heading()
                },
            )
        }
        Surface(shape = RoundedCornerShape(YbTokens.Radius.md), color = MaterialTheme.colorScheme.surfaceContainer) {
            Column(content = content)
        }
        footer?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodySmall,
                color = YbColors.textTertiary,
                modifier = Modifier.padding(start = spacing.lg, end = spacing.lg, top = spacing.xs + spacing.xxs),
            )
        }
    }
}

/** The hairline between two rows of a group. */
@Composable
fun YbListDivider(modifier: Modifier = Modifier) =
    HorizontalDivider(modifier, color = MaterialTheme.colorScheme.outlineVariant)

/**
 * One 48dp row. With [onClick] the whole row is the tap target and shows a chevron; [trailing] replaces the value and
 * chevron with a control (segmented, switch). [valueModifier] goes on the value text (put a test tag there).
 */
@Suppress("LongParameterList") // the design's row parts
@Composable
fun YbListRow(
    title: String,
    modifier: Modifier = Modifier,
    valueModifier: Modifier = Modifier,
    subtitle: String? = null,
    value: String? = null,
    @DrawableRes icon: Int? = null,
    onClick: (() -> Unit)? = null,
    trailing: (@Composable RowScope.() -> Unit)? = null,
) {
    val spacing = LocalSpacing.current
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = Sizes.touchMin)
            .then(onClick?.let { Modifier.clickable(onClick = it) } ?: Modifier)
            .padding(horizontal = spacing.lg, vertical = spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(spacing.md),
    ) {
        icon?.let {
            Icon(
                painterResource(it),
                null,
                Modifier.size(Sizes.icon),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            subtitle?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = YbColors.textTertiary) }
        }
        if (trailing != null) {
            trailing()
        } else {
            value?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.End,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = valueModifier.widthIn(max = VALUE_MAX_WIDTH),
                )
            }
            if (onClick != null) {
                Icon(painterResource(R.drawable.ic_chevron_right), null, tint = YbColors.textTertiary)
            }
        }
    }
}

private val VALUE_MAX_WIDTH = YbTokens.Size.buttonPrimary * 3 // ~the design's 150px value column

@PreviewLightDark
@Preview(name = "Font 2.0", fontScale = 2f, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun YbListPreview() = YeahBuddyTheme {
    YbListGroup(header = "Body stats", footer = "Used only for calorie estimates.") {
        YbListRow("Account", value = "sam.lee@mail.com", icon = R.drawable.ic_account_circle, onClick = {})
        YbListDivider()
        YbListRow("Weight", value = "78 kg", onClick = {})
    }
}
