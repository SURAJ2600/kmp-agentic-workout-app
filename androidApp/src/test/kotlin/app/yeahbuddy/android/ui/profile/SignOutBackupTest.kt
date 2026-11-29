// Profile › Account's sync parts on the JVM with Robolectric (M06): the "not backed up" sign-out dialog (copy, buttons,
// and what TalkBack can reach in its window), the "Backing up…" spinner in place of Sign out, and the backup line.
package app.yeahbuddy.android.ui.profile

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.yeahbuddy.android.testing.accessibleLabels
import app.yeahbuddy.android.ui.theme.YeahBuddyTheme
import app.yeahbuddy.profile.ProfileUiState
import app.yeahbuddy.settings.Appearance
import app.yeahbuddy.testing.TestIds
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

@RunWith(RobolectricTestRunner::class)
class SignOutBackupTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val calls = mutableListOf<String>()
    private val actions = SignOutBackupActions(
        onRetry = { calls += "retry" },
        onDelete = { calls += "delete" },
        onCancel = { calls += "cancel" },
        onFinishWorkout = { calls += "finishWorkout" },
    )

    private fun showDialog(workouts: Int) = compose.setContent {
        YeahBuddyTheme { SignOutUnsyncedDialog(workouts, actions) }
    }

    @Test
    fun given_twoWorkouts_when_dialogShown_then_theFinalCopy() {
        showDialog(2)

        compose.onNodeWithTag(TestIds.SIGN_OUT_UNSYNCED_DIALOG).assertIsDisplayed()
        compose.onNodeWithText("2 workouts aren’t backed up yet.").assertIsDisplayed()
        compose.onNodeWithText("Signing out deletes them from this phone.").assertIsDisplayed()
    }

    @Test
    fun given_aWorkoutInProgress_when_theUnsyncedDialogShows_then_itSaysTheWorkoutIsFinishedFirst() {
        compose.setContent { YeahBuddyTheme { SignOutUnsyncedDialog(2, actions, finishesWorkout = true) } }

        compose.onNodeWithText("Signing out deletes them from this phone.").assertIsDisplayed()
        compose.onNodeWithText("Your workout in progress will be finished first.").assertIsDisplayed()
    }

    @Test
    fun given_noWorkoutInProgress_when_theUnsyncedDialogShows_then_noWorkoutLine() {
        showDialog(2)

        compose.onNodeWithText("Your workout in progress will be finished first.").assertDoesNotExist()
    }

    @Test
    fun given_aWorkoutInProgress_when_itsDialogShows_then_theFinalCopy_andEachButtonsAction() {
        compose.setContent { YeahBuddyTheme { SignOutWorkoutDialog(actions) } }

        compose.onNodeWithTag(TestIds.SIGN_OUT_WORKOUT_DIALOG).assertIsDisplayed()
        compose.onNodeWithText("You have a workout in progress.").assertIsDisplayed()
        compose.onNodeWithText("Signing out will finish it and save what you’ve logged.").assertIsDisplayed()
        compose.onNodeWithTag(TestIds.SIGN_OUT_FINISH_WORKOUT).assertTextEquals("Finish and sign out").performClick()
        compose.onNodeWithTag(TestIds.SIGN_OUT_CANCEL).assertTextEquals("Cancel").performClick()

        assertEquals(listOf("finishWorkout", "cancel"), calls)
    }

    @Test
    fun given_oneWorkout_when_dialogShown_then_singular() {
        showDialog(1)

        compose.onNodeWithText("1 workout isn’t backed up yet.").assertIsDisplayed()
    }

    @Test
    fun given_onlyOtherChanges_when_dialogShown_then_someChanges() {
        showDialog(0)

        compose.onNodeWithText("Some changes aren’t backed up yet.").assertIsDisplayed()
        compose.onNodeWithText("Signing out deletes them from this phone.").assertIsDisplayed()
    }

    @Test
    fun given_dialog_when_eachButtonTapped_then_itsAction() {
        showDialog(2)

        compose.onNodeWithTag(TestIds.SIGN_OUT_RETRY_BACKUP).assertTextEquals("Try backup again").performClick()
        compose.onNodeWithTag(TestIds.SIGN_OUT_DELETE).assertTextEquals("Sign out and delete").performClick()
        compose.onNodeWithTag(TestIds.SIGN_OUT_CANCEL).assertTextEquals("Cancel").performClick()

        assertEquals(listOf("retry", "delete", "cancel"), calls)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE) // Compose finds covered nodes with Region, which LEGACY mode only fakes
    fun given_dialog_when_talkBackReadsIt_then_titleBodyAndEveryButtonAreReachable() {
        showDialog(2)
        compose.waitForIdle()

        // The dialog is its own window: read what accessibility services get from it.
        val labels = accessibleLabels(ShadowDialog.getLatestDialog().window!!.decorView)

        listOf(
            "2 workouts aren’t backed up yet.",
            "Signing out deletes them from this phone.",
            "Try backup again",
            "Sign out and delete",
            "Cancel",
        ).forEach { assertTrue(it in labels, "TalkBack can't reach \"$it\": $labels") }
    }

    @Test
    fun given_backupBeforeSignOut_when_running_then_spinnerInsteadOfSignOut() {
        compose.setContent {
            YeahBuddyTheme {
                AccountDetail(
                    PreviewAccounts.google,
                    showUid = false,
                    state = ProfileUiState(),
                    appearance = Appearance.SYSTEM,
                    actions = noAccountActions,
                    onBack = {},
                    sync = AccountSync(signOut = SignOutUi.BackingUp),
                )
            }
        }

        compose.onNodeWithTag(TestIds.SIGN_OUT_PROGRESS).assertIsDisplayed().assertTextEquals("Backing up…")
        compose.onNodeWithTag(TestIds.ACCOUNT_SIGN_OUT).assertDoesNotExist()
    }

    @Test
    fun given_notBackedUp_when_accountShown_then_theDialogOverIt() {
        compose.setContent {
            YeahBuddyTheme {
                AccountDetail(
                    PreviewAccounts.google,
                    showUid = false,
                    state = ProfileUiState(),
                    appearance = Appearance.SYSTEM,
                    actions = noAccountActions,
                    onBack = {},
                    sync = AccountSync(signOut = SignOutUi.NotBackedUp(workouts = 3)),
                )
            }
        }

        compose.onNodeWithTag(TestIds.ACCOUNT_SIGN_OUT).assertIsDisplayed()
        compose.onNodeWithText("3 workouts aren’t backed up yet.").assertIsDisplayed()
    }

    private val now = Instant.parse("2026-11-24T10:00:00Z")
    private val clock = object : Clock {
        override fun now() = now
    }

    private fun showLine(line: BackupLine) = compose.setContent {
        YeahBuddyTheme { BackupLineText(line, clock = clock) }
    }

    @Test
    fun given_aBackup5MinutesAgo_when_shown_then_lastBackedUp5MinutesAgo() {
        showLine(BackupLine.LastBackedUp(now - 5.minutes))

        compose.onNodeWithTag(TestIds.ACCOUNT_LAST_BACKUP).assertTextEquals("Last backed up 5 minutes ago")
    }

    @Test
    fun given_aBackupUnderAMinuteAgo_when_shown_then_justNow() {
        showLine(BackupLine.LastBackedUp(now - 59.seconds))

        compose.onNodeWithTag(TestIds.ACCOUNT_LAST_BACKUP).assertTextEquals("Last backed up just now")
    }

    @Test
    fun given_aBackupAfterTheClockMovedBack_when_shown_then_justNow() {
        showLine(BackupLine.LastBackedUp(now + 1.minutes))

        compose.onNodeWithTag(TestIds.ACCOUNT_LAST_BACKUP).assertTextEquals("Last backed up just now")
    }

    @Test
    fun given_syncing_when_shown_then_backingUp() {
        showLine(BackupLine.BackingUp)

        compose.onNodeWithTag(TestIds.ACCOUNT_LAST_BACKUP).assertTextEquals("Backing up…")
    }

    @Test
    fun given_changesWaitingOffline_when_shown_then_theOfflineText() {
        showLine(BackupLine.Offline)

        compose.onNodeWithTag(TestIds.ACCOUNT_LAST_BACKUP).assertTextEquals("Not backed up yet — you’re offline")
    }

    @Test
    fun given_neverBackedUp_when_shown_then_noLine() {
        showLine(BackupLine.Hidden)

        compose.onNodeWithTag(TestIds.ACCOUNT_LAST_BACKUP).assertDoesNotExist()
    }

    @Test
    fun given_times_when_formatted_then_theSystemsRelativeWords() {
        val en = Locale.US
        assertNull(timeAgo(now - 59.seconds, now, en)) // under a minute: our own "just now"
        assertEquals("1 minute ago", timeAgo(now - 1.minutes, now, en))
        assertEquals("59 minutes ago", timeAgo(now - 59.minutes, now, en))
        assertEquals("3 hours ago", timeAgo(now - 3.hours, now, en))
        assertEquals("2 days ago", timeAgo(now - 2.days, now, en))
        assertNull(timeAgo(now + 1.minutes, now, en)) // a phone clock that moved back
    }
}
