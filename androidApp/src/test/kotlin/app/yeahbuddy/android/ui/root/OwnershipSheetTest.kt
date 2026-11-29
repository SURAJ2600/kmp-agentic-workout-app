// The ownership sheet's content on the JVM with Robolectric (M06): a guest's workouts (D2) and another account's
// unbacked-up workouts (D3), the final copy with its one/many forms, the buttons, and disabled buttons while working.
package app.yeahbuddy.android.ui.root

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.yeahbuddy.android.ui.theme.YeahBuddyTheme
import app.yeahbuddy.sync.OwnershipConflict
import app.yeahbuddy.testing.TestIds
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
class OwnershipSheetTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val calls = mutableListOf<String>()
    private val actions = OwnershipActions(
        onAddToAccount = { calls += "add" },
        onDeleteLocal = { calls += "delete" },
        onSignInAsPrevious = { calls += "signIn" },
    )

    private fun show(conflict: OwnershipConflict, busy: Boolean = false) = compose.setContent {
        YeahBuddyTheme { OwnershipContent(conflict, busy, actions) }
    }

    @Test
    fun given_guestWorkouts_when_shown_then_addOrDelete() {
        show(OwnershipConflict.GuestData(workouts = 3, accountEmail = "sam@x.com"))

        compose.onNodeWithTag(TestIds.OWNERSHIP_SHEET).assertIsDisplayed()
        compose.onNodeWithText("Add 3 workouts from this phone to sam@x.com?").assertIsDisplayed()
        compose.onNodeWithTag(TestIds.OWNERSHIP_ADD_TO_ACCOUNT).assertTextEquals("Add to account").performClick()
        compose.onNodeWithTag(TestIds.OWNERSHIP_DELETE_LOCAL).assertTextEquals("Delete from this phone").performClick()
        compose.onNodeWithTag(TestIds.OWNERSHIP_SIGN_IN_PREVIOUS).assertDoesNotExist()
        assertEquals(listOf("add", "delete"), calls)
    }

    @Test
    fun given_oneGuestWorkout_when_shown_then_singular() {
        show(OwnershipConflict.GuestData(workouts = 1, accountEmail = "sam@x.com"))

        compose.onNodeWithText("Add 1 workout from this phone to sam@x.com?").assertIsDisplayed()
    }

    @Test
    fun given_anotherAccountsWorkouts_when_shown_then_signInAsThemOrDelete() {
        show(OwnershipConflict.OtherAccount(unsyncedWorkouts = 2, previousEmail = "a@x.com"))

        compose.onNodeWithText("2 workouts from a@x.com aren’t backed up.").assertIsDisplayed()
        compose.onNodeWithTag(TestIds.OWNERSHIP_SIGN_IN_PREVIOUS).assertTextEquals("Sign in as a@x.com").performClick()
        compose.onNodeWithTag(TestIds.OWNERSHIP_DELETE_LOCAL).assertTextEquals("Delete them and continue")
            .performClick()
        compose.onNodeWithTag(TestIds.OWNERSHIP_ADD_TO_ACCOUNT).assertDoesNotExist()
        assertEquals(listOf("signIn", "delete"), calls)
    }

    @Test
    fun given_oneWorkoutOfAnotherAccount_when_shown_then_singular() {
        show(OwnershipConflict.OtherAccount(unsyncedWorkouts = 1, previousEmail = "a@x.com"))

        compose.onNodeWithText("1 workout from a@x.com isn’t backed up.").assertIsDisplayed()
    }

    @Test
    fun given_noWorkouts_onlySettingsOrRecords_when_shown_then_thisPhonesData() {
        show(OwnershipConflict.GuestData(workouts = 0, accountEmail = "sam@x.com"))

        compose.onNodeWithText("Add this phone’s data to sam@x.com?").assertIsDisplayed()
    }

    @Test
    fun given_guestWorkoutsAndNoEmail_when_shown_then_yourAccount() {
        show(OwnershipConflict.GuestData(workouts = 2, accountEmail = null))

        compose.onNodeWithText("Add 2 workouts from this phone to your account?").assertIsDisplayed()
    }

    @Test
    fun given_guestChangesOnlyAndNoEmail_when_shown_then_thisPhonesDataToYourAccount() {
        show(OwnershipConflict.GuestData(workouts = 0, accountEmail = null))

        compose.onNodeWithText("Add this phone’s data to your account?").assertIsDisplayed()
    }

    @Test
    fun given_anotherAccountsChangesOnly_when_shown_then_someChanges() {
        show(OwnershipConflict.OtherAccount(unsyncedWorkouts = 0, previousEmail = "a@x.com"))

        compose.onNodeWithText("Some changes from a@x.com aren’t backed up.").assertIsDisplayed()
    }

    @Test
    fun given_anotherAccountWithNoEmail_when_shown_then_anotherAccount_andSignInToThatAccount() {
        show(OwnershipConflict.OtherAccount(unsyncedWorkouts = 2, previousEmail = null))

        compose.onNodeWithText("2 workouts from another account aren’t backed up.").assertIsDisplayed()
        compose.onNodeWithTag(TestIds.OWNERSHIP_SIGN_IN_PREVIOUS).assertTextEquals("Sign in to that account")
    }

    @Test
    fun given_working_when_shown_then_buttonsDisabled() {
        show(OwnershipConflict.GuestData(workouts = 3, accountEmail = "sam@x.com"), busy = true)

        compose.onNodeWithTag(TestIds.OWNERSHIP_ADD_TO_ACCOUNT).assertIsNotEnabled()
        compose.onNodeWithTag(TestIds.OWNERSHIP_DELETE_LOCAL).assertIsNotEnabled()
    }
}
