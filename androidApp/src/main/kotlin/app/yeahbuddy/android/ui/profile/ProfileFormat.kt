// How Profile writes its values ("78 kg · 180 cm", "kg · cm", "M W F S", "5′11″"). Only display: the numbers come
// from the store in kg and cm and are converted with the shared BodyUnits.
package app.yeahbuddy.android.ui.profile

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import app.yeahbuddy.android.R
import app.yeahbuddy.android.ui.onboarding.BodyStatsInput
import app.yeahbuddy.model.account.ProfileDto
import app.yeahbuddy.model.account.Units
import app.yeahbuddy.profile.BodyUnits
import app.yeahbuddy.profile.HeightUnits
import app.yeahbuddy.profile.ProfileUiState

@Composable
internal fun weightUnitLabel(unit: String) = stringResource(
    if (unit ==
        Units.LB
    ) {
        R.string.unit_lb
    } else {
        R.string.unit_kg
    },
)

@Composable
internal fun heightUnitLabel(unit: String) =
    stringResource(if (unit == HeightUnits.FT_IN) R.string.unit_ft_in else R.string.unit_cm)

@Composable
internal fun weightValue(kg: Double?, unit: String): String? = kg?.let {
    stringResource(R.string.profile_value_unit, BodyStatsInput.weightText(it, unit), weightUnitLabel(unit))
}

@Composable
internal fun heightValue(cm: Double?, unit: String): String? = cm?.let {
    if (unit == HeightUnits.FT_IN) {
        val ftIn = BodyUnits.feetInches(it)
        stringResource(R.string.profile_height_ft_in, ftIn.feet, ftIn.inches)
    } else {
        stringResource(R.string.profile_value_unit, BodyStatsInput.cmText(it), stringResource(R.string.unit_cm))
    }
}

/** "78 kg · 180 cm", one of them, "Not set", or "Off" without a current health consent. */
@Composable
internal fun bodyStatsSummary(state: ProfileUiState): String {
    if (!state.canEditBodyStats) return stringResource(R.string.profile_off)
    val parts = listOfNotNull(
        weightValue(state.profile.weightKg, state.weightUnit),
        heightValue(state.profile.heightCm, state.heightUnit),
    )
    return when (parts.size) {
        0 -> stringResource(R.string.profile_not_set)
        1 -> parts.first()
        else -> stringResource(R.string.profile_pair, parts[0], parts[1])
    }
}

/** "M W F S" for picked weekdays, else "4 days a week", else "Not set". */
@Composable
internal fun trainingDaysSummary(profile: ProfileDto): String {
    val days = profile.trainingDays.orEmpty().sorted()
    val perWeek = profile.daysPerWeek
    return when {
        days.isNotEmpty() -> days.map { stringResource(dayShortNames[it - 1]) }.joinToString(" ")
        perWeek != null -> pluralStringResource(R.plurals.profile_days_per_week, perWeek, perWeek)
        else -> stringResource(R.string.profile_not_set)
    }
}

private val dayShortNames = listOf(
    R.string.day_short_1,
    R.string.day_short_2,
    R.string.day_short_3,
    R.string.day_short_4,
    R.string.day_short_5,
    R.string.day_short_6,
    R.string.day_short_7,
)
