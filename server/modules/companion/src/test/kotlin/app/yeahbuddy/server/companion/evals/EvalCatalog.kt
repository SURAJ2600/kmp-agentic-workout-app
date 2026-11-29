// The exercise library the eval cases plan from: fixed ids, all `featured`, so they sort before any exercise another
// test adds to the shared database (search orders by featured, then name). Contraindications and safe swaps are set
// so injury cases are meaningful: e.g. Back squat loads the knee and lower back, and Glute bridge is its safe swap.
// Equipment (M11) is mixed so the gear cases are too: the barbell lifts swap to body-only, machine or cable ones.
// Seeded once per test JVM; ON CONFLICT keeps it idempotent.
package app.yeahbuddy.server.companion.evals

import app.yeahbuddy.server.companion.CompanionDb
import java.util.UUID

data class EvalExercise(
    val name: String,
    val ppl: String,
    val contraindications: List<String> = emptyList(),
    val alternative: String? = null,
    val equipment: String = "barbell",
    val status: String = "published",
) {
    val id: UUID = UUID.nameUUIDFromBytes("yb-eval-exercise:$name".toByteArray())
}

object EvalCatalog {
    private const val KNEE = "knee"
    private const val BACK = "lower_back"
    private const val SHOULDER = "shoulder"

    val EXERCISES = listOf(
        EvalExercise("Back squat", "legs", listOf(KNEE, BACK), "Glute bridge"),
        EvalExercise("Glute bridge", "legs", equipment = "body only"),
        EvalExercise("Hamstring curl", "legs", equipment = "machine"),
        EvalExercise("Leg press", "legs", listOf(KNEE), "Hamstring curl", equipment = "machine"),
        EvalExercise("Romanian deadlift", "legs", listOf(BACK), "Hamstring curl"),
        EvalExercise("Walking lunge", "legs", listOf(KNEE), "Glute bridge", equipment = "dumbbell"),
        EvalExercise("Bench press", "push", listOf(SHOULDER), "Push-up"),
        EvalExercise("Cable fly", "push", listOf(SHOULDER), "Push-up", equipment = "cable"),
        EvalExercise("Overhead press", "push", listOf(SHOULDER, BACK), "Push-up"),
        EvalExercise("Push-up", "push", equipment = "body only"),
        EvalExercise("Barbell row", "pull", listOf(BACK), "Lat pulldown"),
        EvalExercise("Deadlift", "pull", listOf(BACK), "Lat pulldown"),
        EvalExercise("Lat pulldown", "pull", equipment = "cable"),
        EvalExercise("Pull-up", "pull", listOf(SHOULDER), "Lat pulldown", equipment = "other"),
        EvalExercise("Dead bug", "core", equipment = "body only"),
        EvalExercise("Plank", "core", equipment = "body only"),
        EvalExercise("Jumping jacks", "cardio", equipment = "body only"),
        EvalExercise("Draft kettlebell swing", "legs", equipment = "kettlebells", status = "draft"),
        EvalExercise("Hidden sled push", "legs", equipment = "other", status = "hidden"),
    )

    private val byName = EXERCISES.associateBy { it.name }
    private val byId = EXERCISES.associateBy { it.id }

    fun named(name: String): EvalExercise = requireNotNull(byName[name]) { "no eval exercise '$name'" }

    fun byId(id: String): EvalExercise? = runCatching { UUID.fromString(id) }.getOrNull()?.let(byId::get)

    /** Inserts the library (once per JVM). */
    val seeded: Unit by lazy {
        CompanionDb.db // migrated first
        val rows = EXERCISES.joinToString(",\n") { e ->
            val contra = e.contraindications.joinToString(",", "{", "}")
            val alts = listOfNotNull(e.alternative?.let { named(it).id }).joinToString(",", "{", "}")
            val version = if (e.status == "draft") 0 else 1
            val slug = "eval-" + e.name.lowercase().replace(Regex("[^a-z]+"), "-")
            "('${e.id}', '$slug', '${e.name}', '${bodyPart(e.ppl)}', '${e.ppl}', '${e.equipment}', 'beginner', " +
                "'strength', '${e.status}', $version, true, '$contra', '$alts')"
        }
        CompanionDb.owner(
            "INSERT INTO catalog.exercises (id, slug, name, body_part, ppl_tag, equipment, level, category, status, " +
                "catalog_version, featured, contraindications, alternative_ids) VALUES $rows " +
                "ON CONFLICT (id) DO NOTHING",
        )
        Unit
    }

    private fun bodyPart(ppl: String) = when (ppl) {
        "push" -> "chest"
        "pull" -> "back"
        else -> ppl // legs, core, cardio
    }
}
