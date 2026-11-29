// What the /v1/companion* routes need. Built after the database connects, hence companionRoutes() takes it lazily.
// Turns run in [scope] (the application's, not a request's) and are cancelled by close() when the server stops.
package app.yeahbuddy.server.companion

import app.yeahbuddy.server.ai.AiGateway
import app.yeahbuddy.server.companion.agent.LoopCoachAgent
import app.yeahbuddy.server.companion.context.ContextBuilder
import app.yeahbuddy.server.companion.context.DbContextSource
import app.yeahbuddy.server.companion.safety.RulesModeration
import app.yeahbuddy.server.companion.tools.CoachToolset
import app.yeahbuddy.server.companion.tools.ExerciseSearch
import app.yeahbuddy.server.companion.tools.HistoryReader
import app.yeahbuddy.server.companion.turn.ChatRepository
import app.yeahbuddy.server.companion.turn.CoachPipeline
import app.yeahbuddy.server.companion.turn.MessageClaim
import app.yeahbuddy.server.companion.turn.TurnRegistry
import app.yeahbuddy.server.companion.turn.TurnRunner
import app.yeahbuddy.server.core.db.readCommitted
import app.yeahbuddy.server.identity.HealthAiConsent
import app.yeahbuddy.server.identity.requireActiveAccount
import app.yeahbuddy.server.memory.MemoryStore
import io.ktor.server.config.ApplicationConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.jetbrains.exposed.v1.jdbc.Database
import java.time.Duration

class CompanionApi(private val db: Database, gateway: AiGateway, val config: CompanionConfig = CompanionConfig()) :
    AutoCloseable {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val history = HistoryReader(db)
    private val search = ExerciseSearch(db)

    private val consent = HealthAiConsent(db)
    val companions = CompanionRepository(db)
    val settings = CompanionSettingsRepo(db)
    val chat = ChatRepository(db)
    val cards = CardRepository(db)

    /** Saving an injury or gear memory withdraws the plan cards proposed before it, in the same transaction (Q23). */
    private val memories = MemoryStore(db, onSafetyFact = cards::dismissProposed)
    val memoryCards = MemoryCards(memories)
    val claims = MessageClaim(db, config.staleStreaming)
    val registry = TurnRegistry()
    val turns = TurnRunner(
        scope = scope,
        chat = chat,
        pipeline = CoachPipeline(
            context = ContextBuilder(DbContextSource(db, consent, history, memories)),
            tools = CoachToolset(search, history, cards, memories),
            agent = LoopCoachAgent(gateway),
            moderation = RulesModeration(),
        ),
        registry = registry,
        deadlineMs = config.turnDeadlineMs,
    )

    val reset = CompanionReset(db, turns, memories)

    /**
     * 401 `account_deleting` (403 when blocked) unless [uid]'s account is active: ID tokens live on for up to an hour
     * after a deletion. With [withConsent], then 403 `consent_required` unless the health_ai consent is current. One
     * transaction either way.
     */
    suspend fun requireActive(uid: String, withConsent: Boolean) = db.readCommitted {
        requireActiveAccount(this, uid)
        if (withConsent && !HealthAiConsent.isCurrent(this, uid)) throw HealthAiConsent.consentRequired()
    }

    /**
     * Cancels the running turns and WAITS (up to [SHUTDOWN_WAIT_MS]) for their `finally` blocks: each settles its
     * reserved spend and marks its message failed. Call it before the AI gateway and the database close, or money
     * stays reserved and rows stay `streaming` until they go stale.
     */
    override fun close() {
        runBlocking { withTimeoutOrNull(SHUTDOWN_WAIT_MS) { scope.coroutineContext.job.cancelAndJoin() } }
    }

    private companion object {
        const val SHUTDOWN_WAIT_MS = 10_000L
    }
}

/**
 * `companion { turnDeadlineMs, staleStreamingMs, heartbeatMs }` in application.conf. A turn ends within the deadline
 * (150 s); a `streaming` row older than staleStreamingMs (180 s) belongs to a dead instance; pings every 15 s.
 */
data class CompanionConfig(
    val turnDeadlineMs: Long = 150_000,
    val staleStreamingMs: Long = 180_000,
    val heartbeatMs: Long = 15_000,
) {
    init {
        require(turnDeadlineMs in 1..<staleStreamingMs) { "turnDeadlineMs must be below staleStreamingMs" }
        require(heartbeatMs > 0)
    }

    val staleStreaming: Duration get() = Duration.ofMillis(staleStreamingMs)

    companion object {
        fun from(config: ApplicationConfig): CompanionConfig {
            val defaults = CompanionConfig()
            fun long(key: String, default: Long) =
                config.propertyOrNull("companion.$key")?.getString()?.toLongOrNull() ?: default
            return CompanionConfig(
                turnDeadlineMs = long("turnDeadlineMs", defaults.turnDeadlineMs),
                staleStreamingMs = long("staleStreamingMs", defaults.staleStreamingMs),
                heartbeatMs = long("heartbeatMs", defaults.heartbeatMs),
            )
        }
    }
}
