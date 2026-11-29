// "Featured" exercises: the ~150 the library shows first to beginners (PRD: "Curate ~150 core exercises as featured";
// the rest stay searchable). featured.txt is the editable list (one slug per line, # comments); the heuristic below
// only writes its first version (`suggest-featured`). After publish-initial, change featured in the admin panel.
//
// Heuristic, on the dataset alone:
//   1. compound strength moves with common equipment (barbell, dumbbell, body only, cable, machine), beginner or
//      intermediate, at most COMPOUND_PER_MUSCLE per main muscle;
//   2. plus beginner isolation moves with gym equipment (curls, raises, pushdowns, leg curls, calf raises), at most
//      ISOLATION_PER_MUSCLE per main muscle;
//   3. plus STAPLES, the textbook lifts whose dataset names are too long to win step 1 or 2.
// Within a muscle, shorter names win: the dataset names its plain versions shortest ("Barbell Squat" vs
// "Squat with Chains"). Variations with bands, chains, Smith machine, leverage machines or kettlebells are skipped.
// Every exercise a program uses is featured too (added at publish-initial, from the database).
package app.yeahbuddy.tools.catalog

import java.nio.file.Files
import java.nio.file.Path

object Featured {

    private const val COMPOUND_PER_MUSCLE = 11
    private const val ISOLATION_PER_MUSCLE = 4

    private val COMMON_EQUIPMENT = setOf("barbell", "dumbbell", "body only", "cable", "machine")
    private val GYM_EQUIPMENT = COMMON_EQUIPMENT - "body only"
    private val SKIPPED_VARIATIONS =
        Regex(
            "band|chain|smith|leverage|kettlebell|behind the neck|pin press|board press|guillotine",
            RegexOption.IGNORE_CASE,
        )

    /** Dataset ids of lifts every beginner program needs, featured whatever the rules above say. */
    private val STAPLES = listOf(
        "Barbell_Bench_Press_-_Medium_Grip",
        "Barbell_Full_Squat",
        "Barbell_Hip_Thrust",
        "Dumbbell_Bicep_Curl",
        "Front_Squat_Clean_Grip",
        "Goblet_Squat",
        "Incline_Dumbbell_Press",
        "Lying_Triceps_Press",
        "Plank",
        "Side_Lateral_Raise",
        "Standing_Military_Press",
        "Sumo_Deadlift",
    )

    /** Featured slugs for [records], in dataset order. */
    fun suggest(records: List<SourceExercise>): List<String> {
        val compound = records.filter {
            it.mechanic == "compound" && it.equipment in COMMON_EQUIPMENT &&
                it.level in setOf("beginner", "intermediate") && it.isPlainStrength()
        }
        val isolation = records.filter {
            it.mechanic == "isolation" && it.equipment in GYM_EQUIPMENT && it.level == "beginner" &&
                it.isPlainStrength()
        }
        val picked = pickPerMuscle(compound, COMPOUND_PER_MUSCLE) + pickPerMuscle(isolation, ISOLATION_PER_MUSCLE) +
            STAPLES.toSet().intersect(records.map { it.id }.toSet())
        return records.filter { it.id in picked }.map { ExerciseMapping.slugOf(it.name) }
    }

    /** featured.txt as written to disk: a header explaining it, then one slug per line. */
    fun render(slugs: List<String>, datasetCommit: String): String = buildString {
        appendLine("# Featured exercises: shown first in the library. One slug per line; '#' starts a comment.")
        appendLine("# First version made by `catalog-import suggest-featured` (heuristic in Featured.kt) from")
        appendLine(
            "# free-exercise-db $datasetCommit. Edit by hand freely; publish-initial reads it, then the admin panel",
        )
        appendLine("# owns the featured flag.")
        slugs.forEach(::appendLine)
    }

    /** Slugs in a featured.txt (comments and blank lines skipped). */
    fun read(file: Path): Set<String> =
        Files.readAllLines(file).map { it.substringBefore('#').trim() }.filter { it.isNotEmpty() }.toSet()

    private fun SourceExercise.isPlainStrength() =
        category == "strength" && images.isNotEmpty() && !SKIPPED_VARIATIONS.containsMatchIn(name)

    private fun pickPerMuscle(records: List<SourceExercise>, perMuscle: Int): Set<String> = records
        .sortedWith(compareBy({ it.name.length }, { it.name }))
        .groupBy { it.primaryMuscles.firstOrNull() }
        .values
        .flatMap { it.take(perMuscle) }
        .map { it.id }
        .toSet()
}
