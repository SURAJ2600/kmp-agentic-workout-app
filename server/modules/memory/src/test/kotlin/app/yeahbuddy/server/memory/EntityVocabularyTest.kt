// The memory entity words: model-sent entities normalised (unknown dropped), and entities found in free text.
package app.yeahbuddy.server.memory

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class EntityVocabularyTest {

    @Test
    fun normalise_mapsSynonymsOntoTheVocabulary() {
        mapOf(
            "Knee" to "knee", "knees" to "knee", "ACL" to "knee", "Lower_Back" to "lower_back",
            "lumbar" to "lower_back", "mid back" to "upper_back", "rotator cuff" to "shoulder", "Left" to "left",
            "bilateral" to "both", "quads" to "quadriceps", "hams" to "hamstrings", "abs" to "abdominals",
            "middle back" to "upper_back", "curls" to "biceps", "has:Barbells" to "has:barbell",
            "lacks:EZ bar" to "lacks:e-z curl bar", "lacks:e-z curl bar" to "lacks:e-z curl bar",
            "has:bodyweight" to "has:body only", "topic:nutrition" to "topic:nutrition",
        ).forEach { (raw, expected) -> assertEquals(expected, EntityVocabulary.normalise(raw), raw) }
    }

    @Test
    fun normalise_dropsUnknownWords() {
        listOf("knie", "topic:mood", "has:spaceship", "lacks:", "", "squats").forEach {
            assertNull(EntityVocabulary.normalise(it), it)
        }
        assertEquals(
            listOf("knee", "left"),
            MemoryRules.capEntities(listOf("knee", "knie", "left", "KNEE").mapNotNull(EntityVocabulary::normalise)),
        )
    }

    @Test
    fun capEntities_capsTheCount() {
        val many = EntityVocabulary.muscles.toList() + listOf("knee", "hip", "ankle")
        assertEquals(
            MemoryRules.ENTITIES_MAX,
            MemoryRules.capEntities(many.mapNotNull(EntityVocabulary::normalise)).size,
        )
    }

    @Test
    fun fromText_findsAreasSidesMusclesGearAndTopics() {
        assertEquals(listOf("knee", "left"), EntityVocabulary.fromText("My left knee is injured"))
        assertEquals(listOf("lower_back"), EntityVocabulary.fromText("Lower back pain on deadlifts").take(1))
        assertEquals(
            listOf("lower_back", "hamstrings", "glutes"),
            EntityVocabulary.fromText("Lower back pain on deadlifts"),
        )
        assertEquals(listOf("upper_back", "middle back"), EntityVocabulary.fromText("middle back is tight"))
        assertEquals(listOf("has:dumbbell", "lacks:barbell"), EntityVocabulary.fromText("dumbbells but no barbell"))
        assertEquals(listOf("topic:nutrition"), EntityVocabulary.fromText("I'm vegetarian"))
        assertEquals(listOf("topic:schedule"), EntityVocabulary.fromText("Only free on weekends"))
    }

    @Test
    fun fromText_sidesOnlyCountNextToABodyArea() {
        assertEquals(emptyList(), EntityVocabulary.fromText("turn right after the gym"))
    }
}
