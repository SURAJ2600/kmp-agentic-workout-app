// The words for a body area and side ("Left knee", "Lower back", "Shoulder, both sides"): used by the body-map
// toggles, the picked chips and the note's caption. Areas and sides are the API values (ProfileRules).
package app.yeahbuddy.android.ui.onboarding

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import app.yeahbuddy.android.R
import app.yeahbuddy.profile.ProfileRules

@Composable
internal fun injuryLabel(bodyArea: String, side: String?): String {
    val area = stringResource(areaNames[bodyArea] ?: R.string.area_other)
    return when (side) {
        ProfileRules.SIDE_LEFT -> stringResource(R.string.injury_left, area)
        ProfileRules.SIDE_RIGHT -> stringResource(R.string.injury_right, area)
        ProfileRules.SIDE_BOTH -> stringResource(R.string.injury_both, area.capitalised())
        else -> area.capitalised()
    }
}

private fun String.capitalised() = replaceFirstChar { it.titlecase() }

private val areaNames = mapOf(
    "neck" to R.string.area_neck,
    "shoulder" to R.string.area_shoulder,
    "elbow" to R.string.area_elbow,
    "wrist" to R.string.area_wrist,
    "upper_back" to R.string.area_upper_back,
    "lower_back" to R.string.area_lower_back,
    "hip" to R.string.area_hip,
    "knee" to R.string.area_knee,
    "ankle" to R.string.area_ankle,
    "other" to R.string.area_other,
)
