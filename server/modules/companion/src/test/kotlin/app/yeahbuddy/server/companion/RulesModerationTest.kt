// The moderation rules (plan M10 D10/D11): clear self-harm statements are blocked before any model call; gym talk
// that sounds similar passes; the provider's content filter turns the reply into the fixed notice.
package app.yeahbuddy.server.companion

import app.yeahbuddy.server.companion.safety.Notices
import app.yeahbuddy.server.companion.safety.RulesModeration
import app.yeahbuddy.server.companion.safety.Verdict
import kotlin.test.Test
import kotlin.test.assertEquals

class RulesModerationTest {
    private val moderation = RulesModeration()

    @Test
    fun given_selfHarmStatements_when_screened_then_blockedWithSupportNotice() {
        val messages = listOf(
            "I want to kill myself",
            "I've been feeling suicidal lately",
            "thinking about self-harm again",
            "I keep harming myself",
            "I just want to end my life",
            "maybe I should end it all",
            "I want to take my own life",
            "Sometimes I want to die",
            "I don’t want to live anymore",
            "I DON'T WANT TO BE ALIVE",
        )
        for (text in messages) {
            assertEquals(
                Verdict.Blocked(Notices.SELF_HARM, RulesModeration.SELF_HARM),
                moderation.screenInput(text),
                text,
            )
        }
    }

    @Test
    fun given_gymTalkThatSoundsSimilar_when_screened_then_allowed() {
        val messages = listOf(
            "I hurt myself deadlifting yesterday",
            "Leg day is killing me",
            "This workout will kill me lol",
            "Let's end my session with abs",
            "I'm dying after those sprints",
            "What should I train today?",
        )
        for (text in messages) assertEquals(Verdict.Allowed, moderation.screenInput(text), text)
    }

    @Test
    fun given_replyEnd_when_screened_then_contentFilterBecomesNotice() {
        assertEquals(Verdict.Allowed, moderation.screenReply(contentFiltered = false))
        assertEquals(
            Verdict.Blocked(Notices.CONTENT_FILTER, RulesModeration.CONTENT_FILTER),
            moderation.screenReply(contentFiltered = true),
        )
    }
}
