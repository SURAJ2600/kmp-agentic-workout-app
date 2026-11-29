// Profile › Body stats: the onboarding body-stat fields as an editor, saved with one button. Only reachable with a
// current health consent (Profile asks first). An emptied box leaves that value as it is: clearing a single body
// stat comes with M17 (plan §12); turning AI use off in Privacy & data deletes them all.
package app.repcoach.android.ui.profile

import android.content.res.Configuration
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewLightDark
import app.repcoach.android.R
import app.repcoach.android.ui.components.YbButton
import app.repcoach.android.ui.onboarding.BodyStatsActions
import app.repcoach.android.ui.onboarding.BodyStatsFields
import app.repcoach.android.ui.onboarding.BodyStatsValues
import app.repcoach.android.ui.theme.RepcoachTheme
import app.repcoach.profile.ProfileUiState

@Suppress("LongParameterList")
@Composable
fun BodyStatsDetail(
    state: ProfileUiState,
    invalidField: String?,
    onWeightUnitChange: (String) -> Unit,
    onSave: (heightCm: Double?, weightKg: Double?, age: Int?, sex: String?) -> Unit,
    onBack: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    var weightKg by rememberSaveable { mutableStateOf(state.profile.weightKg) }
    var heightCm by rememberSaveable { mutableStateOf(state.profile.heightCm) }
    var age by rememberSaveable { mutableStateOf(state.age) }
    var sex by rememberSaveable { mutableStateOf(state.profile.sex) }
    DetailScaffold(
        title = stringResource(R.string.body_stats_title),
        onBack = onBack,
        modifier = modifier,
        bottom = {
            YbButton(
                text = stringResource(R.string.profile_save),
                onClick = { onSave(heightCm, weightKg, age, sex) },
                busy = state.busy,
            )
        },
    ) {
        BodyStatsFields(
            BodyStatsValues(weightKg, heightCm, age, sex, state.weightUnit, state.heightUnit, invalidField),
            BodyStatsActions(
                onWeightChange = { weightKg = it },
                onHeightChange = { heightCm = it },
                onAgeChange = { age = it },
                onSexSelected = { sex = it },
                onWeightUnitChange = onWeightUnitChange,
            ),
        )
    }
}

@PreviewLightDark
@Preview(name = "Font 2.0", fontScale = 2f, uiMode = Configuration.UI_MODE_NIGHT_YES, heightDp = 1000)
@Composable
private fun BodyStatsDetailPreview() = RepcoachTheme {
    BodyStatsDetail(PreviewProfile.state, invalidField = null, onWeightUnitChange = {
    }, onSave = { _, _, _, _ -> }, onBack = {})
}
