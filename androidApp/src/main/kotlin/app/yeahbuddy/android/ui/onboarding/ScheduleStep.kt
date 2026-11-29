// s-schedule: how many days a week (the 56dp stepper), which weekdays (optional toggles, never more than the count),
// how long a session is (30 / 45 / 60 / 75+), and Rex restating the answer in plain words so it can be checked.
package app.yeahbuddy.android.ui.onboarding

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import app.yeahbuddy.android.R
import app.yeahbuddy.android.ui.components.YbSegment
import app.yeahbuddy.android.ui.components.YbSegmented
import app.yeahbuddy.android.ui.components.YbStepper
import app.yeahbuddy.android.ui.theme.LocalSpacing
import app.yeahbuddy.android.ui.theme.Sizes
import app.yeahbuddy.android.ui.theme.YbColors
import app.yeahbuddy.android.ui.theme.generated.YbTokens
import app.yeahbuddy.profile.ProfileRules
import app.yeahbuddy.testing.TestIds

/** The schedule controls, also used by Profile › Training. Weekdays are ISO: 1 = Monday … 7 = Sunday. */
@Suppress("LongParameterList") // three answers and their intents
@Composable
internal fun ScheduleFields(
    daysPerWeek: Int?,
    trainingDays: List<Int>,
    sessionMinutes: Int?,
    onDaysPerWeekChange: (Int) -> Unit,
    onTrainingDayToggle: (Int) -> Unit,
    onSessionMinutesSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = LocalSpacing.current
    val range = ProfileRules.daysPerWeekRange
    Column(modifier.fillMaxWidth()) {
        FieldLabel(stringResource(R.string.schedule_days))
        YbStepper(
            value = daysPerWeek?.toString() ?: stringResource(R.string.schedule_days_none),
            unit = pluralStringResource(R.plurals.schedule_days_unit, daysPerWeek ?: 2),
            // From "not answered", − and + start at the ends of the range.
            onDecrease = { onDaysPerWeekChange(daysPerWeek?.minus(1) ?: range.last) },
            onIncrease = { onDaysPerWeekChange(daysPerWeek?.plus(1) ?: range.first) },
            decreaseLabel = stringResource(R.string.schedule_fewer_days),
            increaseLabel = stringResource(R.string.schedule_more_days),
            canDecrease = daysPerWeek == null || daysPerWeek > range.first,
            canIncrease = daysPerWeek == null || daysPerWeek < range.last,
            modifier = Modifier.testTag(TestIds.ONBOARDING_DAYS_STEPPER),
        )
        FieldLabel(
            buildAnnotatedString {
                append(stringResource(R.string.schedule_which_days))
                append(" ")
                withStyle(SpanStyle(color = YbColors.textTertiary, fontWeight = FontWeight.Normal)) {
                    append(stringResource(R.string.schedule_optional))
                }
            },
            Modifier.padding(top = spacing.xl2),
        )
        DayToggles(daysPerWeek, trainingDays, onTrainingDayToggle)
        FieldLabel(stringResource(R.string.schedule_length), Modifier.padding(top = spacing.xl2))
        LengthSegments(sessionMinutes, onSessionMinutesSelect)
        Text(
            stringResource(R.string.schedule_length_caption),
            style = MaterialTheme.typography.bodySmall,
            color = YbColors.textTertiary,
            modifier = Modifier.padding(top = spacing.xs + spacing.xxs),
        )
    }
}

/** Seven round toggles. A day not picked is disabled once as many days are picked as the stepper says. */
@Composable
private fun DayToggles(daysPerWeek: Int?, trainingDays: List<Int>, onToggle: (Int) -> Unit) {
    val full = trainingDays.size >= (daysPerWeek ?: 0)
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(LocalSpacing.current.xs + LocalSpacing.current.xxs),
    ) {
        weekdays.forEach { day ->
            val on = day in trainingDays
            val name = stringResource(dayNames[day - 1])
            Box(
                Modifier
                    .weight(1f)
                    .size(Sizes.touchMin)
                    .toggleable(value = on, enabled = on || !full, role = Role.Checkbox, onValueChange = {
                        onToggle(day)
                    })
                    .semantics { contentDescription = name }
                    .testTag("${TestIds.ONBOARDING_DAY_TOGGLE}_$day"),
                contentAlignment = Alignment.Center,
            ) {
                DayDot(stringResource(dayShort[day - 1]), on, enabled = on || !full)
            }
        }
    }
}

