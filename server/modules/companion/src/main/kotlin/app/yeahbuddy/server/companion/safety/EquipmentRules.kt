// The gear a user can train with (plan M11 Q4 = a). The onboarding place sets the base:
//   full_gym (or not answered) = all 12 catalog values · home_dumbbells = dumbbell, body only, bands, kettlebells ·
//   bodyweight = body only.
// Equipment memories then add ("has:barbell") or remove ("lacks:barbell") items. "other" (racks, pull-up bars, sleds…)
// counts only at a full gym: a "has:other" memory at home doesn't add it. "body only" is always available.
// Pure Kotlin (EquipmentRulesTest).
package app.yeahbuddy.server.companion.safety

import app.yeahbuddy.server.memory.EntityVocabulary
import app.yeahbuddy.server.memory.Safety

/** The catalog equipment values a user can use; [allows] takes an exercise's equipment value. */
data class EquipmentAccess(val gear: Set<String>) {
    fun allows(equipment: String): Boolean = equipment.lowercase() in gear

    companion object {
        val ANY = EquipmentAccess(EntityVocabulary.equipment)
    }
}

object EquipmentRules {
    const val FULL_GYM = "full_gym"
    const val HOME_DUMBBELLS = "home_dumbbells"
    const val BODYWEIGHT = "bodyweight"
    private const val BODY_ONLY = "body only"
    private const val OTHER = "other"

    /** The gear [location] (onboarding location_type) gives before any memory; unknown or null = a full gym. */
    fun base(location: String?): Set<String> = when (location) {
        HOME_DUMBBELLS -> setOf("dumbbell", BODY_ONLY, "bands", "kettlebells")
        BODYWEIGHT -> setOf(BODY_ONLY)
        else -> EntityVocabulary.equipment
    }

    fun access(location: String?, has: Set<String>, lacks: Set<String>): EquipmentAccess {
        val base = base(location)
        val added = if (base == EntityVocabulary.equipment) has else has - OTHER
        return EquipmentAccess(base + added - lacks + BODY_ONLY)
    }

    /** The plan check's view of [safety]; null (no consent) = nothing known. */
    fun planSafety(safety: Safety?): PlanSafety = safety?.let {
        PlanSafety(it.injured, access(it.location, it.has, it.lacks))
    } ?: PlanSafety.NONE
}
