// One finished workout in a list (the design's `.lrow`: Today's History and the full History list): the split roundel,
// the title ("Pull day", or "Workout" without a split) and "Sat 14 Nov · 32 min", then a chevron. The whole row
// is the 56dp tap target; a long title ends in an ellipsis.
package app.yeahbuddy.android.ui.history

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import app.yeahbuddy.android.R
import app.yeahbuddy.android.ui.theme.LocalSpacing
import app.yeahbuddy.android.ui.theme.YbColors
import app.yeahbuddy.android.ui.theme.generated.YbTokens
import app.yeahbuddy.android.ui.workout.SplitRoundel
import app.yeahbuddy.history.HistoryEntry

@Composable
internal fun HistoryRow(entry: HistoryEntry, testTag: String, onOpen: (String) -> Unit, modifier: Modifier = Modifier) {
    val spacing = LocalSpacing.current
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = YbTokens.Size.buttonPrimary)
            .clickable(onClickLabel = stringResource(R.string.today_open_workout)) { onOpen(entry.workoutId) }
            .padding(horizontal = spacing.lg, vertical = spacing.sm)
            .testTag(testTag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(spacing.md),
    ) {
        SplitRoundel(entry.split, YbTokens.Size.pictogram)
        Column(Modifier.weight(1f)) {
            Text(
                entry.title,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                stringResource(R.string.history_row_subtitle, shortDate(entry.day), entry.durationMinutes),
                style = MaterialTheme.typography.bodyMedium,
                color = YbColors.textSecondary,
            )
        }
        Icon(painterResource(R.drawable.ic_chevron_right), contentDescription = null, tint = YbColors.textTertiary)
    }
}
