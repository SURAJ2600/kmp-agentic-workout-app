// ContextSource over Postgres (as app_api). Every read is for the token's user id. Health data (profile answers,
// memories, training history) is only read when ContextBuilder has seen a current health_ai consent.
// Data minimisation: the coach gets the training answers from onboarding (goal, experience, schedule, equipment),
// not body stats (height, weight, sex, birth year), which it doesn't need to plan a session.
package app.yeahbuddy.server.companion.context

import app.yeahbuddy.model.companion.MessageRole
import app.yeahbuddy.model.companion.MessageStatus
import app.yeahbuddy.server.companion.ChatMessages
import app.yeahbuddy.server.companion.Companions
import app.yeahbuddy.server.companion.PersonaPresets
import app.yeahbuddy.server.companion.tools.HistoryReader
import app.yeahbuddy.server.companion.tools.HistoryRequest
import app.yeahbuddy.server.core.db.readCommitted
import app.yeahbuddy.server.identity.HealthAiConsent
import app.yeahbuddy.server.identity.UserProfiles
import app.yeahbuddy.server.identity.Users
import app.yeahbuddy.server.memory.MemoryRetriever
import app.yeahbuddy.server.memory.MemoryStore
import app.yeahbuddy.server.memory.PromptMemories
import org.jetbrains.exposed.v1.core.JoinType
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.core.less
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.selectAll
import java.time.ZoneId
import java.util.UUID

class DbContextSource(
    private val db: Database,
    private val consent: HealthAiConsent,
    private val history: HistoryReader,
    memoryStore: MemoryStore,
) : ContextSource {
    private val retriever = MemoryRetriever(memoryStore)

    override suspend fun user(uid: String): CoachUser = db.readCommitted {
        val row = Users.join(Companions, JoinType.INNER, Users.id, Companions.userId)
            .join(PersonaPresets, JoinType.INNER, Companions.personaPresetId, PersonaPresets.id)
            .selectAll()
            .where { Users.id eq uid }
            .single()
        CoachUser(
            timezone = row[Users.timezone],
            units = row[Users.units],
            identity = CoachIdentity(
                name = row[Companions.name],
                personaPrompt = row[PersonaPresets.systemPrompt],
                personaVersion = row[PersonaPresets.version],
            ),
        )
    }

    override suspend fun healthConsentCurrent(uid: String): Boolean = consent.isCurrent(uid)

    override suspend fun profileFacts(uid: String): List<String> = db.readCommitted {
        val p = UserProfiles.selectAll().where { UserProfiles.userId eq uid }.singleOrNull()
            ?: return@readCommitted emptyList()
        listOfNotNull(
            p[UserProfiles.goal]?.let { "Goal: ${it.replace('_', ' ')}" },
            p[UserProfiles.experience]?.let { "Training experience: ${EXPERIENCE[it] ?: it}" },
            p[UserProfiles.daysPerWeek]?.let { "Trains $it days a week" },
            p[UserProfiles.sessionMinutes]?.let { "Sessions of about $it minutes" },
            p[UserProfiles.locationType]?.let { "Equipment: ${it.replace('_', ' ')}" },
        )
    }

    /** Through MemoryStore: consent-checked in its own transaction, expired and archived facts left out. */
    override suspend fun memories(uid: String, userText: String): PromptMemories? = retriever.forPrompt(uid, userText)

    override suspend fun recentTraining(uid: String, zone: ZoneId, units: String): String? =
        history.read(uid, HistoryRequest(), zone, units).takeIf { it.sessions.isNotEmpty() }?.let(HistoryReader::encode)

    /**
     * Only COMPLETE turns: a blocked user message (e.g. self-harm) and its notice reply are never sent to the model
     * again, and failed turns carry no finished answer.
     */
    override suspend fun history(uid: String, before: UUID, limit: Int): List<HistoryMessage> = db.readCommitted {
        val current = ChatMessages.selectAll().where { (ChatMessages.id eq before) and (ChatMessages.userId eq uid) }
            .singleOrNull()?.get(ChatMessages.createdAt)
        if (current == null || limit <= 0) return@readCommitted emptyList()
        ChatMessages.selectAll()
            .where {
                (ChatMessages.userId eq uid) and (ChatMessages.createdAt less current) and
                    (ChatMessages.role inList listOf(MessageRole.USER, MessageRole.ASSISTANT)) and
                    (ChatMessages.status eq MessageStatus.COMPLETE)
            }
            .orderBy(ChatMessages.createdAt to SortOrder.DESC, ChatMessages.id to SortOrder.DESC)
            .limit(limit)
            .map { HistoryMessage(it[ChatMessages.role] == MessageRole.USER, it[ChatMessages.content]) }
            .filter { it.text.isNotBlank() }
    }

    private companion object {
        val EXPERIENCE = mapOf(
            "new" to "new to lifting",
            "under_1y" to "under 1 year",
            "1_3y" to "1 to 3 years",
            "over_3y" to "over 3 years",
        )
    }
}
