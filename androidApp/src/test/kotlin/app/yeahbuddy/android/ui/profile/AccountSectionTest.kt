// Profile › Account (the sign-in parts of s-account) on the JVM with Robolectric: who is signed in, "Save your
// progress" for guests, and the Sign out confirmation, which warns a guest that the phone's workouts will be lost.
package app.yeahbuddy.android.ui.profile

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.yeahbuddy.android.ui.theme.YeahBuddyTheme
import app.yeahbuddy.model.account.AuthProvider
import app.yeahbuddy.profile.ProfileUiState
import app.yeahbuddy.session.SessionState
import app.yeahbuddy.settings.Appearance
import app.yeahbuddy.testing.TestIds
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
class AccountSectionTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private var signOuts = 0
    private var saveProgressTaps = 0

    private val guest = SessionState.Ready(
        uid = "uid-guest",
        isGuest = true,
        email = null,
        provider = AuthProvider.ANONYMOUS,
    )
    private val google = SessionState.Ready(
        uid = "uid-guest",
        isGuest = false,
        email = "sam.lee@mail.com",
        provider = AuthProvider.GOOGLE,
    )

    private val actions = AccountActions(
        onSaveProgress = { saveProgressTaps++ },
        onSignOut = { signOuts++ },
        onWeightUnitChange = {},
        onHeightUnitChange = {},
        onAppearanceChange = {},
        onBodyStats = {},
    )

    private fun show(account: SessionState.Ready, showUid: Boolean = false) = compose.setContent {
        YeahBuddyTheme { AccountUnderTest(account, showUid) }
    }

    @Composable
    private fun AccountUnderTest(account: SessionState.Ready, showUid: Boolean) =
        AccountDetail(account, showUid, ProfileUiState(), Appearance.SYSTEM, actions, onBack = {})

    @Test
    fun given_guest_when_shown_then_guestNoAccountAndSaveProgress() {
        show(guest)

        compose.onNodeWithTag(TestIds.ACCOUNT_SIGNED_IN_AS).assertTextEquals("Guest")
        compose.onNodeWithTag(TestIds.ACCOUNT_PROVIDER).assertTextEquals("No account yet")
        compose.onNodeWithTag(TestIds.ACCOUNT_SAVE_PROGRESS).performClick()
        assertEquals(1, saveProgressTaps)
    }

    @Test
    fun given_guest_when_signOutTapped_then_warnsWorkoutsWillBeLost_andConfirmSignsOut() {
        show(guest)

        compose.onNodeWithTag(TestIds.ACCOUNT_SIGN_OUT).performClick()

        compose.onNodeWithText("You’re a guest, so the workouts on this phone will be lost", substring = true)
            .assertIsDisplayed()
        assertEquals(0, signOuts) // nothing happens until confirmed
        compose.onNodeWithTag(TestIds.SIGN_OUT_CONFIRM).performClick()
        assertEquals(1, signOuts)
        compose.onNodeWithTag(TestIds.SIGN_OUT_CONFIRM).assertDoesNotExist()
    }

    @Test
    fun given_signOutDialog_when_cancelled_then_staysSignedIn() {
        show(guest)

        compose.onNodeWithTag(TestIds.ACCOUNT_SIGN_OUT).performClick()
        compose.onNodeWithText("Cancel").performClick()

        assertEquals(0, signOuts)
        compose.onNodeWithTag(TestIds.SIGN_OUT_CONFIRM).assertDoesNotExist()
    }

    @Test
    fun given_linkedAccount_when_signOutTapped_then_reassuringTextNoGuestWarning() {
        show(google)

        compose.onNodeWithTag(TestIds.ACCOUNT_SIGN_OUT).performClick()

        compose.onNodeWithText(
            "Your account and history stay safe. You can sign in again any time.",
        ).assertIsDisplayed()
        compose.onNodeWithText("You’re a guest", substring = true).assertDoesNotExist()
    }

    @Test
    fun given_linkedAccount_when_shown_then_emailProviderAndNoSaveProgress() {
        show(google)

        compose.onNodeWithTag(TestIds.ACCOUNT_SIGNED_IN_AS).assertTextEquals("sam.lee@mail.com")
        compose.onNodeWithTag(TestIds.ACCOUNT_PROVIDER).assertTextEquals("Google")
        compose.onNodeWithTag(TestIds.ACCOUNT_SAVE_PROGRESS).assertDoesNotExist()
    }

    @Test
    fun given_providers_when_shown_then_eachHasItsLabel_andUnknownNeverCrashes() {
        val labels = mapOf(
            AuthProvider.APPLE to "Apple",
            AuthProvider.PASSWORD to "Email and password",
            "github" to "Other", // a newer server value
        )
        var account by mutableStateOf(google)
        compose.setContent {
            YeahBuddyTheme { AccountUnderTest(account, showUid = false) }
        }

        labels.forEach { (provider, label) ->
            account = google.copy(provider = provider)
            compose.onNodeWithTag(TestIds.ACCOUNT_PROVIDER).assertTextEquals(label)
        }
    }

    @Test
    fun given_devBuild_when_shown_then_uidRow_andPendingForLocalGuest() {
        show(guest.copy(uid = null), showUid = true)

        compose.onNodeWithTag(TestIds.ACCOUNT_UID).assertTextEquals("Not created yet")
    }

    @Test
    fun given_nonDevBuild_when_shown_then_noUidRow() {
        show(guest, showUid = false)

        compose.onNodeWithTag(TestIds.ACCOUNT_UID).assertDoesNotExist()
    }
}
