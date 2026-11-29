// One exercise in History detail (the design's `.exlog`): pictogram, name and "4 sets", then a line per set — its
// number, "72.5 kg × 8" in the numeral face, and PR in accentInk on the record set. A warm-up shows W instead of its
// number and stays in the quieter colour; TalkBack hears "Warm-up" and "personal record" for the two marks.
package app.yeahbuddy.android.ui.history

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import app.yeahbuddy.android.R
import app.yeahbuddy.android.ui.exercises.SplitPictogram
import app.yeahbuddy.android.ui.theme.LocalSpacing
import app.yeahbuddy.android.ui.theme.YbColors
import app.yeahbuddy.android.ui.theme.generated.YbTokens
import app.yeahbuddy.android.ui.workout.numeralAt
import app.yeahbuddy.history.HistoryExercise
import app.yeahbuddy.workout.SummarySetLine

@Composable
internal fun ExerciseLog(exercise: HistoryExercise, modifier: Modifier = Modifier) {
    val spacing = LocalSpacing.current
    Surface(
        modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(
            Modifier.padding(horizontal = spacing.lg, vertical = spacing.md),
            verticalArrangement = Arrangement.spacedBy(spacing.xxs),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(spacing.sm),
                modifier = Modifier.padding(bottom = spacing.sm),
            ) {
                SplitPictogram(exercise.split, YbTokens.Size.iconSmall)
                Text(
                    exercise.name,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    pluralStringResource(R.plurals.history_sets, exercise.sets.size, exercise.sets.size),
                    style = MaterialTheme.typography.bodySmall,
                    color = YbColors.textTertiary,
                )
            }
            exercise.sets.forEach { SetLine(it) }
        }
    }
}

@Composable
private fun SetLine(set: SummarySetLine) {
    val warmup = stringResource(R.string.history_warmup)
    val record = stringResource(R.string.history_pr_spoken)
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(LocalSpacing.current.sm),
    ) {
        Text(
            if (set.isWarmup) stringResource(R.string.history_warmup_short) else set.number.toString(),
            style = MaterialTheme.typography.bodyMedium,
            color = YbColors.textTertiary,
            modifier = Modifier
                .width(NUMBER_WIDTH)
                .then(if (set.isWarmup) Modifier.semantics { contentDescription = warmup } else Modifier),
        )
        // Its own text node: "60 kg × 12" is what TalkBack reads and what E2E asserts.
        Text(
            set.text,
            style = if (set.isWarmup) {
                MaterialTheme.typography.bodyMedium
            } else {
                numeralAt(
                    MaterialTheme.typography.titleMedium,
                )
            },
            color = if (set.isWarmup) YbColors.textTertiary else YbColors.text,
            modifier = Modifier.weight(1f),
        )
        if (set.isPr) {
            Text(
                stringResource(R.string.pr_badge),
                style = numeralAt(MaterialTheme.typography.titleMedium),
                color = YbColors.accentInk,
                modifier = Modifier.semantics { contentDescription = record },
            )
        }
    }
}

/** The design's 24px set-number column. */
private val NUMBER_WIDTH = YbTokens.Space.xl2
