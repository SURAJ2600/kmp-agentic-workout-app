// A memory's identity without its text. The fingerprint dedupes saves (a retried turn finds its own memory) and is
// what a "deleted by user" marker keeps instead of the text (plan M11 §3b): sha256 of "<uid>:<normalised text>", so
// the same words from two users never match, and the marker alone doesn't reveal the words. The topic
// ("injury:knee,left") catches the same fact said in other words.
// V014 backfills old rows with the same formula in SQL; MemoryMigrationIT proves the two agree.
package app.yeahbuddy.server.memory

import app.yeahbuddy.server.core.text.sha256Hex
import java.util.Locale

object Fingerprint {
    private val NOT_WORD = Regex("[^\\p{IsAlphabetic}\\p{IsDigit}]+")

    /** Lower-cased, every run of characters that aren't letters or digits as one space, trimmed. */
    fun normalise(text: String): String = text.lowercase(Locale.ROOT).replace(NOT_WORD, " ").trim()

    /** 64 lower-case hex characters. */
    fun of(uid: String, text: String): String = sha256Hex("$uid:${normalise(text)}")

    /** "category:entity,entity" with the entities sorted, e.g. "injury:knee,left"; no entities = "category:". */
    fun topic(category: String, entities: List<String>): String = "$category:${entities.sorted().joinToString(",")}"
}