/** The design's 44dp circle inside the 48dp target: filled with the text colour when on, a hairline ring when off. */
@Composable
private fun DayDot(letter: String, on: Boolean, enabled: Boolean) {
    val scheme = MaterialTheme.colorScheme
    Box(
        Modifier
            .size(Sizes.touchMin - LocalSpacing.current.xs)
            .clip(CircleShape)
            .then(
                if (on) {
                    Modifier.background(scheme.onSurface, CircleShape)
                } else {
                    Modifier.border(YbTokens.Border.hairline, scheme.outline, CircleShape)
                },
            )
            .clearAndSetSemantics {},
        contentAlignment = Alignment.Center,
    ) {
        Text(
            letter,
            style = MaterialTheme.typography.labelLarge,
            color = when {
                on -> scheme.background
                enabled -> scheme.onSurfaceVariant
                else -> YbColors.textTertiary
            },
        )
    }
}

@Composable
private fun LengthSegments(sessionMinutes: Int?, onSelect: (Int) -> Unit) {
    val open = ProfileRules.OPEN_ENDED_MINUTES
    val segments = ProfileRules.sessionLengthChips.map { minutes ->
        val label = if (minutes == open) stringResource(R.string.schedule_length_open) else minutes.toString()
        YbSegment(minutes, label, tag = "${TestIds.ONBOARDING_LENGTH_CHIP}_$minutes")
    }
    YbSegmented(segments, selected = ProfileRules.sessionLengthChip(sessionMinutes), onSelect = onSelect)
}

/** "Rex: 4 sessions of about 60 minutes. Rest days land on Tue, Thu and Sun." Only once the answer is complete. */
@Composable
internal fun ScheduleSummary(
    daysPerWeek: Int?,
    trainingDays: List<Int>,
    sessionMinutes: Int?,
    modifier: Modifier = Modifier,
) {
    val days = daysPerWeek ?: return
    val chip = ProfileRules.sessionLengthChip(sessionMinutes) ?: return
    val minutes = if (chip == ProfileRules.OPEN_ENDED_MINUTES) {
        stringResource(R.string.rex_minutes_open)
    } else {
        pluralStringResource(R.plurals.rex_minutes, chip, chip)
    }
    val restDays = weekdays.filter { it !in trainingDays }.map { stringResource(dayAbbr[it - 1]) }
    val text = buildString {
        append(pluralStringResource(R.plurals.rex_sessions, days, days, minutes))
        if (trainingDays.size == days && restDays.isNotEmpty()) {
            append(" ")
            append(stringResource(R.string.rex_rest_days, joinWithAnd(restDays)))
        }
    }
    CompanionLine(text, modifier)
}

@Composable
private fun joinWithAnd(items: List<String>): String = if (items.size ==
    1
) {
    items.first()
} else {
    stringResource(R.string.list_and, items.dropLast(1).joinToString(", "), items.last())
}

@Composable
private fun CompanionLine(text: String, modifier: Modifier = Modifier) {
    Row(
        modifier
            .padding(top = LocalSpacing.current.xl)
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(YbTokens.Radius.sm))
            .padding(LocalSpacing.current.md)
            .semantics(mergeDescendants = true) {},
        horizontalArrangement = Arrangement.spacedBy(LocalSpacing.current.sm),
    ) {
        Text(REX_FACE, style = MaterialTheme.typography.titleLarge, modifier = Modifier.clearAndSetSemantics {})
        Text(
            buildAnnotatedString {
                withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(stringResource(R.string.rex_label)) }
                append(" ")
                append(text)
            },
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

@Composable
internal fun FieldLabel(text: AnnotatedString, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.padding(bottom = LocalSpacing.current.sm),
    )
}

@Composable
internal fun FieldLabel(text: String, modifier: Modifier = Modifier) = FieldLabel(AnnotatedString(text), modifier)

private const val REX_FACE = "🦖" // 🦖, the companion's default face (design)
private val weekdays = 1..7
private val dayShort = listOf(
    R.string.day_short_1,
    R.string.day_short_2,
    R.string.day_short_3,
    R.string.day_short_4,
    R.string.day_short_5,
    R.string.day_short_6,
    R.string.day_short_7,
)
internal val dayAbbr = listOf(
    R.string.day_abbr_1,
    R.string.day_abbr_2,
    R.string.day_abbr_3,
    R.string.day_abbr_4,
    R.string.day_abbr_5,
    R.string.day_abbr_6,
    R.string.day_abbr_7,
)
private val dayNames = listOf(
    R.string.day_name_1,
    R.string.day_name_2,
    R.string.day_name_3,
    R.string.day_name_4,
    R.string.day_name_5,
    R.string.day_name_6,
    R.string.day_name_7,
)
