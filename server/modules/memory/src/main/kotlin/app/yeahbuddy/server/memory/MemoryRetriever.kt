// Which memories go into the coach's prompt for one turn (plan M11 §2, "4 categories always + entity matches + budget
// + untrusted"). Order: injury > equipment > goal > preference (newest first within each), then the other memories
// (diet, schedule, other) only when they share an entity with what the user just wrote ("what should I eat" ->
// topic:nutrition -> the diet memory). Lines are added in that order until PROMPT_TOKENS runs out. Expired and
// archived memories never get in (MemoryStore.active leaves them out; [select] checks again).
// Each line gets a ref ("[m1]", "[m2]", …) the coach tools use to change that memory in this turn only.
// Memory text is DATA written by the user: it is flattened, < > escaped and capped (PlainText.forPrompt, the same as
// the companion's PromptText.clean) so it can't close the <user_facts> block or fake a "System:" line.
package app.yeahbuddy.server.memory

import app.yeahbuddy.model.memory.MemoryCategory
import app.yeahbuddy.model.memory.MemoryLimits
import app.yeahbuddy.server.core.text.PlainText
import java.time.Clock
import java.time.OffsetDateTime
import java.util.UUID

/** The memories of one prompt. */
data class PromptMemories(
    /** "[m1] injury (knee, left): Left knee injured", prompt-escaped, in priority order, within the budget. */
    val lines: List<String>,
    /** refs[i] is the memory behind "m(i+1)". */
    val refs: List<UUID>,
)

class MemoryRetriever(private val store: MemoryStore, private val clock: Clock = Clock.systemUTC()) {

    /** [uid]'s memories for a turn that starts with [userText]; null without a current health_ai consent. */
    suspend fun forPrompt(uid: String, userText: String): PromptMemories? = when (val read = store.active(uid)) {
        is MemoryRead.Ok -> select(read.memories, userText, OffsetDateTime.now(clock))
        MemoryRead.ConsentRequired -> null
    }

    companion object {
        /** ≈ characters / 4 (the same rough count as the companion's PromptText.tokens). */
        const val PROMPT_TOKENS = 450
        private const val CHARS_PER_TOKEN = 4
        private const val LABEL_CHARS = 80

        /** Always in the prompt (budget allowing), in this order. */
        val ALWAYS = listOf(
            MemoryCategory.INJURY,
            MemoryCategory.EQUIPMENT,
            MemoryCategory.GOAL,
            MemoryCategory.PREFERENCE,
        )

        /** Pure: picks, orders, formats and budgets [memories] (any order) for [userText] at [now]. */
        fun select(memories: List<MemoryRecord>, userText: String, now: OffsetDateTime): PromptMemories {
            val live = memories
                .filter { it.status == Memories.STATUS_ACTIVE && it.expiresAt?.isAfter(now) != false }
                .sortedByDescending { it.createdAt }
            val asked = EntityVocabulary.fromText(userText).toSet()
            val chosen = live.filter { it.category in ALWAYS }.sortedBy { ALWAYS.indexOf(it.category) } +
                live.filter { it.category !in ALWAYS && it.entities.any(asked::contains) }

            var budget = PROMPT_TOKENS
            val kept = chosen.withIndex()
                .map { (i, memory) -> memory to line(i + 1, memory) }
                .takeWhile { (_, line) ->
                    budget -= tokens(line)
                    budget >= 0
                }
            return PromptMemories(
                lines = kept.map { it.second },
                refs = kept.map { it.first.id },
            )
        }

        private fun line(ref: Int, memory: MemoryRecord): String {
            val about = memory.entities.takeIf { it.isNotEmpty() }
                ?.joinToString(", ", " (", ")") { it.replace('_', ' ') }
                .orEmpty()
            return "[m$ref] " + PlainText.forPrompt(memory.category + about, LABEL_CHARS) + ": " +
                PlainText.forPrompt(memory.text, MemoryLimits.TEXT_MAX)
        }

        private fun tokens(text: String) = (text.length + CHARS_PER_TOKEN - 1) / CHARS_PER_TOKEN
    }
}
