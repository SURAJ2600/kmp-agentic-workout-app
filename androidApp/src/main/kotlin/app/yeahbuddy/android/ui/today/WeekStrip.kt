// "Last 7 days" on Today (the design's `.week`): seven cells, oldest first, each the short weekday, the date and a
// slot — the split's pictogram on a 16% tint of its hue for a day with a workout, a small dot for a rest day. Today
// has a 2dp outline. TalkBack reads each cell as one sentence ("Tuesday 10, pull workout"), never the parts.
package app.yeahbuddy.android.ui.today

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import app.yeahbuddy.android.R
import app.yeahbuddy.android.ui.exercises.SplitPictogram
import app.yeahbuddy.android.ui.exercises.splitColor
import app.yeahbuddy.android.ui.exercises.splitName
import app.yeahbuddy.android.ui.history.longWeekday
import app.yeahbuddy.android.ui.history.shortWeekday
import app.yeahbuddy.android.ui.theme.LocalSpacing
import app.yeahbuddy.android.ui.theme.YbColors
import app.yeahbuddy.android.ui.theme.generated.YbTokens
import app.yeahbuddy.today.StripDay

@Composable
internal fun WeekStrip(days: List<StripDay>, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(STRIP_GAP)) {
        days.forEach { day -> DayCell(day, Modifier.weight(1f)) }
    }
}

@Composable
private fun DayCell(day: StripDay, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(YbTokens.Radius.sm)
    val trained = day.sessions > 0
    val surface = MaterialTheme.colorScheme.surfaceContainer
    val background = splitColor(day.split)?.takeIf { trained }
        ?.copy(alpha = YbTokens.Color.Split.tintAlpha)?.compositeOver(surface) ?: surface
    val description = stripDescription(day)
    Column(
        modifier
            .background(background, shape)
            .then(if (day.isToday) Modifier.border(YbTokens.Border.strong, YbColors.text, shape) else Modifier)
            .padding(vertical = LocalSpacing.current.sm)
            .clearAndSetSemantics { contentDescription = description },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(STRIP_GAP),
    ) {
        Text(shortWeekday(day.day), style = MaterialTheme.typography.labelSmall, color = YbColors.textTertiary)
        Text(day.day.day.toString(), style = MaterialTheme.typography.titleSmall)
        Box(Modifier.size(SLOT), contentAlignment = Alignment.Center) {
            when {
                trained && day.split != null && splitColor(day.split) != null -> SplitPictogram(day.split, PICTOGRAM)
                trained -> Dot(YbColors.text)
                else -> Dot(YbColors.outlineStrong)
            }
        }
    }
}

@Composable
private fun Dot(color: Color) {
    Box(Modifier.size(DOT).background(color, CircleShape))
}

/** "Tuesday 10, pull workout" / "Tuesday 10, workout" / "Tuesday 10, 2 workouts" / "Wednesday 11, rest day". */
@Composable
internal fun stripDescription(day: StripDay): String {
    val weekday = longWeekday(day.day)
    val split = day.split?.let { splitName(it) }
    return when {
        day.sessions == 0 -> stringResource(R.string.today_strip_rest, weekday, day.day.day)

        day.sessions > 1 ->
            pluralStringResource(R.plurals.today_strip_several, day.sessions, weekday, day.day.day, day.sessions)

        split != null -> stringResource(R.string.today_strip_split, weekday, day.day.day, split)

        else -> stringResource(R.string.today_strip_workout, weekday, day.day.day)
    }
}

private val STRIP_GAP = YbTokens.Space.xs + YbTokens.Space.xxs // the design's 6px
private val SLOT = YbTokens.Space.xl3 - YbTokens.Space.xs // 28dp
private val PICTOGRAM = SLOT - YbTokens.Space.xxs
private val DOT = YbTokens.Space.xs + YbTokens.Space.xxs
