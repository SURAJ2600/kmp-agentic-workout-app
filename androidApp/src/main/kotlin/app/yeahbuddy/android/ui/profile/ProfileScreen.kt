// The Profile tab (s-profile): a grouped list (Account, Units, Body stats, Training days; Coach, Memory; Privacy &
// data) whose rows open the details. Rows for later milestones (Subscription, Reports, Import, Notifications, Email,
// Help) are left out until they exist (plan §12). M11: Memory ("8 items") when ProfileUiState shows it. M10
// follow-up: Coach ("🦖 Rex · Friend") once the user has a coach; it opens "Edit companion".
// Values sit right-aligned so the list answers "what's set?".
package app.yeahbuddy.android.ui.profile

import android.content.res.Configuration
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewLightDark
import app.yeahbuddy.android.R
import app.yeahbuddy.android.ui.components.YbListDivider
import app.yeahbuddy.android.ui.components.YbListGroup
import app.yeahbuddy.android.ui.components.YbListRow
import app.yeahbuddy.android.ui.components.YbScreenColumn
import app.yeahbuddy.android.ui.theme.LocalSpacing
import app.yeahbuddy.android.ui.theme.YeahBuddyTheme
import app.yeahbuddy.companion.CompanionText
import app.yeahbuddy.memory.MemoryText
import app.yeahbuddy.model.account.ProfileDto
import app.yeahbuddy.profile.HealthConsentState
import app.yeahbuddy.profile.ProfileCoachRow
import app.yeahbuddy.profile.ProfileMemoryRow
import app.yeahbuddy.profile.ProfileUiState
import app.yeahbuddy.session.SessionState
import app.yeahbuddy.testing.TestIds

@Composable
fun ProfileHome(
    account: SessionState.Ready,
    state: ProfileUiState,
    onOpen: (ProfileDestination) -> Unit,
    onBodyStats: () -> Unit,
    onCoach: () -> Unit,
    modifier: Modifier = Modifier,
) {
    YbScreenColumn(
        gap = LocalSpacing.current.lg,
        modifier = modifier.testTag(TestIds.PROFILE_SCREEN),
        scrollable = true,
    ) {
        Text(
            stringResource(R.string.profile_title),
            style = MaterialTheme.typography.headlineLarge,
            modifier = Modifier.semantics { heading() },
        )
        YbListGroup {
            YbListRow(
                stringResource(R.string.profile_account),
                value = account.email ?: stringResource(R.string.account_guest),
                icon = R.drawable.ic_account_circle,
                onClick = { onOpen(ProfileDestination.ACCOUNT) },
                modifier = Modifier.testTag(TestIds.PROFILE_ACCOUNT_ROW),
            )
            YbListDivider()
            YbListRow(
                stringResource(R.string.profile_units),
                value = stringResource(
                    R.string.profile_pair,
                    weightUnitLabel(state.weightUnit),
                    heightUnitLabel(state.heightUnit),
                ),
                icon = R.drawable.ic_straighten,
                onClick = { onOpen(ProfileDestination.ACCOUNT) },
            )
            YbListDivider()
            YbListRow(
                stringResource(R.string.profile_body_stats),
                value = bodyStatsSummary(state),
                icon = R.drawable.ic_monitor_weight,
                onClick = onBodyStats,
            )
            YbListDivider()
            YbListRow(
                stringResource(R.string.profile_training),
                value = trainingDaysSummary(state.profile),
                icon = R.drawable.ic_calendar_month,
                onClick = { onOpen(ProfileDestination.TRAINING) },
                modifier = Modifier.testTag(TestIds.PROFILE_TRAINING_ROW),
            )
        }
        CompanionRowsGroup(state, onCoach = onCoach, onMemory = { onOpen(ProfileDestination.MEMORY) })
        YbListGroup {
            YbListRow(
                stringResource(R.string.profile_privacy),
                icon = R.drawable.ic_shield,
                onClick = { onOpen(ProfileDestination.PRIVACY) },
                modifier = Modifier.testTag(TestIds.PROFILE_PRIVACY_ROW),
            )
        }
    }
}

/** Profile › Coach ("🦖 Rex · Friend") and M11's Memory ("8 items"; no value without consent or offline). */
@Composable
private fun CompanionRowsGroup(state: ProfileUiState, onCoach: () -> Unit, onMemory: () -> Unit) {
    val coach = state.coachRow
    val memory = state.memoryRow
    if (!coach.show && !memory.show) return
    YbListGroup {
        if (coach.show) {
            YbListRow(
                CompanionText.PROFILE_COACH_ROW,
                value = coach.value,
                icon = R.drawable.ic_tab_companion,
                onClick = onCoach,
                modifier = Modifier.testTag(TestIds.PROFILE_COACH_ROW),
            )
        }
        if (coach.show && memory.show) YbListDivider()
        if (memory.show) {
            YbListRow(
                MemoryText.PROFILE_ROW,
                value = memory.value,
                icon = R.drawable.ic_psychology,
                onClick = onMemory,
                modifier = Modifier.testTag(TestIds.PROFILE_MEMORY_ROW),
            )
        }
    }
}

/** The details the list opens. */
enum class ProfileDestination { ACCOUNT, BODY_STATS, TRAINING, PRIVACY, MEMORY, COACH }

internal object PreviewProfile {
    val state = ProfileUiState(
        profile = ProfileDto(
            goal = "build_muscle",
            experience = "1_3y",
            daysPerWeek = 4,
            trainingDays = listOf(1, 3, 5, 6),
            sessionMinutes = 60,
            locationType = "full_gym",
            heightCm = 180.0,
            weightKg = 78.0,
            birthYear = 1997,
            sex = "male",
        ),
        age = 29,
        healthConsent = HealthConsentState.GRANTED,
        memoryRow = ProfileMemoryRow(show = true, value = MemoryText.itemCount(8)),
        coachName = "Rex",
        coachRow = ProfileCoachRow(show = true, value = CompanionText.coachRowValue("🦖", "Rex", "Friend")),
    )
}

@PreviewLightDark
@Preview(name = "Font 2.0", fontScale = 2f, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun ProfileHomePreview() = YeahBuddyTheme {
    ProfileHome(PreviewAccounts.google, PreviewProfile.state, onOpen = {}, onBodyStats = {}, onCoach = {})
}
