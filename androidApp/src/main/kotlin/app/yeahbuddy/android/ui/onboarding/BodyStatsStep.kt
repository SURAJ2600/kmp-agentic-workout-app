// s-body-stats: weight, height, age, the kg / lb units and sex for the calorie formula, all optional. The same
// fields edit body stats in Profile. Each box keeps the text the user typed (so "78." stays while typing) and sends
// the parsed kg / cm / age to the store on every change; switching units re-prints the boxes from the stored value.
package app.yeahbuddy.android.ui.onboarding

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardType
import app.yeahbuddy.android.R
import app.yeahbuddy.android.ui.components.YbSegment
import app.yeahbuddy.android.ui.components.YbSegmented
import app.yeahbuddy.android.ui.components.YbTextField
import app.yeahbuddy.android.ui.theme.LocalSpacing
import app.yeahbuddy.android.ui.theme.Sizes
import app.yeahbuddy.android.ui.theme.YbColors
import app.yeahbuddy.model.account.Units
import app.yeahbuddy.profile.HeightUnits
import app.yeahbuddy.testing.TestIds

/** The values as the stores hold them (kg, cm, whole years) plus how to show them. */
internal class BodyStatsValues(
    val weightKg: Double?,
    val heightCm: Double?,
    val age: Int?,
    val sex: String?,
    val weightUnit: String,
    val heightUnit: String,
    /** ProfileRules' field name of a value that was refused ("weightKg", "heightCm", "birthYear"). */
    val invalidField: String? = null,
)

internal class BodyStatsActions(
    val onWeightChange: (Double?) -> Unit,
    val onHeightChange: (Double?) -> Unit,
    val onAgeChange: (Int?) -> Unit,
    val onSexSelected: (String?) -> Unit,
    val onWeightUnitChange: (String) -> Unit,
)

