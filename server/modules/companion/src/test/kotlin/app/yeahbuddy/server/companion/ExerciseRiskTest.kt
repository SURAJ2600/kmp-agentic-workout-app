// The body areas worked out in code (plan M11 §3a B, Q3), on real catalog rows (shared/catalog/catalog-snapshot.json,
// which has no contraindications): muscles + name words, and the admin's contraindications on top.
package app.yeahbuddy.server.companion

import app.yeahbuddy.server.companion.safety.EquipmentAccess
import app.yeahbuddy.server.companion.safety.ExerciseRisk
import app.yeahbuddy.server.companion.safety.PlanSafety
import app.yeahbuddy.server.companion.tools.CatalogExercise
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals

class ExerciseRiskTest {
    private fun exercise(
        name: String,
        primary: List<String>,
        secondary: List<String> = emptyList(),
        contra: List<String> = emptyList(),
        equipment: String = "barbell",
    ) = CatalogExercise(
        id = UUID.randomUUID(),
        name = name,
        equipment = equipment,
        primaryMuscles = primary,
        contraindications = contra,
        alternativeIds = emptyList(),
        defaultRestSeconds = 90,
        secondaryMuscles = secondary,
    )

    @Test
    fun given_catalogExercises_when_areasWorkedOut_then_matchTheTable() {
        val table = listOf(
            exercise("Bodyweight Squat", listOf("quadriceps"), listOf("glutes", "hamstrings")) to setOf("knee"),
            exercise("Romanian Deadlift", listOf("hamstrings"), listOf("calves", "glutes", "lower back")) to
                setOf("knee", "lower_back"),
            exercise("Barbell Bench Press - Medium Grip", listOf("chest"), listOf("shoulders", "triceps")) to
                setOf("shoulder"),
            exercise("Butt Lift (Bridge)", listOf("glutes"), listOf("hamstrings")) to setOf("hip"),
            exercise("Barbell Squat", listOf("quadriceps"), listOf("calves", "glutes", "hamstrings", "lower back")) to
                setOf("knee", "lower_back"),
            exercise("Pullups", listOf("lats"), listOf("biceps", "middle back")) to setOf("upper_back", "shoulder"),
            exercise("Dips - Triceps Version", listOf("triceps"), listOf("chest", "shoulders")) to
                setOf("elbow", "shoulder"),
            exercise("Standing Calf Raises", listOf("calves")) to setOf("ankle"),
            exercise("Wrist Roller", listOf("forearms")) to setOf("wrist"),
            exercise("Barbell Shrug", listOf("traps")) to setOf("neck"),
            exercise("Freehand Jump Squat", listOf("quadriceps")) to setOf("knee", "ankle"),
            exercise("Leg Press", listOf("quadriceps"), listOf("calves", "glutes", "hamstrings")) to setOf("knee"),
            exercise("Pushups", listOf("chest"), listOf("shoulders", "triceps")) to setOf("shoulder"),
            exercise("Plank", listOf("abdominals")) to emptySet(),
            exercise("Good Morning", emptyList()) to setOf("lower_back"), // a name word alone
            exercise("Ab Roller", listOf("abdominals"), contra = listOf("Lower_Back")) to setOf("lower_back"), // admin
        )

        table.forEach { (exercise, areas) -> assertEquals(areas, ExerciseRisk.areas(exercise), exercise.name) }
    }

    @Test
    fun given_injuries_when_clashesChecked_then_areasAndInjuredMusclesInOrder_andNoneWithoutInjuries() {
        val rdl = exercise("Romanian Deadlift", listOf("hamstrings"), listOf("lower back"), contra = listOf("hip"))

        assertEquals(listOf("hip", "knee", "lower_back"), ExerciseRisk.clashes(rdl, setOf("lower_back", "knee", "hip")))
        assertEquals(listOf("hamstrings"), ExerciseRisk.clashes(rdl, setOf("hamstrings"))) // "pulled hamstring"
        assertEquals(emptyList(), ExerciseRisk.clashes(rdl, setOf("shoulder")))
        assertEquals(emptyList(), ExerciseRisk.clashes(rdl, emptySet()))
    }

    @Test
    fun given_safety_when_flagged_then_injuryAndNoEquipment() {
        val squat = exercise("Barbell Squat", listOf("quadriceps"))
        val safety = PlanSafety(setOf("knee"), EquipmentAccess(setOf("dumbbell", "body only")))

        assertEquals(listOf("injury", "no_equipment"), safety.flags(squat))
        assertEquals(emptyList(), safety.flags(exercise("Dumbbell Curl", listOf("biceps"), equipment = "dumbbell")))
        assertEquals(emptyList(), PlanSafety.NONE.flags(squat))
    }
}
