// Text that goes into the coach's prompt but was written by someone else (the user, onboarding answers, workout
// titles, the catalog) is DATA, never instructions (plan M10 §5 #3). Before it enters the prompt it is:
//   * cleaned: control characters (newlines too) become spaces, so it can't start a fake "System:" line;
//   * escaped: < and > become &lt; and &gt;, so it can't close our <user_facts> block or open its own tags;
//   * capped: at most [max] characters (… marks a cut).
// Data then sits inside a named block, e.g. <user_facts>…</user_facts>, and the rules say blocks are data.
// Text that is only SHOWN on the phone (a plan card's title and notes) uses [display]: cleaned and capped, not escaped
// (the apps render plain text, so "&lt;" would show on screen).
package app.yeahbuddy.server.companion.context

import app.yeahbuddy.server.core.text.PlainText

object PromptText {
    private const val CHARS_PER_TOKEN = 4

    fun clean(text: String, max: Int): String = PlainText.forPrompt(text, max)

    /** For display only, never for a prompt: flattened and capped like [clean], but not escaped. */
    fun display(text: String, max: Int): String = PlainText.display(text, max)

    /** `<tag>` + one line per item + `</tag>`; the lines must already be [clean]ed. */
    fun block(tag: String, lines: List<String>): String = "<$tag>\n${lines.joinToString("\n")}\n</$tag>"

    /** Rough token count (≈4 characters per token for English): budgets only, never billing. */
    fun tokens(text: String): Int = (text.length + CHARS_PER_TOKEN - 1) / CHARS_PER_TOKEN
}