@Composable
internal fun BodyStatsFields(values: BodyStatsValues, actions: BodyStatsActions, modifier: Modifier = Modifier) {
    val spacing = LocalSpacing.current
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(spacing.lg)) {
        Row(horizontalArrangement = Arrangement.spacedBy(spacing.md)) {
            WeightBox(values, actions.onWeightChange, Modifier.weight(1f))
            HeightBox(values, actions.onHeightChange, Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(spacing.md), verticalAlignment = Alignment.Bottom) {
            AgeBox(values, actions.onAgeChange, Modifier.weight(1f))
            Column(Modifier.weight(1f)) {
                FieldLabel(stringResource(R.string.body_units))
                YbSegmented(
                    listOf(
                        YbSegment(Units.KG, stringResource(R.string.unit_kg)),
                        YbSegment(Units.LB, stringResource(R.string.unit_lb)),
                    ),
                    selected = values.weightUnit,
                    onSelect = actions.onWeightUnitChange,
                    height = Sizes.buttonPrimary,
                )
            }
        }
        Column {
            FieldLabel(stringResource(R.string.body_sex))
            YbSegmented(
                listOf(
                    YbSegment<String?>("female", stringResource(R.string.sex_female)),
                    YbSegment<String?>("male", stringResource(R.string.sex_male)),
                    YbSegment<String?>(null, stringResource(R.string.sex_skip)),
                ),
                selected = values.sex,
                onSelect = actions.onSexSelected,
                modifier = Modifier.testTag(TestIds.ONBOARDING_SEX),
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(spacing.sm)) {
            Icon(
                painterResource(R.drawable.ic_info),
                null,
                Modifier.size(Sizes.iconSmall),
                tint = YbColors.textTertiary,
            )
            Text(
                stringResource(R.string.body_calorie_note),
                style = MaterialTheme.typography.bodySmall,
                color = YbColors.textTertiary,
            )
        }
    }
}

@Composable
private fun WeightBox(values: BodyStatsValues, onChange: (Double?) -> Unit, modifier: Modifier = Modifier) {
    var text by rememberSaveable(values.weightUnit) {
        mutableStateOf(BodyStatsInput.weightText(values.weightKg, values.weightUnit))
    }
    val invalid = values.invalidField == "weightKg"
    NumberBox(
        value = text,
        onValueChange = {
            text = BodyStatsInput.clean(it, decimal = true)
            onChange(BodyStatsInput.weightKg(text, values.weightUnit, values.weightKg))
        },
        label = stringResource(R.string.body_weight),
        suffix = stringResource(if (values.weightUnit == Units.LB) R.string.unit_lb else R.string.unit_kg),
        decimal = true,
        error = if (invalid) stringResource(R.string.body_invalid_weight) else null,
        modifier = modifier,
        inputModifier = Modifier.testTag(TestIds.ONBOARDING_WEIGHT),
    )
}

@Composable
private fun HeightBox(values: BodyStatsValues, onChange: (Double?) -> Unit, modifier: Modifier = Modifier) {
    val error = if (values.invalidField == "heightCm") stringResource(R.string.body_invalid_height) else null
    if (values.heightUnit == HeightUnits.FT_IN) {
        var feet by rememberSaveable(values.heightUnit) { mutableStateOf(BodyStatsInput.feetText(values.heightCm)) }
        var inches by rememberSaveable(values.heightUnit) { mutableStateOf(BodyStatsInput.inchesText(values.heightCm)) }
        val feetLabel = stringResource(R.string.body_height_feet)
        val inchesLabel = stringResource(R.string.body_height_inches)
        Column(modifier) {
            FieldLabel(stringResource(R.string.body_height))
            Row(horizontalArrangement = Arrangement.spacedBy(LocalSpacing.current.sm)) {
                NumberBox(
                    value = feet,
                    onValueChange = {
                        feet = BodyStatsInput.clean(it).take(1)
                        onChange(BodyStatsInput.heightCmFromFeetInches(feet, inches, values.heightCm))
                    },
                    label = null,
                    suffix = stringResource(R.string.unit_ft),
                    error = error,
                    modifier = Modifier.weight(1f),
                    inputModifier = Modifier.testTag(TestIds.ONBOARDING_HEIGHT).semantics {
                        contentDescription =
                            feetLabel
                    },
                )
                NumberBox(
                    value = inches,
                    onValueChange = {
                        inches = BodyStatsInput.clean(it).take(2)
                        onChange(BodyStatsInput.heightCmFromFeetInches(feet, inches, values.heightCm))
                    },
                    label = null,
                    suffix = stringResource(R.string.unit_in),
                    modifier = Modifier.weight(1f),
                    inputModifier = Modifier.testTag("${TestIds.ONBOARDING_HEIGHT}_inches").semantics {
                        contentDescription = inchesLabel
                    },
                )
            }
        }
    } else {
        var text by rememberSaveable(values.heightUnit) { mutableStateOf(BodyStatsInput.cmText(values.heightCm)) }
        NumberBox(
            value = text,
            onValueChange = {
                text = BodyStatsInput.clean(it)
                onChange(BodyStatsInput.heightCmFromCm(text, values.heightCm))
            },
            label = stringResource(R.string.body_height),
            suffix = stringResource(R.string.unit_cm),
            error = error,
            modifier = modifier,
            inputModifier = Modifier.testTag(TestIds.ONBOARDING_HEIGHT),
        )
    }
}

@Composable
private fun AgeBox(values: BodyStatsValues, onChange: (Int?) -> Unit, modifier: Modifier = Modifier) {
    var text by rememberSaveable { mutableStateOf(values.age?.toString().orEmpty()) }
    NumberBox(
        value = text,
        onValueChange = {
            text = BodyStatsInput.clean(it).take(AGE_DIGITS)
            onChange(text.toIntOrNull())
        },
        label = stringResource(R.string.body_age),
        suffix = stringResource(R.string.body_years),
        error = if (values.invalidField == "birthYear") stringResource(R.string.body_invalid_age) else null,
        modifier = modifier,
        inputModifier = Modifier.testTag(TestIds.ONBOARDING_AGE),
    )
}

/** A 56dp box with the number in the condensed numeral face and its unit inside on the right. */
@Suppress("LongParameterList")
@Composable
private fun NumberBox(
    value: String,
    onValueChange: (String) -> Unit,
    label: String?,
    suffix: String,
    modifier: Modifier = Modifier,
    inputModifier: Modifier = Modifier,
    decimal: Boolean = false,
    error: String? = null,
) {
    YbTextField(
        value = value,
        onValueChange = onValueChange,
        label = label,
        suffix = suffix,
        help = error,
        isError = error != null,
        textStyle = numeralStyle(),
        keyboardOptions = KeyboardOptions(keyboardType = if (decimal) KeyboardType.Decimal else KeyboardType.Number),
        modifier = modifier,
        inputModifier = inputModifier,
    )
}

/** The condensed numeral face (numeralL) at the size of titleL, as the design's 24px body-stat numbers. */
@Composable
private fun numeralStyle(): TextStyle = MaterialTheme.typography.displayMedium.copy(
    fontSize = MaterialTheme.typography.titleLarge.fontSize,
    lineHeight = MaterialTheme.typography.titleLarge.lineHeight,
)

private const val AGE_DIGITS = 3
