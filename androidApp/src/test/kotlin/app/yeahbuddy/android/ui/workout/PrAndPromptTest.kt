// The PR celebration (medal + haptic, still shown when animations are off) and what follows a finished workout:
// the summary, then — only when the store says it's due — the notification pre-prompt, once.
package app.yeahbuddy.android.ui.workout

import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.yeahbuddy.android.testing.accessibleLabels
import app.yeahbuddy.android.ui.components.YbButton
import app.yeahbuddy.android.ui.theme.YeahBuddyTheme
import app.yeahbuddy.testing.TestIds
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class PrAndPromptTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val haptics = mutableListOf<HapticFeedbackType>()
    private val fakeHaptics = object : HapticFeedback {
        override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {
            haptics += hapticFeedbackType
        }
    }

    @Test
    fun given_pr_when_celebratedWithAnimationsOff_then_cardShows_andOneHaptic() {
        compose.setContent {
            YeahBuddyTheme {
                CompositionLocalProvider(LocalHapticFeedback provides fakeHaptics) {
                    PrCelebration(WorkoutPreviewData.pr, animate = false)
                }
            }
        }

        compose.onNodeWithTag(TestIds.PR_CELEBRATION).assertIsDisplayed()
        compose.onNodeWithContentDescription(PR_SPOKEN).assertExists()
        assertEquals(1, haptics.size)
    }

    @Test
    fun given_session_when_bannerGiven_then_shownAboveTheCourse() {
        compose.setContent {
            YeahBuddyTheme {
                SessionScreen(WorkoutPreviewData.session, SessionActions.None, onCollapse = {}, banner = {
                    PrCelebration(WorkoutPreviewData.pr, animate = false)
                })
            }
        }

        compose.onNodeWithTag(TestIds.PR_CELEBRATION).assertIsDisplayed()
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE) // Compose finds covered nodes with Region, which LEGACY mode only fakes
    fun given_resting_when_prCelebrated_then_shownOverTheRestScrim_andReachableByTalkBack() {
        compose.setContent {
            YeahBuddyTheme {
                SessionScreen(WorkoutPreviewData.resting, SessionActions.None, onCollapse = {}, banner = {
                    PrCelebration(WorkoutPreviewData.pr, animate = false)
                })
            }
        }
        assertPrOverRest()
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun given_restingOnAWideScreen_when_prCelebrated_then_shownOverTheRestScrim() {
        compose.setContent {
            YeahBuddyTheme {
                ExpandedSession(
                    WorkoutPreviewData.resting,
                    SessionActions.None,
                    onCollapse = {},
                    fold = null,
                    banner = { PrCelebration(WorkoutPreviewData.pr, animate = false) },
                )
            }
        }
        assertPrOverRest()
    }

    private fun assertPrOverRest() {
        compose.waitForIdle()
        val labels = accessibleLabels(compose.activity.window.decorView)
        // Every ticked set starts a rest, so the celebration always shows while the rest sheet is up: not under its
        // scrim.
        assertTrue(PR_SPOKEN in labels, "PR not reachable while resting: $labels")
        assertTrue("Skip rest" in labels) // the rest sheet itself stays usable
        // Composed once (one haptic), not also inside the dimmed session: the full semantics tree counts covered nodes.
        compose.onAllNodesWithTag(TestIds.PR_CELEBRATION).assertCountEquals(1)
    }

    private fun showFinished(promptNext: Boolean) = compose.setContent {
        YeahBuddyTheme {
            val layers = rememberFinishedLayers()
            LaunchedEffect(Unit) {
                layers.summaryOf = "w1"
                layers.promptNext = promptNext
            }
            FinishedOverlays(
                layers,
                summary = { id, _, onDone -> YbButton("summary $id", onClick = onDone) },
                notificationPrompt = { onClose ->
                    NotificationPromptScreen(onAllow = onClose, onNotNow = onClose)
                },
            )
            Text("app")
        }
    }

    @Test
    fun given_firstWorkout_when_summaryClosed_then_promptShownOnce() {
        showFinished(promptNext = true)

        compose.onNodeWithText("summary w1").performClick()
        compose.onNodeWithTag(TestIds.NOTIF_PROMPT).assertIsDisplayed()
        compose.onNodeWithText("Rest-timer alerts, even on the lock screen").assertIsDisplayed()

        compose.onNodeWithTag(TestIds.NOTIF_PROMPT_NOT_NOW).performClick()

        compose.onNodeWithTag(TestIds.NOTIF_PROMPT).assertDoesNotExist()
        compose.onNodeWithText("summary w1").assertDoesNotExist()
    }

    @Test
    fun given_promptNotDue_when_summaryClosed_then_noPrompt() {
        showFinished(promptNext = false)

        compose.onNodeWithText("summary w1").performClick()

        compose.onNodeWithTag(TestIds.NOTIF_PROMPT).assertDoesNotExist()
    }

    @Test
    fun given_prompt_when_allowTapped_then_allowRuns() {
        var allowed = 0
        compose.setContent { YeahBuddyTheme { NotificationPromptScreen(onAllow = { allowed++ }, onNotNow = {}) } }

        compose.onNodeWithText("Stay on track between sets").assertIsDisplayed()
        compose.onNodeWithTag(TestIds.NOTIF_PROMPT_ALLOW).performClick()

        assertEquals(1, allowed)
    }

    private companion object {
        const val PR_SPOKEN = "Personal record. Barbell row, Heaviest weight: 82.5 kg × 8"
    }
}
