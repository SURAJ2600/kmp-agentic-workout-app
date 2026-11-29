// Identity's HealthDataHooks, implemented by the memory module. Both run inside identity's transaction, after its
// profile lock and (for injuries) its consent check.
//   * erase — health_ai withdrawn (Q1): every memory (whatever its category: free text can't be sorted into health and
//     not), its history (memory_events, removed by the ON DELETE CASCADE), the "deleted" markers (Q22), and the
//     nightly mark moves to now so the job can't rebuild memories from older chat.
//   * replaceOnboardingInjuries — PATCH /v1/me/profile `injuries` (M04 behaviour, moved here in M11): the list
//     replaces the user's active onboarding injuries (`[]` clears them); injuries saved from chat are left alone. Each
//     new row gets a `created` event with actor `onboarding`.
package app.yeahbuddy.server.memory

import app.yeahbuddy.model.account.InjuryDto
import app.yeahbuddy.model.memory.MemoryCategory
import app.yeahbuddy.model.memory.MemorySource
import app.yeahbuddy.profile.ProfileRules
import app.yeahbuddy.server.identity.HealthDataHooks
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.JdbcTransaction
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import java.time.OffsetDateTime

object MemoryHealthData : HealthDataHooks {
    override fun erase(tx: JdbcTransaction, uid: String, now: OffsetDateTime) {
        Memories.deleteWhere { Memories.userId eq uid }
        Forgotten.deleteWhere { Forgotten.userId eq uid }
        MemoryRows.moveMark(uid, now)
    }

    override fun replaceOnboardingInjuries(
        tx: JdbcTransaction,
        uid: String,
        injuries: List<InjuryDto>,
        now: OffsetDateTime,
    ) {
        Memories.deleteWhere {
            (Memories.userId eq uid) and (Memories.category eq MemoryCategory.INJURY) and
                (Memories.memorySource eq MemorySource.ONBOARDING) and (Memories.status eq Memories.STATUS_ACTIVE)
        }
        val rows = injuries.map { injury ->
            MemoryRecord(
                id = MemoryRows.newId(),
                category = MemoryCategory.INJURY,
                text = MemoryRules.cleanText(injury.note.orEmpty()) ?: label(injury),
                entities = listOfNotNull(injury.bodyArea, injury.side),
                severity = null,
                source = MemorySource.ONBOARDING,
                sourceMessageId = null,
                status = Memories.STATUS_ACTIVE,
                expiresAt = null,
                revision = 1,
                userEditedAt = null,
                createdAt = now,
                updatedAt = now,
            )
        }
        MemoryRows.insert(uid, rows)
        MemoryRows.events(uid, rows.map { MemoryRows.NewEvent(it.id, MemoryAction.CREATED, Actor.ONBOARDING) }, now)
    }

    /** Memory text for an injury without a note, e.g. "Left knee", "Lower back", "Knee (both sides)". */
    private fun label(injury: InjuryDto): String {
        val area = injury.bodyArea.replace('_', ' ')
        val capitalised = area.replaceFirstChar(Char::uppercaseChar)
        return when (val side = injury.side) {
            null -> capitalised
            ProfileRules.SIDE_BOTH -> "$capitalised (both sides)"
            else -> "${side.replaceFirstChar(Char::uppercaseChar)} $area"
        }
    }
}
