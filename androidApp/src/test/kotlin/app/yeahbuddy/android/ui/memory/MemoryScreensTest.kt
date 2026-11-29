// The memory viewer over fixed shared states (M11 S7): the groups with their captions and count, Edit and Delete as
// 48 dp buttons whose TalkBack labels name the fact, the edit sheet (text, categories, Save on/off, Delete, its error),
// "Delete all memory" and its dialog, the consent / offline / error gates with their buttons, the empty text, and
// the Privacy withdrawal text kept equal to the shared copy.
package app.yeahbuddy.android.ui.memory

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import app.yeahbuddy.android.R
import app.yeahbuddy.android.ui.theme.Sizes
import app.yeahbuddy.android.ui.theme.YeahBuddyTheme
import app.yeahbuddy.memory.MemoryEditUi
import app.yeahbuddy.memory.MemoryGate
import app.yeahbuddy.memory.MemoryText
import app.yeahbuddy.memory.MemoryUiState
import app.yeahbuddy.model.memory.MemoryCategory
import app.yeahbuddy.testing.TestIds
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-w411dp-h914dp")
class MemoryScreensTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val calls = mutableListOf<String>()

    private val actions = MemoryActions(
        onRetry = { calls += "retry" },
        onReviewConsent = { calls += "consent" },
        onEdit = { calls += "edit:$it" },
        onEditText = { calls += "text:$it" },
        onEditCategory = { calls += "category:$it" },
        onSaveEdit = { calls += "save" },
        onCancelEdit = { calls += "cancel" },
        onDelete = { calls += "delete:$it" },
        onClearAll = { calls += "clearAll" },
        onConfirmClearAll = { calls += "confirmClearAll" },
        onCancelClearAll = { calls += "cancelClearAll" },
    )

    private fun show(state: MemoryUiState) =
        compose.setContent { YeahBuddyTheme { MemoryScreen(state, actions, onBack = {}) } }

    private val knee = "Left knee — no deep knee bends"

    @Test
    fun given_memories_when_shown_then_theCountIsInTheTopBar_andHeadingsStartAtTheCardEdge() {
        show(MemoryPreviewData.list)

        val count = compose.onNodeWithText("3 items").getUnclippedBoundsInRoot()
        val intro = compose.onNodeWithTag(TestIds.MEMORY_INTRO).getUnclippedBoundsInRoot()
        assertTrue(count.bottom <= intro.top, "s-memory: \"3 items\" sits in the top bar, not on the intro line")
        val heading = compose.onNodeWithText("Injuries").getUnclippedBoundsInRoot()
        val card = compose.onNodeWithTag(TestIds.memoryGroup(MemoryCategory.INJURY)).getUnclippedBoundsInRoot()
        assertEquals(card.left, heading.left) // aligned with the card, not inset to its text
    }

    @Test
    fun given_memories_when_shown_then_theGroupsInOrder_withCaptions_count_andIntro() {
        show(MemoryPreviewData.list)

        compose.onNodeWithTag(TestIds.MEMORY_INTRO).assertIsDisplayed()
        compose.onNodeWithText("Rex plans with these. Edit or delete anything.").assertIsDisplayed()
        compose.onNodeWithText("3 items").assertIsDisplayed()
        listOf(MemoryCategory.INJURY, MemoryCategory.EQUIPMENT, MemoryCategory.OTHER).forEach {
            compose.onNodeWithTag(TestIds.memoryGroup(it)).assertExists()
        }
        compose.onNodeWithTag(TestIds.memoryGroup(MemoryCategory.DIET)).assertDoesNotExist()
        compose.onAllNodesWithTag(TestIds.MEMORY_ITEM).assertCountEquals(3)
        compose.onNodeWithText("Injuries").assertIsDisplayed()
        compose.onNodeWithText("From chat, 16 Nov").assertIsDisplayed()
        compose.onNodeWithText("Until Fri").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag(TestIds.MEMORY_CLEAR_ALL).performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag(TestIds.MEMORY_EMPTY).assertDoesNotExist()
    }

    @Test
    fun given_aRow_when_editAndDeleteAreUsedByTalkBack_then_labelledWithTheFact_48dp_andEachCallsOnce() {
        show(MemoryPreviewData.list)

        listOf("Edit $knee", "Delete $knee").forEach { label ->
            compose.onNodeWithContentDescription(label)
                .assertHeightIsAtLeast(Sizes.touchMin)
                .assertWidthIsAtLeast(Sizes.touchMin)
                .performClick()
        }

        assertEquals(listOf("edit:m1", "delete:m1"), calls)
    }

    @Test
    fun given_theEditSheet_when_used_then_textCategoriesSaveAndDeleteCallTheStore() {
        show(MemoryPreviewData.list.copy(editing = MemoryEditUi("m1", knee, MemoryCategory.INJURY, canSave = true)))

        compose.onNodeWithTag(TestIds.MEMORY_EDIT_SHEET).assertIsDisplayed()
        compose.onNodeWithText(MemoryText.EDIT_TITLE).assertIsDisplayed()
        MemoryCategory.GROUP_ORDER.forEach { compose.onNodeWithTag(TestIds.memoryEditCategory(it)).assertExists() }
        compose.onNodeWithTag(TestIds.MEMORY_EDIT_TEXT).performTextReplacement("Left knee better")
        compose.onNodeWithTag(TestIds.memoryEditCategory(MemoryCategory.DIET)).performClick()
        compose.onNodeWithTag(TestIds.MEMORY_EDIT_SAVE).performScrollTo().assertIsEnabled().performClick()
        compose.onNodeWithTag(TestIds.MEMORY_EDIT_DELETE).performScrollTo().performClick()

        assertEquals(listOf("text:Left knee better", "category:diet", "save", "delete:m1"), calls)
    }

    @Test
    fun given_anUnchangedEdit_withAnError_when_shown_then_saveIsOff_andTheErrorShows() {
        val edit = MemoryEditUi("m1", knee, MemoryCategory.INJURY, canSave = false, error = MemoryText.OFFLINE)
        show(MemoryPreviewData.list.copy(editing = edit))

        compose.onNodeWithTag(TestIds.MEMORY_EDIT_SAVE).performScrollTo().assertIsNotEnabled()
        compose.onNodeWithText(MemoryText.OFFLINE).assertExists()
    }

    @Test
    fun given_deleteAll_when_tapped_then_itAsks_andTheDialogConfirmsOrCancels() {
        show(MemoryPreviewData.list.copy(confirmClearAll = true))

        compose.onNodeWithText(MemoryText.CLEAR_ALL_TITLE).assertIsDisplayed()
        compose.onNodeWithText(MemoryText.CLEAR_ALL_BODY).assertIsDisplayed()
        compose.onNodeWithTag(TestIds.MEMORY_CLEAR_CANCEL).performClick()
        compose.onNodeWithTag(TestIds.MEMORY_CLEAR_CONFIRM).performClick()

        assertEquals(listOf("cancelClearAll", "confirmClearAll"), calls)
    }

    @Test
    fun given_theDeleteAllButton_when_tapped_then_theStoreIsAsked() {
        show(MemoryPreviewData.list)

        compose.onNodeWithText(MemoryText.CLEAR_ALL).performScrollTo().performClick()

        assertEquals(listOf("clearAll"), calls)
    }

    @Test
    fun given_noConsent_when_shown_then_theGate_reviewConsent_andDeleteAll_butNoList() {
        show(MemoryPreviewData.consent)

        compose.onNodeWithTag(TestIds.MEMORY_CONSENT_GATE).assertIsDisplayed()
        compose.onNodeWithText(MemoryText.CONSENT_GATE).assertIsDisplayed()
        compose.onNodeWithTag(TestIds.MEMORY_INTRO).assertDoesNotExist()
        compose.onNodeWithTag(TestIds.MEMORY_CLEAR_ALL).assertIsDisplayed()
        compose.onNodeWithTag(TestIds.MEMORY_CONSENT_REVIEW).performClick()

        assertEquals(listOf("consent"), calls)
    }

    @Test
    fun given_offline_when_shown_then_itsTextAboveRetry() = assertGate(MemoryGate.OFFLINE, MemoryText.OFFLINE)

    @Test
    fun given_anyOtherFailure_when_shown_then_couldntLoadAboveRetry() =
        assertGate(MemoryGate.ERROR, "Couldn't load your memory.")

    private fun assertGate(gate: MemoryGate, text: String) {
        show(MemoryUiState(loading = false, gate = gate))

        compose.onNodeWithText(text).assertIsDisplayed()
        compose.onNodeWithTag(TestIds.MEMORY_CLEAR_ALL).assertDoesNotExist()
        compose.onNodeWithTag(TestIds.MEMORY_RETRY).performClick()
        assertEquals(listOf("retry"), calls)
    }

    @Test
    fun given_nothingSaved_when_shown_then_theEmptyText_andNoDeleteAll() {
        show(MemoryUiState(loading = false, intro = MemoryText.intro(""), emptyText = MemoryText.EMPTY))

        compose.onNodeWithTag(TestIds.MEMORY_EMPTY).assertIsDisplayed()
        compose.onNodeWithText("Your coach plans with these. Edit or delete anything.").assertIsDisplayed()
        compose.onNodeWithTag(TestIds.MEMORY_CLEAR_ALL).assertDoesNotExist()
    }

    @Test
    fun given_thePrivacyWithdrawal_when_read_then_itIsTheSharedText() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertEquals(MemoryText.WITHDRAW_BODY, context.getString(R.string.privacy_withdraw_body))
    }
}
