// The 4 top-level tabs: label, outlined icon, filled icon (selected) and the E2E test id.
package app.yeahbuddy.android.ui.shell

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import app.yeahbuddy.android.R
import app.yeahbuddy.testing.TestIds

enum class AppTab(
    @StringRes val label: Int,
    @DrawableRes val icon: Int,
    @DrawableRes val selectedIcon: Int,
    val testTag: String,
) {
    TODAY(R.string.tab_today, R.drawable.ic_tab_today, R.drawable.ic_tab_today_filled, TestIds.TAB_TODAY),
    WORKOUTS(
        R.string.tab_workouts,
        R.drawable.ic_tab_workouts,
        R.drawable.ic_tab_workouts_filled,
        TestIds.TAB_WORKOUTS,
    ),
    COMPANION(
        R.string.tab_companion,
        R.drawable.ic_tab_companion,
        R.drawable.ic_tab_companion_filled,
        TestIds.TAB_COMPANION,
    ),
    PROFILE(R.string.tab_profile, R.drawable.ic_tab_profile, R.drawable.ic_tab_profile_filled, TestIds.TAB_PROFILE),
}
