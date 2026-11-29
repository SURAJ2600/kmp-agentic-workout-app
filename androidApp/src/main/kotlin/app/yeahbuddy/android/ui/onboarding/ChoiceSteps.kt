// The three single-choice questions (s-goal, s-experience, s-location): a stack of option cards, one picked at a
// time. The values are the API's (ProfileRules.goals, experiences, locationTypes); the words and icons are the
// design's. The gym-photo banner under s-location is left out until M13 (plan §12).
package app.yeahbuddy.android.ui.onboarding

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import app.yeahbuddy.android.R
import app.yeahbuddy.android.ui.components.YbOptionCard
import app.yeahbuddy.android.ui.theme.LocalSpacing
import app.yeahbuddy.testing.TestIds

/** The cards of one question; each carries the test tag `onboarding_option_<value>` (same on iOS). */
@Composable
internal fun ChoiceList(
    options: List<ChoiceOption>,
    selected: String?,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(LocalSpacing.current.sm)) {
        options.forEach { option ->
            YbOptionCard(
                title = stringResource(option.title),
                detail = stringResource(option.detail),
                selected = option.value == selected,
                onClick = { onSelect(option.value) },
                icon = option.icon,
                modifier = Modifier.testTag(optionTag(option.value)),
            )
        }
    }
}

internal fun optionTag(value: String) = "${TestIds.ONBOARDING_OPTION}_$value"

/** One answer: the API [value] and how it looks. */
internal class ChoiceOption(
    val value: String,
    @StringRes val title: Int,
    @StringRes val detail: Int,
    @DrawableRes val icon: Int,
)

internal val goalOptions = listOf(
    ChoiceOption(
        "build_muscle",
        R.string.goal_build_muscle,
        R.string.goal_build_muscle_detail,
        R.drawable.ic_fitness_center,
    ),
    ChoiceOption(
        "lose_fat",
        R.string.goal_lose_fat,
        R.string.goal_lose_fat_detail,
        R.drawable.ic_local_fire_department,
    ),
    ChoiceOption(
        "get_stronger",
        R.string.goal_get_stronger,
        R.string.goal_get_stronger_detail,
        R.drawable.ic_trending_up,
    ),
    ChoiceOption(
        "general_fitness",
        R.string.goal_general_fitness,
        R.string.goal_general_fitness_detail,
        R.drawable.ic_directions_run,
    ),
)

internal val experienceOptions = listOf(
    ChoiceOption("new", R.string.experience_new, R.string.experience_new_detail, R.drawable.ic_eco),
    ChoiceOption(
        "under_1y",
        R.string.experience_under_1y,
        R.string.experience_under_1y_detail,
        R.drawable.ic_trending_flat,
    ),
    ChoiceOption("1_3y", R.string.experience_1_3y, R.string.experience_1_3y_detail, R.drawable.ic_stairs),
    ChoiceOption(
        "over_3y",
        R.string.experience_over_3y,
        R.string.experience_over_3y_detail,
        R.drawable.ic_workspace_premium,
    ),
)

internal val locationOptions = listOf(
    ChoiceOption(
        "full_gym",
        R.string.location_full_gym,
        R.string.location_full_gym_detail,
        R.drawable.ic_fitness_center,
    ),
    ChoiceOption(
        "home_dumbbells",
        R.string.location_home_dumbbells,
        R.string.location_home_dumbbells_detail,
        R.drawable.ic_home,
    ),
    ChoiceOption(
        "bodyweight",
        R.string.location_bodyweight,
        R.string.location_bodyweight_detail,
        R.drawable.ic_self_improvement,
    ),
)
