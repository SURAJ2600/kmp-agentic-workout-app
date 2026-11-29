// The companion screens over fixed shared states (M10 S8): the plan card's Start/Dismiss and "Started", "Show all"
// past six rows, reporting a reply by long-press AND by the TalkBack action, a streaming reply kept away from TalkBack
// until it is done, chips / banner Retry / Send, the setup form, and the consent screen's extra companion line.
// M11: the memory chip (read once by TalkBack, a 48 dp Undo, "Undone", no Undo once the server refuses it).
// M10 follow-up: the five coach-style cards (48 dp, read as "Name, description, selected"), no tone slider, and a
// picked style's sample line in the preview.
package app.yeahbuddy.android.ui.companion

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import app.yeahbuddy.android.ui.consent.HealthConsentActions
import app.yeahbuddy.android.ui.consent.HealthConsentScreen
import app.yeahbuddy.android.ui.theme.Sizes
import app.yeahbuddy.android.ui.theme.YeahBuddyTheme
import app.yeahbuddy.companion.ChatBanner
import app.yeahbuddy.companion.ChatBannerKind
import app.yeahbuddy.companion.ChatItem
import app.yeahbuddy.companion.ChatUiState
import app.yeahbuddy.companion.ChipState
import app.yeahbuddy.companion.CompanionRepository
import app.yeahbuddy.companion.CompanionSetupStore
import app.yeahbuddy.companion.CompanionSetupUiState
import app.yeahbuddy.companion.CompanionText
import app.yeahbuddy.companion.MemoryChipUi
import app.yeahbuddy.companion.PlanCardStatus
import app.yeahbuddy.companion.PlanCardUi
import app.yeahbuddy.companion.PlanRowUi
import app.yeahbuddy.memory.MemoryText
import app.yeahbuddy.model.companion.PersonaPresetDto
import app.yeahbuddy.model.companion.ReportReason
import app.yeahbuddy.model.companion.SwapReason
import app.yeahbuddy.network.ApiResult
import app.yeahbuddy.profile.HealthConsentUiState
import app.yeahbuddy.testing.TestIds
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-w411dp-h914dp")
class CompanionScreensTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val calls = mutableListOf<String>()

    private val actions = ChatActions(
        onInput = { calls += "input:$it" },
        onSend = { calls += "send" },
        onSuggestion = { calls += "chip:$it" },
        onRetry = { calls += "retry:$it" },
        onStartPlan = { calls += "start:$it" },
        onDismissPlan = { calls += "dismiss:$it" },
        onReport = { id, reason, comment -> calls += "report:$id:$reason:$comment" },
        onUndoMemory = { calls += "undo:$it" },
    )

    private val styles = listOf(
        PersonaPresetDto("p1", "friend", "Friend", "Warm and fun.", sampleLine = "Look at you go!"),
        PersonaPresetDto("p2", "motivator", "Motivator", "High energy.", sampleLine = "One more!"),
        PersonaPresetDto("p3", "coach", "Real coach", "Honest and demanding.", sampleLine = "Good. Now two more sets."),
        PersonaPresetDto("p4", "drill_sergeant", "Drill sergeant", "Short orders.", sampleLine = "Move."),
        PersonaPresetDto("p5", "teacher", "Teacher", "Patient.", sampleLine = "Slow down the lowering part."),
    )
    private val teacherPreview = "🦖 Rex: Slow down the lowering part."

    private fun chat(state: ChatUiState) = compose.setContent { YeahBuddyTheme { ChatScreen(state, actions) } }

    private fun card(status: PlanCardStatus = PlanCardStatus.PROPOSED, rows: Int = 4) = ChatPreviewData.plan.copy(
        status = status,
        rows = List(rows) { PlanRowUi("e$it", "Exercise $it", "3 × 8–12", null, null) },
    )

    private fun showCard(card: PlanCardUi) = compose.setContent {
        YeahBuddyTheme { PlanCard(card, onStart = { calls += "start" }, onDismiss = { calls += "dismiss" }) }
    }

    private fun memoryChip(state: ChipState, canUndo: Boolean = true) = ChatItem.Memory(
        MemoryChipUi(
            cardId = "e1",
            memoryId = "m1",
            text = MemoryText.chipSaved("Left knee injured"),
            a11yText = MemoryText.chipA11y("Left knee injured"),
            state = state,
            canUndo = canUndo,
        ),
    )

    @Test
    fun given_aMemoryChip_when_shown_then_readOnceForTalkBack_andA48dpUndoCallsTheStore() {
        chat(ChatPreviewData.conversation.copy(messages = listOf(memoryChip(ChipState.IDLE))))

        compose.onNodeWithText("Saved: Left knee injured").assertIsDisplayed()
        compose.onNodeWithContentDescription("Saved to memory: Left knee injured").assertExists()
        compose.onNodeWithTag(TestIds.CHAT_MEMORY_CHIP).assertHeightIsAtLeast(Sizes.touchMin)
        compose.onNodeWithTag(TestIds.CHAT_MEMORY_UNDO, useUnmergedTree = true)
            .assertHeightIsAtLeast(Sizes.touchMin)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
            .performClick()

        assertEquals(listOf("undo:e1"), calls)
    }

    @Test
    fun given_anUndoneChip_when_shown_then_undoneAndNoUndo() {
        chat(ChatPreviewData.conversation.copy(messages = listOf(memoryChip(ChipState.UNDONE))))

        compose.onNodeWithText(MemoryText.UNDONE).assertIsDisplayed()
        compose.onNodeWithTag(TestIds.CHAT_MEMORY_UNDO).assertDoesNotExist()
    }

    @Test
    fun given_aChipTheServerNoLongerUndoes_when_shown_then_noUndo() {
        chat(ChatPreviewData.conversation.copy(messages = listOf(memoryChip(ChipState.IDLE, canUndo = false))))

        compose.onNodeWithTag(TestIds.CHAT_MEMORY_CHIP).assertIsDisplayed()
        compose.onNodeWithTag(TestIds.CHAT_MEMORY_UNDO).assertDoesNotExist()
    }

    @Test
    fun given_aProposedPlan_when_startThenDismissTapped_then_eachCallbackOnce() {
        showCard(card())

        compose.onNodeWithTag(TestIds.PLAN_CARD_TITLE).assertIsDisplayed()
        compose.onNodeWithText("4 exercises · about 40 min").assertIsDisplayed()
        compose.onNodeWithTag(TestIds.PLAN_CARD_START).performClick()
        compose.onNodeWithTag(TestIds.PLAN_CARD_DISMISS).performClick()

        assertEquals(listOf("start", "dismiss"), calls)
    }

    @Test
    fun given_aSwappedAndAKeptRow_when_shown_then_theSwapIsGreyWithoutCareful_andTheKeptRowWarns() {
        val swapped = PlanRowUi(
            "e1",
            "Calf Press",
            "3 × 8–12",
            null,
            caution = null,
            swapNote = CompanionText.swapNote("Barbell Full Squat", SwapReason.INJURY, "knee"),
        )
        val kept = PlanRowUi("e2", "Barbell Lunge", "3 × 8–12", null, CompanionText.caution("may load your knee"))
        showCard(card().copy(rows = listOf(swapped, kept)))

        compose.onNodeWithText("Calf Press").assertIsDisplayed()
        compose.onNodeWithText("Safer swap for Barbell Full Squat (knee)").assertIsDisplayed()
        compose.onAllNodesWithText("Careful: may load your knee").assertCountEquals(1) // the kept row only
        compose.onNodeWithText("Barbell Full Squat").assertDoesNotExist() // no longer a row name
    }

    @Test
    fun given_aStartingPlan_when_shown_then_bothActionsAreOff() {
        showCard(card(PlanCardStatus.STARTING))

        compose.onNodeWithTag(TestIds.PLAN_CARD_START).assertIsNotEnabled()
        compose.onNodeWithTag(TestIds.PLAN_CARD_DISMISS).assertIsNotEnabled()
    }

    @Test
    fun given_aStartedPlan_when_shown_then_startedAndNoActions() {
        showCard(card(PlanCardStatus.STARTED))

        compose.onNodeWithText("Started").assertIsDisplayed()
        compose.onNodeWithTag(TestIds.PLAN_CARD_START).assertDoesNotExist()
        compose.onNodeWithTag(TestIds.PLAN_CARD_DISMISS).assertDoesNotExist()
    }

    @Test
    fun given_eightRows_when_shown_then_sixUntilShowAll() {
        showCard(card(rows = 8))

        compose.onAllNodesWithTag(TestIds.PLAN_CARD_EXERCISE).assertCountEquals(6)
        compose.onNodeWithText(CompanionText.SHOW_ALL).performClick()
        compose.onAllNodesWithTag(TestIds.PLAN_CARD_EXERCISE).assertCountEquals(8)
        compose.onNodeWithText(CompanionText.SHOW_ALL).assertDoesNotExist()
    }

    @Test
    fun given_aReply_when_theTalkBackReportActionRuns_then_theSheet_andSendReportsIt() {
        chat(ChatPreviewData.conversation)

        val node = compose.onNodeWithTag(TestIds.CHAT_MESSAGE_ASSISTANT).fetchSemanticsNode()
        val report = node.config[SemanticsActions.CustomActions].single { it.label == "Report this reply" }
        compose.runOnIdle { report.action() }
        compose.onNodeWithTag(TestIds.REPORT_SEND).assertIsNotEnabled() // a reason first
        compose.onNodeWithTag(TestIds.reportReason(ReportReason.NOT_HELPFUL)).performClick()
        compose.onNodeWithTag(TestIds.REPORT_SEND).performClick()

        assertEquals(listOf("report:r1:not_helpful:"), calls)
    }

    @Test
    fun given_aReply_when_longPressed_then_theReportSheet() {
        chat(ChatPreviewData.conversation)

        compose.onNodeWithTag(TestIds.CHAT_MESSAGE_ASSISTANT).performTouchInput { longClick() }

        compose.onNodeWithTag(TestIds.REPORT_SHEET).assertIsDisplayed()
        compose.onNodeWithText("Not helpful").assertIsDisplayed()
    }

    @Test
    fun given_aReportedReply_when_shown_then_reportedCaption_andNoReportAction() {
        val reported = (ChatPreviewData.conversation.messages[1] as ChatItem.Assistant).copy(
            reported = true,
            canReport = false,
        )
        chat(ChatPreviewData.conversation.copy(messages = listOf(reported)))

        compose.onNodeWithText("Reported").assertIsDisplayed()
        compose.onNodeWithTag(TestIds.CHAT_MESSAGE_ASSISTANT)
            .assert(SemanticsMatcher.keyNotDefined(SemanticsActions.CustomActions))
    }

    @Test
    fun given_aStreamingReply_when_shown_then_hiddenFromTalkBack_untilDone_thenALiveRegion() {
        val reply = ChatPreviewData.conversation.messages[1] as ChatItem.Assistant
        chat(ChatPreviewData.conversation.copy(messages = listOf(reply.copy(streaming = true, canReport = false))))

        compose.onNodeWithTag(TestIds.CHAT_MESSAGE_ASSISTANT)
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.HideFromAccessibility))
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.LiveRegion))
    }

    @Test
    fun given_aFinishedReply_when_shown_then_aPoliteLiveRegion() {
        chat(ChatPreviewData.conversation)

        compose.onNodeWithTag(TestIds.CHAT_MESSAGE_ASSISTANT)
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion))
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.HideFromAccessibility))
    }

    @Test
    fun given_anEmptyChat_when_aChipIsTapped_then_itsIndex() {
        chat(ChatPreviewData.empty)

        compose.onNodeWithText("What should I train today?").assertIsDisplayed()
        compose.onNodeWithTag(TestIds.chatSuggestion(2)).performClick()

        assertEquals(listOf("chip:2"), calls)
    }

    @Test
    fun given_aFailedTurn_when_retryTapped_then_thatMessageIsResent() {
        val failed = ChatBanner(ChatBannerKind.FAILED, CompanionText.failed("Bolt"), CompanionText.RETRY, "m1")
        chat(ChatPreviewData.conversation.copy(banner = failed))

        compose.onNodeWithText("Bolt couldn't answer just now.").assertIsDisplayed()
        compose.onNodeWithTag(TestIds.CHAT_RETRY).performClick()

        assertEquals(listOf("retry:m1"), calls)
    }

    @Test
    fun given_aFailedMessage_when_shown_then_notSent_andATapResendsIt() {
        chat(ChatPreviewData.conversation.copy(messages = listOf(ChatItem.User("m1", "Plan a workout", failed = true))))

        val row = compose.onNodeWithText(CompanionText.NOT_SENT)
        row.assertIsDisplayed()
        row.assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
        row.assert(SemanticsMatcher("retry label") { it.config[SemanticsActions.OnClick].label == CompanionText.RETRY })
        row.performClick()

        assertEquals(listOf("retry:m1"), calls)
    }

    @Test
    fun given_aSentMessage_when_tapped_then_noMarker_andNoRetry() {
        chat(
            ChatPreviewData.conversation.copy(messages = listOf(ChatItem.User("m1", "Plan a workout", failed = false))),
        )

        compose.onNodeWithText(CompanionText.NOT_SENT).assertDoesNotExist()
        compose.onNodeWithText("Plan a workout").assertHasNoClickAction().performClick()

        assertEquals(emptyList(), calls)
    }

    @Test
    fun given_aTurnRunning_when_shown_then_thinking_andSendOff() {
        chat(ChatPreviewData.conversation.copy(typing = true, sending = true, input = "Hi", canSend = false))

        compose.onNodeWithTag(TestIds.CHAT_TYPING).assertIsDisplayed()
        compose.onNodeWithText("Bolt is thinking…").assertIsDisplayed()
        compose.onNodeWithTag(TestIds.CHAT_SEND).assertIsNotEnabled()
    }

    @Test
    fun given_textToSend_when_sendTapped_then_send_andTheCounterShows() {
        chat(ChatPreviewData.conversation.copy(input = "Hi", canSend = true, inputCounter = "1850 / 2000"))

        compose.onNodeWithText("1850 / 2000").assertIsDisplayed()
        compose.onNodeWithTag(TestIds.CHAT_SEND).assertIsEnabled().performClick()

        assertEquals(listOf("send"), calls)
    }

    @Test
    fun given_theSetupForm_when_aFaceAndPersonaAreTapped_then_theirCallbacks_andThePreview() {
        val coach = PersonaPresetDto("p1", "coach", "Real coach", "Honest and demanding.", sampleLine = "Go.")
        val teacher = PersonaPresetDto("p2", "teacher", "Teacher", "Patient.", sampleLine = "Slow down.")
        val state = CompanionSetupUiState(
            personas = listOf(coach, teacher),
            name = "Bolt",
            personaId = "p1",
            previewLine = "🦖 Bolt: Go.",
            canSave = true,
            loading = false,
        )
        compose.setContent {
            YeahBuddyTheme {
                CompanionSetupScreen(
                    state,
                    SetupActions(
                        onEmoji = { calls += "face:$it" },
                        onPersona = { calls += "persona:$it" },
                        onSave = { calls += "save" },
                    ),
                )
            }
        }

        compose.onNodeWithText("Create your companion").assertIsDisplayed()
        compose.onNodeWithTag(TestIds.COMPANION_PREVIEW).assertIsDisplayed()
        compose.onNodeWithText("🦖 Bolt: Go.").assertIsDisplayed()
        compose.onNodeWithTag(TestIds.companionFace(1)).performClick()
        compose.onNodeWithTag(TestIds.companionPersona("teacher")).performClick()
        compose.onNodeWithTag(TestIds.COMPANION_SAVE).performClick()

        assertEquals(listOf("face:🐺", "persona:p2", "save"), calls)
    }

    @Test
    fun given_firstSetup_when_shown_then_noResetRow() {
        setup(CompanionSetupUiState(personas = styles, name = "Bolt", personaId = "p3", loading = false))

        compose.onNodeWithTag(TestIds.COMPANION_RESET_ROW).assertDoesNotExist()
    }

    @Test
    fun given_editingRex_when_resetTapped_then_theRowAsks_andTheAlertsThreeChoicesCallBack() {
        var state by mutableStateOf(
            CompanionSetupUiState(
                personas = styles,
                name = "Rex",
                personaId = "p3",
                loading = false,
                isEdit = true,
                canReset = true,
                resetTitle = "Reset Rex?",
            ),
        )
        compose.setContent {
            YeahBuddyTheme {
                CompanionSetupScreen(
                    state,
                    SetupActions(
                        onResetAlert = { calls += "alert:$it" },
                        onReset = { calls += "reset:$it" },
                    ),
                )
            }
        }

        compose.onNodeWithTag(TestIds.COMPANION_RESET_ROW).performScrollTo()
            .assertHeightIsAtLeast(Sizes.touchMin).assertTextEquals(CompanionText.RESET_ROW).performClick()
        state = state.copy(confirmingReset = true)

        compose.onNodeWithText("Reset Rex?").assertIsDisplayed()
        compose.onNodeWithText("Chat history, name and style are deleted. Your workout log stays.").assertIsDisplayed()
        compose.onNodeWithTag(TestIds.COMPANION_RESET_KEEP_MEMORY).assertTextEquals("Reset companion").performClick()
        compose.onNodeWithTag(TestIds.COMPANION_RESET_DELETE_MEMORY).assertTextEquals("Reset and delete memory")
            .performClick()
        compose.onNodeWithText("Cancel").performClick()

        assertEquals(listOf("alert:true", "reset:false", "reset:true", "alert:false"), calls)
    }

    @Test
    fun given_theFiveStyles_when_shown_then_a48dpCardEach_readAsNameDescriptionSelected_andNoToneSlider() {
        setup(CompanionSetupUiState(personas = styles, name = "Bolt", personaId = "p3", loading = false))

        compose.onNodeWithText(CompanionText.STYLE_LABEL).assertIsDisplayed()
        styles.forEach { style ->
            compose.onNodeWithTag(TestIds.companionPersona(style.key)).performScrollTo()
                .assertHeightIsAtLeast(Sizes.touchMin)
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
                .assert(hasText(style.name).and(hasText(style.description))) // one merged node for TalkBack
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.Selected, style.key == "coach"))
        }
        compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo)).assertCountEquals(0)
        listOf("Tone", "Gentle", "Tough").forEach { compose.onAllNodesWithText(it).assertCountEquals(0) }
    }

    @Test
    fun given_realCoachPicked_when_teacherTapped_then_thePreviewSpeaksInTheTeachersLine() {
        val repo = mockk<CompanionRepository> {
            every { cachedCompanion() } returns null
            coEvery { companion() } returns ApiResult.Ok(null)
            coEvery { personas() } returns ApiResult.Ok(styles)
        }
        val viewModel = CompanionSetupViewModel(CompanionSetupStore(repo))
        compose.setContent { YeahBuddyTheme { CompanionSetupRoute(onSave = {}, onBack = null, viewModel = viewModel) } }
        compose.onNodeWithTag(TestIds.COMPANION_NAME).performTextInput("Rex")

        compose.onNodeWithText("🦖 Rex: Good. Now two more sets.").assertExists() // Real coach is the default (Q2)
        compose.onNodeWithTag(TestIds.companionPersona("teacher")).performScrollTo().performClick()

        compose.onNodeWithTag(TestIds.COMPANION_PREVIEW).performScrollTo().assertTextEquals(teacherPreview)
        compose.onNodeWithTag(TestIds.companionPersona("teacher"))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Selected, true))
    }

    private fun setup(state: CompanionSetupUiState) = compose.setContent {
        YeahBuddyTheme { CompanionSetupScreen(state, SetupActions()) }
    }

    @Test
    fun given_theConsentScreenFromTheCompanion_when_shown_then_theExtraLine() {
        compose.setContent {
            YeahBuddyTheme {
                HealthConsentScreen(
                    HealthConsentUiState(),
                    HealthConsentActions({}, {}, {}, {}),
                    notice = CompanionText.CONSENT_EXTRA,
                )
            }
        }

        compose.onNodeWithText(CompanionText.CONSENT_EXTRA).assertExists()
    }

    /** QA M10 #5: on a short phone the notice must scroll fully clear of the fixed "I agree" / "Not now" bar. */
    @Test
    @Config(qualifiers = "en-w360dp-h640dp")
    fun given_theConsentNoticeOnAShortPhone_when_scrolledTo_then_fullyAboveTheButtons() {
        compose.setContent {
            YeahBuddyTheme {
                HealthConsentScreen(
                    HealthConsentUiState(showAgeCheck = true),
                    HealthConsentActions({}, {}, {}, {}, onReadPolicy = {}),
                    notice = CompanionText.CONSENT_EXTRA,
                )
            }
        }

        val notice = compose.onNodeWithText(CompanionText.CONSENT_EXTRA)
        notice.performScrollTo().assertIsDisplayed()
        val noticeBottom = notice.getUnclippedBoundsInRoot().bottom
        val buttonsTop = compose.onNodeWithTag(TestIds.HEALTH_CONSENT_AGREE).getUnclippedBoundsInRoot().top
        assertTrue(noticeBottom <= buttonsTop, "notice ends at $noticeBottom, the buttons start at $buttonsTop")
    }
}
