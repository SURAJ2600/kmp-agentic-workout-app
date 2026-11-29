// The gear a user can use (plan M11 Q4 = a): the onboarding place sets the base, equipment memories add or remove,
// "other" counts only at a full gym, and body only is always there.
package app.yeahbuddy.server.companion

import app.yeahbuddy.server.companion.safety.EquipmentAccess
import app.yeahbuddy.server.companion.safety.EquipmentRules
import app.yeahbuddy.server.companion.safety.PlanSafety
import app.yeahbuddy.server.memory.EntityVocabulary
import app.yeahbuddy.server.memory.Safety
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class EquipmentRulesTest {
    private fun gear(location: String?, has: Set<String> = emptySet(), lacks: Set<String> = emptySet()) =
        EquipmentRules.access(location, has, lacks).gear

    @Test
    fun given_eachPlace_when_noMemories_then_baseGear() {
        assertEquals(EntityVocabulary.equipment, gear(EquipmentRules.FULL_GYM))
        assertEquals(EntityVocabulary.equipment, gear(null)) // not answered: nothing is ruled out
        assertEquals(setOf("dumbbell", "body only", "bands", "kettlebells"), gear(EquipmentRules.HOME_DUMBBELLS))
        assertEquals(setOf("body only"), gear(EquipmentRules.BODYWEIGHT))
    }

    @Test
    fun given_equipmentMemories_when_applied_then_hasAdds_lacksRemoves_bodyOnlyStays() {
        assertEquals(setOf("body only", "barbell"), gear(EquipmentRules.BODYWEIGHT, has = setOf("barbell")))
        assertEquals(
            setOf("body only", "bands", "kettlebells"),
            gear(EquipmentRules.HOME_DUMBBELLS, lacks = setOf("dumbbell", "body only")),
        )
        assertFalse(EquipmentRules.access(EquipmentRules.FULL_GYM, emptySet(), setOf("barbell")).allows("Barbell"))
        assertTrue(EquipmentRules.access(EquipmentRules.BODYWEIGHT, setOf("barbell"), emptySet()).allows("Barbell"))
    }

    @Test
    fun given_otherGear_when_notAtAFullGym_then_itDoesNotCount() {
        assertFalse("other" in gear(EquipmentRules.HOME_DUMBBELLS, has = setOf("other")))
        assertFalse("other" in gear(EquipmentRules.BODYWEIGHT, has = setOf("other")))
        assertTrue("other" in gear(EquipmentRules.FULL_GYM))
        assertFalse("other" in gear(EquipmentRules.FULL_GYM, lacks = setOf("other")))
    }

    @Test
    fun given_safetyFacts_when_turnedIntoPlanSafety_then_injuriesAndGear_orNothingWithoutConsent() {
        val safety = EquipmentRules.planSafety(Safety(setOf("knee"), EquipmentRules.BODYWEIGHT, emptySet(), emptySet()))

        assertEquals(PlanSafety(setOf("knee"), EquipmentAccess(setOf("body only"))), safety)
        assertEquals(PlanSafety.NONE, EquipmentRules.planSafety(null))
    }
}
