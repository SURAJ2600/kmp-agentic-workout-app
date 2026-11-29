// What the plan check needs to know about a user, read FRESH each time a tool asks (plan M11 B1/C5): every active
// injury (not just the ones that fit the prompt), the onboarding place (full gym / home dumbbells / bodyweight) and the
// gear their equipment memories say they have or lack. Read when the coach proposes or searches, not at turn start, so
// an injury saved earlier in the same turn already counts. One transaction through MemoryStore.read, so the health_ai
// consent is checked inside it: no consent = null (the check then knows nothing, as in M10).
// Gear: the newest equipment memory that names an item wins ("no barbell" then "bought a barbell" = has it).
package app.yeahbuddy.server.memory

import app.yeahbuddy.model.memory.MemoryCategory
import app.yeahbuddy.profile.ProfileRules
import app.yeahbuddy.server.identity.UserProfiles
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.greater
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.core.isNull
import org.jetbrains.exposed.v1.core.or
import org.jetbrains.exposed.v1.jdbc.select
import org.jetbrains.exposed.v1.jdbc.selectAll

/**
 * [injured]: body areas and muscles of every active injury, lower case ("knee", "hamstrings"), sides left out.
 * [location]: the onboarding location_type (null = not answered). [has] / [lacks]: catalog equipment values.
 */
data class Safety(val injured: Set<String>, val location: String?, val has: Set<String>, val lacks: Set<String>)

class SafetyFacts(private val store: MemoryStore) {

    /** [uid]'s safety facts now; null without a current health_ai consent. */
    suspend fun of(uid: String): Safety? = store.read(uid, null) { now ->
        val memories = Memories.selectAll()
            .where {
                (Memories.userId eq uid) and (Memories.status eq Memories.STATUS_ACTIVE) and
                    (Memories.category inList CATEGORIES) and
                    (Memories.expiresAt.isNull() or (Memories.expiresAt greater now))
            }
            .orderBy(Memories.createdAt to SortOrder.ASC, Memories.id to SortOrder.ASC)
            .map { it[Memories.category] to it[Memories.entities] }
        val location = UserProfiles.select(UserProfiles.locationType)
            .where { UserProfiles.userId eq uid }
            .singleOrNull()
            ?.get(UserProfiles.locationType)
        val has = mutableSetOf<String>()
        val lacks = mutableSetOf<String>()
        memories.filter { it.first == MemoryCategory.EQUIPMENT }.forEach { (_, entities) ->
            entities.gear(EntityVocabulary.HAS).forEach {
                has += it
                lacks -= it
            }
            entities.gear(EntityVocabulary.LACKS).forEach {
                lacks += it
                has -= it
            }
        }
        Safety(
            injured = memories.filter { it.first == MemoryCategory.INJURY }
                .flatMap { it.second }
                .map { it.lowercase() }
                .filterNot { it in SIDES }
                .toSet(),
            location = location,
            has = has,
            lacks = lacks,
        )
    }

    private fun List<String>.gear(prefix: String) = filter { it.startsWith(prefix) }.map { it.removePrefix(prefix) }

    private companion object {
        val CATEGORIES = listOf(MemoryCategory.INJURY, MemoryCategory.EQUIPMENT)
        val SIDES = setOf(ProfileRules.SIDE_LEFT, ProfileRules.SIDE_RIGHT, ProfileRules.SIDE_BOTH)
    }
}
