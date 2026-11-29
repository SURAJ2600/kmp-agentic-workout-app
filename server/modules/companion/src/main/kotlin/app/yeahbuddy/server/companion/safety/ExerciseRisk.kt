// Which body areas an exercise loads, worked out in code (plan M11 §3a option B, Q3): the catalog has no
// contraindications on real data, so the injury check would never fire. Areas = the admin's contraindications ∪
// rules from the exercise's muscles ∪ rules from words in its name. Deliberately cautious: it may flag more than a
// physio would; the plan check then swaps to a safe exercise or keeps the row with "Careful: …" (Q2 = b).
//   primary muscles: quadriceps, hamstrings → knee · calves → ankle · glutes, abductors, adductors → hip ·
//                    lower back → lower_back · lats, middle back → upper_back · traps, neck → neck ·
//                    chest, shoulders → shoulder · biceps, triceps → elbow · forearms → wrist
//   secondary muscles (only the fragile ones): lower back → lower_back · shoulders → shoulder
//   name words: squat, lunge, step up, pistol, leg extension → knee · jump, hop, skip, sprint → knee + ankle ·
//               deadlift, good morning, hyperextension, back extension, bent over → lower_back ·
//               bench press, overhead/shoulder/military/push press, dip, handstand, upright row, pull up,
//               chin up, snatch, jerk → shoulder
// An injury memory may name a muscle ("pulled hamstring"), so a clash also counts the exercise's primary muscles.
// Pure Kotlin, table-tested (ExerciseRiskTest).
package app.yeahbuddy.server.companion.safety

import app.yeahbuddy.server.companion.tools.CatalogExercise

object ExerciseRisk {
    private const val KNEE = "knee"
    private const val ANKLE = "ankle"
    private const val HIP = "hip"
    private const val LOWER_BACK = "lower_back"
    private const val UPPER_BACK = "upper_back"
    private const val NECK = "neck"
    private const val SHOULDER = "shoulder"
    private const val ELBOW = "elbow"
    private const val WRIST = "wrist"
    private const val MAX_PHRASE_WORDS = 2
    private val NON_WORD = Regex("[^a-z]+")

    private val PRIMARY = mapOf(
        "quadriceps" to KNEE,
        "hamstrings" to KNEE,
        "calves" to ANKLE,
        "glutes" to HIP,
        "abductors" to HIP,
        "adductors" to HIP,
        "lower back" to LOWER_BACK,
        "lats" to UPPER_BACK,
        "middle back" to UPPER_BACK,
        "traps" to NECK,
        "neck" to NECK,
        "chest" to SHOULDER,
        "shoulders" to SHOULDER,
        "biceps" to ELBOW,
        "triceps" to ELBOW,
        "forearms" to WRIST,
    )

    private val SECONDARY = mapOf("lower back" to LOWER_BACK, "shoulders" to SHOULDER)

    private val NAME_WORDS: Map<String, List<String>> = buildMap {
        words(listOf(KNEE), "squat", "squats", "lunge", "lunges", "step up", "step ups", "pistol", "leg extension")
        words(listOf(KNEE), "leg extensions")
        words(listOf(KNEE, ANKLE), "jump", "jumps", "jumping", "hop", "hops", "skip", "skipping", "sprint", "sprints")
        words(listOf(LOWER_BACK), "deadlift", "deadlifts", "good morning", "good mornings", "hyperextension")
        words(listOf(LOWER_BACK), "hyperextensions", "back extension", "back extensions", "bent over")
        words(listOf(SHOULDER), "bench press", "overhead press", "shoulder press", "military press", "push press")
        words(listOf(SHOULDER), "dip", "dips", "handstand", "upright row", "pull up", "pull ups", "pullup", "pullups")
        words(listOf(SHOULDER), "chin up", "chin ups", "chinup", "chinups", "snatch", "jerk")
    }

    /** The body areas [exercise] loads, lower case, admin contraindications first. */
    fun areas(exercise: CatalogExercise): Set<String> = buildSet {
        exercise.contraindications.forEach { add(it.lowercase()) }
        exercise.primaryMuscles.mapNotNullTo(this) { PRIMARY[it.lowercase()] }
        exercise.secondaryMuscles.mapNotNullTo(this) { SECONDARY[it.lowercase()] }
        nameAreas(exercise.name).forEach(::add)
    }

    /** What of [injured] (areas or muscles) [exercise] loads, in order; empty = safe for those injuries. */
    fun clashes(exercise: CatalogExercise, injured: Set<String>): List<String> = if (injured.isEmpty()) {
        emptyList()
    } else {
        (areas(exercise) + exercise.primaryMuscles.map { it.lowercase() }).filter { it in injured }
    }

    private fun nameAreas(name: String): List<String> {
        val tokens = name.lowercase().split(NON_WORD).filter { it.isNotEmpty() }
        return tokens.indices.flatMap { i ->
            (1..minOf(MAX_PHRASE_WORDS, tokens.size - i)).flatMap { length ->
                NAME_WORDS[tokens.subList(i, i + length).joinToString(" ")].orEmpty()
            }
        }
    }

    private fun MutableMap<String, List<String>>.words(areas: List<String>, vararg phrases: String) =
        phrases.forEach { put(it, areas) }
}

/** What the plan check knows about one user: injured areas/muscles and the gear they can use. */
data class PlanSafety(val injured: Set<String>, val gear: EquipmentAccess) {
    /** search_exercises flags for [exercise]: "injury" (loads an injured area) and/or "no_equipment". */
    fun flags(exercise: CatalogExercise): List<String> = listOfNotNull(
        FLAG_INJURY.takeIf { ExerciseRisk.clashes(exercise, injured).isNotEmpty() },
        FLAG_NO_EQUIPMENT.takeUnless { gear.allows(exercise.equipment) },
    )

    /** Nothing known (no consent, or nothing saved): no flags, nothing swapped or dropped. */
    val isOpen: Boolean get() = injured.isEmpty() && gear == EquipmentAccess.ANY

    companion object {
        const val FLAG_INJURY = "injury"
        const val FLAG_NO_EQUIPMENT = "no_equipment"
        val NONE = PlanSafety(emptySet(), EquipmentAccess.ANY)
    }
}
