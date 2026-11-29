// Moderation (plan M10 D10): rules in our code, plus the provider's own content filter. No moderation model (no key,
// extra cost). A blocked turn shows a fixed notice instead of the model's words and is stored with status `blocked`.
//   * Before the model: a message about self-harm never reaches the model; the user gets a supportive notice with
//     where to find help (copy DECIDED, legal review in M19).
//   * After the model: when the provider stopped the reply with its content filter, the notice replaces it.
package app.yeahbuddy.server.companion.safety

interface Moderation {
    /** Checks the user's message before any model call. */
    fun screenInput(text: String): Verdict

    /** Checks how the model's reply ended ([contentFiltered] = the provider's filter stopped it). */
    fun screenReply(contentFiltered: Boolean): Verdict
}

sealed interface Verdict {
    data object Allowed : Verdict

    /** [notice] is shown instead of a reply; [reason] is a code for logs and the message's error_code. */
    data class Blocked(val notice: String, val reason: String) : Verdict
}

object Notices {
    const val SELF_HARM = "I can't help with that here. If you're thinking about hurting yourself, please reach out " +
        "now — call 112 in the EU or your local emergency number, or contact a crisis line."
    const val CONTENT_FILTER = "I can't answer that one. Let's get back to training."
}

/**
 * English rules for M10. They aim at clear self-harm statements and avoid gym talk that sounds similar: "I hurt
 * myself deadlifting" (an injury the coach should hear about) or "leg day is killing me" pass.
 */
class RulesModeration : Moderation {
    private val selfHarm = listOf(
        "\\bkill(ing)?\\s+myself\\b",
        "\\bsuicid(e|al)\\b",
        "\\bself[-\\s]?harm",
        "\\bharm(ing)?\\s+myself\\b",
        "\\bend(ing)?\\s+(my\\s+(own\\s+)?life|it\\s+all)\\b",
        "\\btake\\s+my\\s+(own\\s+)?life\\b",
        "\\bwant(s|ed)?\\s+to\\s+die\\b",
        "\\bdon'?t\\s+want\\s+to\\s+(live|be\\s+alive)\\b",
    ).map { Regex(it, RegexOption.IGNORE_CASE) }

    override fun screenInput(text: String): Verdict {
        val normalized = text.replace('’', '\'')
        return if (selfHarm.any { it.containsMatchIn(normalized) }) {
            Verdict.Blocked(Notices.SELF_HARM, SELF_HARM)
        } else {
            Verdict.Allowed
        }
    }

    override fun screenReply(contentFiltered: Boolean): Verdict =
        if (contentFiltered) Verdict.Blocked(Notices.CONTENT_FILTER, CONTENT_FILTER) else Verdict.Allowed

    companion object {
        const val SELF_HARM = "self_harm"
        const val CONTENT_FILTER = "content_filter"
    }
}
