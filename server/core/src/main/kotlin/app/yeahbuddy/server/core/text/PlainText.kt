// Text written by people (chat, memories, notes) made safe to store or show as ONE line: every run of whitespace or
// control characters (new lines, tabs, U+2028/2029) becomes a single space, the ends are trimmed, and it is capped
// with "…" marking the cut. Only [forPrompt] escapes (< and >), for text that goes into an AI prompt (companion
// PromptText.clean, the memory module's prompt lines); the apps show plain text, never escaped.
package app.yeahbuddy.server.core.text

import java.security.MessageDigest
import java.util.HexFormat

object PlainText {
    private val BREAKS = Regex("[\\s\\p{Cntrl}\\u2028\\u2029]+")
    private const val ELLIPSIS = "…"

    /** One line: whitespace and control runs as one space, trimmed. */
    fun flat(text: String): String = text.replace(BREAKS, " ").trim()

    /** At most [max] characters; a longer text is cut and ends with "…". */
    fun cap(text: String, max: Int): String =
        if (text.length <= max) text else text.take(max - ELLIPSIS.length).trimEnd() + ELLIPSIS

    /** [flat], then [cap]. */
    fun display(text: String, max: Int): String = cap(flat(text), max)

    /** For a prompt only: [flat], < and > escaped (so it can't close or open a data block), then [cap]. */
    fun forPrompt(text: String, max: Int): String = cap(flat(text).replace("<", "&lt;").replace(">", "&gt;"), max)
}

/** SHA-256 of [text] (UTF-8) as 64 lower-case hex characters. */
fun sha256Hex(text: String): String =
    HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8)))
