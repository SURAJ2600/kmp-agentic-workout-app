// Builds what the model sees for one turn (plan M10 D9 budgets, §5 #3–#4):
//   System: rules + coach identity + date/units, then <user_facts> and <recent_training> data blocks
//   then the newest chat messages that fit the history budget (oldest of them first), then the new user message.
// GDPR (CLAUDE.md, HealthAiConsent): profile facts, memories (injuries) and training history are read ONLY when the
// user's health_ai consent is current, checked here on every turn, before anything is read. The routes check too;
// this second check covers a withdrawal that lands while a turn is starting: the turn then ends with
// consent_required (as the route would answer) instead of running without the user's facts.
// Memories (M11): MemoryRetriever picks them for this message (injury > equipment > goal > preference, then entity
// matches, within its token budget) as ready, escaped lines with refs ("[m3] injury (knee): …") for the memory tools.
package app.yeahbuddy.server.companion.context

import app.yeahbuddy.server.ai.AiMessage
import app.yeahbuddy.server.memory.PromptMemories
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

class ContextBuilder(private val source: ContextSource, private val clock: Clock = Clock.systemUTC()) {

    suspend fun build(uid: String, messageId: UUID, userText: String, historyLimit: Int): CoachContext {
        val user = source.user(uid)
        val zone = runCatching { ZoneId.of(user.timezone) }.getOrDefault(ZoneId.of("UTC"))
        if (!source.healthConsentCurrent(uid)) throw ConsentRequired()
        val facts = factsOf(uid, userText, zone, user.units)
        // The system block is the same on every turn of the day (rules, persona, facts), so it is the prompt-cache
        // prefix: Anthropic/Google models then bill repeat reads at a discount (only above their ~1,024-token minimum).
        val system = AiMessage.System(
            listOfNotNull(
                CoachPrompt.system(user.identity, LocalDate.now(clock.withZone(zone)), user.units),
                facts.factsBlock,
                facts.trainingBlock,
            ).joinToString("\n\n"),
            cache = true,
        )
        val history = fitHistory(source.history(uid, before = messageId, limit = historyLimit))
        return CoachContext(
            messages = listOf(system) + history + AiMessage.User(userText),
            zone = zone,
            units = user.units,
            memoryRefs = facts.memories.refs,
            personaVersion = user.identity.personaVersion,
            consented = true,
        )
    }

    private suspend fun factsOf(uid: String, userText: String, zone: ZoneId, units: String): UserFacts {
        // Consent withdrawn since the check above: end the turn rather than answer without the user's facts.
        val memories = source.memories(uid, userText) ?: throw ConsentRequired()
        val lines = source.profileFacts(uid).map { PromptText.clean(it, PROFILE_CHARS) } + memories.lines
        val training = source.recentTraining(uid, zone, units)?.let { PromptText.clean(it, TRAINING_CHARS) }
        return UserFacts(
            factsBlock = lines.takeIf { it.isNotEmpty() }
                ?.let { capLines(it, FACTS_CHARS) }
                ?.let { PromptText.block(CoachPrompt.FACTS_TAG, it.map { line -> "- $line" }) },
            trainingBlock = training?.let { PromptText.block(CoachPrompt.TRAINING_TAG, listOf(it)) },
            memories = memories,
        )
    }

    /** Newest first until the token budget or the count runs out, then back in time order. */
    private fun fitHistory(newestFirst: List<HistoryMessage>): List<AiMessage> {
        var budget = HISTORY_TOKENS
        val kept = newestFirst.takeWhile { message ->
            budget -= PromptText.tokens(message.text)
            budget >= 0
        }
        return kept.asReversed().map {
            if (it.fromUser) AiMessage.User(it.text) else AiMessage.Assistant(it.text)
        }
    }

    private fun capLines(lines: List<String>, maxChars: Int): List<String> {
        var left = maxChars
        return lines.takeWhile { line ->
            left -= line.length
            left >= 0
        }
    }

    companion object {
        private const val PROFILE_CHARS = 200
        const val FACTS_CHARS = 2_400 // ≈600 tokens
        const val TRAINING_CHARS = 1_600 // ≈400 tokens
        const val HISTORY_TOKENS = 2_500
    }

    private data class UserFacts(val factsBlock: String?, val trainingBlock: String?, val memories: PromptMemories)
}

/** The user's health_ai consent isn't current when the turn starts: nothing was read; the turn ends. */
class ConsentRequired : Exception("consent_required")

/** The prompt for one turn, plus what the tools need to know about the user. */
data class CoachContext(
    val messages: List<AiMessage>,
    val zone: ZoneId,
    val units: String,
    /** The memories behind the prompt's refs: memoryRefs[i] is "m(i+1)". */
    val memoryRefs: List<UUID>,
    val personaVersion: Int,
    /** The health_ai consent was current when the turn started (the tools re-check it before reading health data). */
    val consented: Boolean,
)

/** Where the builder reads from (the database in production: DbContextSource). */
interface ContextSource {
    suspend fun user(uid: String): CoachUser

    suspend fun healthConsentCurrent(uid: String): Boolean

    /** Health data: called only after [healthConsentCurrent] said yes. Short lines, e.g. "Goal: build muscle". */
    suspend fun profileFacts(uid: String): List<String>

    /** Health data: the memories for a turn that starts with [userText]; null = the consent isn't current. */
    suspend fun memories(uid: String, userText: String): PromptMemories?

    /** A compact summary of the last 7 days of training, or null when there was none. */
    suspend fun recentTraining(uid: String, zone: ZoneId, units: String): String?

    /** Finished chat messages before [before], newest first, at most [limit]. */
    suspend fun history(uid: String, before: UUID, limit: Int): List<HistoryMessage>
}

data class CoachUser(val timezone: String, val units: String, val identity: CoachIdentity)

data class HistoryMessage(val fromUser: Boolean, val text: String)
