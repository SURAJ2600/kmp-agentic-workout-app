// Dataset record -> catalog row: slug, body part, push/pull/legs tag, stable ids, media paths, featured heuristic.
package app.yeahbuddy.tools.catalog

import app.yeahbuddy.server.catalog.MediaPaths
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MappingTest {

    private fun record(
        name: String = "Barbell Row",
        category: String = "strength",
        muscle: String = "middle back",
        force: String? = "pull",
        mechanic: String? = "compound",
        equipment: String? = "barbell",
        level: String = "beginner",
        images: List<String> = listOf("${name.replace(' ', '_')}/0.jpg"),
    ) = SourceExercise(
        id = name.replace(' ', '_'),
        name = name,
        force = force,
        level = level,
        mechanic = mechanic,
        equipment = equipment,
        primaryMuscles = listOf(muscle),
        category = category,
        images = images,
    )

    @Test
    fun slugs_areLowercaseDashed_andAlwaysSafeMediaPathSegments() {
        assertEquals("barbell-bench-press-medium-grip", ExerciseMapping.slugOf("Barbell Bench Press - Medium Grip"))
        assertEquals("3-4-sit-up", ExerciseMapping.slugOf("3/4 Sit-Up"))
        assertEquals("landmine-180-s", ExerciseMapping.slugOf("Landmine 180's"))
        val mapped = ExerciseMapping.map(record(name = "Front Squat (Clean Grip)", images = listOf("A/0.JPG", "A/1")))
        assertEquals(
            listOf("exercises/front-squat-clean-grip/0.jpg", "exercises/front-squat-clean-grip/1.jpg"),
            mapped.media().map { it.second },
        )
        assertTrue(mapped.media().all { MediaPaths.isSafe(it.second) })
    }

    @Test
    fun ids_areStablePerDatasetId_andVersion5() {
        val id = ExerciseMapping.idFor("Barbell_Squat")

        assertEquals(id, ExerciseMapping.idFor("Barbell_Squat"))
        assertNotEquals(id, ExerciseMapping.idFor("Barbell_Squat2"))
        assertEquals(5, id.version())
        assertEquals(2, id.variant())
    }

    @Test
    fun muscles_areStoredOnce_primaryWinsOverSecondary() {
        val mapped = ExerciseMapping.map(
            record().copy(
                primaryMuscles = listOf("quadriceps", "glutes", "quadriceps"),
                secondaryMuscles = listOf("hamstrings", "quadriceps", "hamstrings", "glutes", "calves"),
            ),
        )

        assertEquals(listOf("quadriceps", "glutes"), mapped.primaryMuscles)
        assertEquals(listOf("hamstrings", "calves"), mapped.secondaryMuscles)
    }

    @Test
    fun bodyPart_followsTheMainMuscle_cardioAndFullBodyFollowTheCategory() {
        assertEquals("back", ExerciseMapping.bodyPartOf(record(muscle = "lats")))
        assertEquals("shoulders", ExerciseMapping.bodyPartOf(record(muscle = "neck")))
        assertEquals("arms", ExerciseMapping.bodyPartOf(record(muscle = "forearms")))
        assertEquals("legs", ExerciseMapping.bodyPartOf(record(muscle = "abductors")))
        assertEquals("core", ExerciseMapping.bodyPartOf(record(muscle = "abdominals")))
        assertEquals("chest", ExerciseMapping.bodyPartOf(record(muscle = "chest")))
        assertEquals("cardio", ExerciseMapping.bodyPartOf(record(category = "cardio", muscle = "quadriceps")))
        assertEquals("full_body", ExerciseMapping.bodyPartOf(record(category = "olympic weightlifting")))
        assertEquals("full_body", ExerciseMapping.bodyPartOf(record(muscle = "unknown muscle")))
    }

    @Test
    fun pplTag_upperBodyFollowsForce_elseMuscle_andStretchesHaveNone() {
        assertEquals("pull", ExerciseMapping.pplTagOf(record(muscle = "shoulders", force = "pull"))) // face pull
        assertEquals("push", ExerciseMapping.pplTagOf(record(muscle = "chest", force = "push")))
        assertEquals("pull", ExerciseMapping.pplTagOf(record(muscle = "lats", force = "static")))
        assertEquals("push", ExerciseMapping.pplTagOf(record(muscle = "triceps", force = null)))
        assertEquals("legs", ExerciseMapping.pplTagOf(record(muscle = "hamstrings", force = "pull")))
        assertEquals("core", ExerciseMapping.pplTagOf(record(muscle = "abdominals")))
        assertNull(ExerciseMapping.pplTagOf(record(category = "stretching")))
    }

    @Test
    fun nullEquipment_becomesOther() {
        assertEquals("other", ExerciseMapping.map(record(equipment = null)).equipment)
        assertEquals("other", ExerciseMapping.map(record(equipment = " ")).equipment)
    }

    @Test
    fun featured_picksPlainCompoundAndBeginnerIsolation_andSkipsVariationsAndExperts(@TempDir dir: Path) {
        val records = listOf(
            record(name = "Barbell Squat", muscle = "quadriceps"),
            record(name = "Squat with Chains", muscle = "quadriceps"),
            record(name = "Smith Machine Squat", muscle = "quadriceps", equipment = "machine"),
            record(name = "Hammer Curls", muscle = "biceps", mechanic = "isolation", equipment = "dumbbell"),
            record(name = "Band Curl", muscle = "biceps", mechanic = "isolation", equipment = "bands"),
            record(name = "Expert Row", level = "expert"),
            record(name = "Hamstring Stretch", category = "stretching", muscle = "hamstrings"),
            record(name = "No Picture Row", images = emptyList()),
            record(name = "Plank", muscle = "abdominals", mechanic = "isolation", equipment = "body only"), // staple
        )

        val slugs = Featured.suggest(records)

        assertEquals(listOf("barbell-squat", "hammer-curls", "plank"), slugs)
        val file = dir.resolve("featured.txt")
        Files.writeString(file, Featured.render(slugs, "abc123") + "  extra-one  # trailing comment\n\n")
        assertEquals(setOf("barbell-squat", "hammer-curls", "plank", "extra-one"), Featured.read(file))
    }
}
