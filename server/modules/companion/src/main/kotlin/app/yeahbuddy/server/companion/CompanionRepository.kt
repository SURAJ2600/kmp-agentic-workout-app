// SQL for the companion itself and its persona presets (V012, V015 coach styles). Runs as app_api; every query is
// for one user id that comes from the verified token. Short READ COMMITTED transactions on the IO pool.
package app.yeahbuddy.server.companion

import app.yeahbuddy.model.account.CompanionDto
import app.yeahbuddy.model.companion.PersonaPresetDto
import app.yeahbuddy.server.core.db.readCommitted
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.upsert
import java.time.Clock
import java.time.OffsetDateTime
import java.time.ZoneOffset

class CompanionRepository(private val db: Database, private val clock: Clock = Clock.systemUTC()) {

    /** Active presets, in list order (`position`). */
    suspend fun personas(): List<PersonaPresetDto> = db.readCommitted {
        PersonaPresets.selectAll()
            .where { PersonaPresets.active eq true }
            .orderBy(PersonaPresets.position to SortOrder.ASC)
            .map { it.toPersonaDto() }
    }

    suspend fun find(uid: String): CompanionDto? = db.readCommitted {
        Companions.selectAll().where { Companions.userId eq uid }.singleOrNull()?.toCompanionDto()
    }

    /** Creates or replaces [uid]'s companion. Null when the persona is unknown or inactive (nothing is written). */
    suspend fun save(uid: String, companion: ValidCompanion): CompanionDto? = db.readCommitted {
        val personaActive = PersonaPresets.selectAll()
            .where { (PersonaPresets.id eq companion.personaPresetId) and (PersonaPresets.active eq true) }
            .any()
        if (!personaActive) return@readCommitted null
        val now = OffsetDateTime.now(clock).withOffsetSameInstant(ZoneOffset.UTC)
        Companions.upsert(onUpdateExclude = listOf(Companions.createdAt)) {
            it[userId] = uid
            it[name] = companion.name
            it[emoji] = companion.emoji
            it[personaPresetId] = companion.personaPresetId
            it[createdAt] = now
            it[updatedAt] = now
        }
        CompanionDto(companion.name, companion.emoji, companion.personaPresetId.toString())
    }

    private fun ResultRow.toPersonaDto(): PersonaPresetDto {
        val sampleLine = this[PersonaPresets.sampleLine]
        return PersonaPresetDto(
            id = this[PersonaPresets.id].toString(),
            key = this[PersonaPresets.key],
            name = this[PersonaPresets.name],
            description = this[PersonaPresets.description],
            sampleLine = sampleLine,
            sampleLines = List(LEGACY_SAMPLE_LINES) { sampleLine },
        )
    }

    private fun ResultRow.toCompanionDto() = CompanionDto(
        name = this[Companions.name],
        emoji = this[Companions.emoji],
        personaPresetId = this[Companions.personaPresetId].toString(),
    )

    private companion object {
        /** M10 builds read exactly 3 sample lines (one per tone); they get the style's line three times. */
        const val LEGACY_SAMPLE_LINES = 3
    }
}

/** The chat limits (companion.settings, one row; the admin edits them in S10). */
data class CompanionSettings(val messagesPerMinute: Int = 10, val maxModelCalls: Int = 4, val historyMessages: Int = 20)

class CompanionSettingsRepo(private val db: Database) {
    suspend fun current(): CompanionSettings = db.readCommitted { read() }

    companion object {
        /** Inside the caller's transaction (the message claim reads the limit under its lock). */
        fun read(): CompanionSettings = CompanionSettingsTable.selectAll().singleOrNull()?.let {
            CompanionSettings(
                it[CompanionSettingsTable.messagesPerMinute],
                it[CompanionSettingsTable.maxModelCalls],
                it[CompanionSettingsTable.historyMessages],
            )
        } ?: CompanionSettings()
    }
}
