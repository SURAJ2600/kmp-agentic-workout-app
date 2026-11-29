// s-account: who is signed in, the units (kg / lb changes every weight in the app; height cm / ft in is a display
// choice), Appearance (System by default, or always Dark / Light), the body stats with why they exist, and Sign out
// last. Body stats open their editor, or the health-consent screen first when AI use of health details is off.
package app.yeahbuddy.android.ui.profile

import android.content.res.Configuration
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewLightDark
import app.yeahbuddy.android.R
import app.yeahbuddy.android.ui.components.YbListDivider
import app.yeahbuddy.android.ui.components.YbListGroup
import app.yeahbuddy.android.ui.components.YbListRow
import app.yeahbuddy.android.ui.components.YbSegment
import app.yeahbuddy.android.ui.components.YbSegmented
import app.yeahbuddy.android.ui.theme.LocalSpacing
import app.yeahbuddy.android.ui.theme.Sizes
import app.yeahbuddy.android.ui.theme.YeahBuddyTheme
import app.yeahbuddy.model.account.Units
import app.yeahbuddy.profile.HeightUnits
import app.yeahbuddy.profile.ProfileUiState
import app.yeahbuddy.session.SessionState
import app.yeahbuddy.settings.Appearance
import app.yeahbuddy.testing.TestIds

@Composable
fun AccountDetail(
    account: SessionState.Ready,
    showUid: Boolean,
    state: ProfileUiState,
    appearance: Appearance,
    actions: AccountActions,
    onBack: (() -> Unit)?,
    modifier: Modifier = Modifier,
    sync: AccountSync = AccountSync(),
) {
    DetailScaffold(
        title = stringResource(R.string.account_title),
        onBack = onBack,
        modifier = modifier,
        bottom = {
            SignOutButton(
                isGuest = account.isGuest,
                onSignOut = actions.onSignOut,
                backup = sync.signOut,
                backupActions = actions.backup,
            )
        },
    ) {
        AccountSection(account, showUid, actions.onSaveProgress, backupLine = sync.backupLine)
        UnitsGroup(state, actions)
        YbListGroup(header = stringResource(R.string.account_appearance)) {
            YbListRow(stringResource(R.string.account_theme)) {
                YbSegmented(
                    Appearance.entries.map {
                        YbSegment(it, appearanceLabel(it), "${TestIds.ACCOUNT_APPEARANCE}_${it.key}")
                    },
                    selected = appearance,
                    onSelect = actions.onAppearanceChange,
                    modifier = Modifier.width(
                        Sizes.buttonPrimary * 3 + LocalSpacing.current.xl2,
                    ).testTag(TestIds.ACCOUNT_APPEARANCE),
                )
            }
        }
        BodyStatsGroup(state, actions.onBodyStats)
    }
}

@Composable
private fun UnitsGroup(state: ProfileUiState, actions: AccountActions) {
    val segmentWidth = Modifier.width(Sizes.buttonPrimary * 2 + LocalSpacing.current.sm)
    YbListGroup(header = stringResource(R.string.account_units)) {
        YbListRow(stringResource(R.string.body_weight)) {
            YbSegmented(
                listOf(
                    YbSegment(Units.KG, stringResource(R.string.unit_kg), "${TestIds.ACCOUNT_UNITS}_${Units.KG}"),
                    YbSegment(Units.LB, stringResource(R.string.unit_lb), "${TestIds.ACCOUNT_UNITS}_${Units.LB}"),
                ),
                selected = state.weightUnit,
                onSelect = actions.onWeightUnitChange,
                modifier = segmentWidth.testTag(TestIds.ACCOUNT_UNITS),
            )
        }
        YbListDivider()
        YbListRow(stringResource(R.string.body_height)) {
            YbSegmented(
                listOf(
                    YbSegment(HeightUnits.CM, stringResource(R.string.unit_cm)),
                    YbSegment(HeightUnits.FT_IN, stringResource(R.string.unit_ft_in)),
                ),
                selected = state.heightUnit,
                onSelect = actions.onHeightUnitChange,
                modifier = segmentWidth,
            )
        }
    }
}

/** Weight, height, age (and sex once set). Without a current health consent the values read "Off". */
@Composable
private fun BodyStatsGroup(state: ProfileUiState, onBodyStats: () -> Unit) {
    val on = state.canEditBodyStats
    val off = stringResource(R.string.profile_off)
    val notSet = stringResource(R.string.profile_not_set)
    fun shown(value: String?) = if (!on) off else value ?: notSet
    YbListGroup(
        header = stringResource(R.string.profile_body_stats),
        footer = stringResource(if (on) R.string.account_body_footer else R.string.account_body_off_footer),
    ) {
        YbListRow(
            stringResource(R.string.body_weight),
            value = shown(weightValue(state.profile.weightKg, state.weightUnit)),
            onClick = onBodyStats,
            modifier = Modifier.testTag(TestIds.ACCOUNT_BODY_STATS),
        )
        YbListDivider()
        YbListRow(
            stringResource(R.string.body_height),
            value = shown(heightValue(state.profile.heightCm, state.heightUnit)),
            onClick = onBodyStats,
        )
        YbListDivider()
        YbListRow(stringResource(R.string.body_age), value = shown(state.age?.toString()), onClick = onBodyStats)
        YbListDivider()
        YbListRow(
            stringResource(R.string.account_sex),
            value = shown(sexLabel(state.profile.sex)),
            onClick = onBodyStats,
        )
    }
}

@Composable
private fun appearanceLabel(appearance: Appearance) = stringResource(
    when (appearance) {
        Appearance.SYSTEM -> R.string.appearance_system
        Appearance.DARK -> R.string.appearance_dark
        Appearance.LIGHT -> R.string.appearance_light
    },
)

@Composable
internal fun sexLabel(sex: String?): String? = when (sex) {
    "female" -> stringResource(R.string.sex_female)
    "male" -> stringResource(R.string.sex_male)
    "other" -> stringResource(R.string.sex_other)
    else -> null // undisclosed or not answered
}

internal val noAccountActions = AccountActions({}, {}, {}, {}, {}, {})

@PreviewLightDark
@Preview(name = "Font 2.0", fontScale = 2f, uiMode = Configuration.UI_MODE_NIGHT_YES, heightDp = 1400)
@Composable
private fun AccountDetailPreview() = YeahBuddyTheme {
    AccountDetail(PreviewAccounts.google, false, PreviewProfile.state, Appearance.SYSTEM, noAccountActions, onBack = {})
}

/** Everything the user can do on Account. */
class AccountActions(
    val onSaveProgress: () -> Unit,
    val onSignOut: () -> Unit,
    val onWeightUnitChange: (String) -> Unit,
    val onHeightUnitChange: (String) -> Unit,
    val onAppearanceChange: (Appearance) -> Unit,
    val onBodyStats: () -> Unit,
    /** M06: the "not backed up" dialog's buttons. */
    val backup: SignOutBackupActions = SignOutBackupActions.None,
)

/** M06: the sign-out dialogs' buttons ("not backed up", and the workout in progress's [Finish and sign out]). */
class SignOutBackupActions(
    val onRetry: () -> Unit,
    val onDelete: () -> Unit,
    val onCancel: () -> Unit,
    val onFinishWorkout: () -> Unit = {},
) {
    companion object {
        val None = SignOutBackupActions({}, {}, {})
    }
}

/** M06: what sync shows on Account. */
class AccountSync(val backupLine: BackupLine = BackupLine.Hidden, val signOut: SignOutUi = SignOutUi.Idle)
