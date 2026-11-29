// The words a memory can be tagged with, so code (not the model) can find "the knee memory" or "no barbell":
//   * body areas: ProfileRules.bodyAreas ("knee", "lower_back", …) — the injury check's language;
//   * sides: left | right | both;
//   * the 17 catalog muscles ("quadriceps", "middle back", …);
//   * equipment as has:<eq> / lacks:<eq>, eq = one of the 12 catalog values ("barbell", "e-z curl bar", …);
//   * topic:nutrition | topic:schedule.
// [normalise] maps what the model sends ("quads", "Lower Back", "lacks:EZ bar") onto those values and drops the rest;
// [fromText] finds them in free text (a PATCHed memory, onboarding notes). Synonyms are matched as whole words,
// longest phrase first. Pure Kotlin, no I/O.
package app.yeahbuddy.server.memory

import app.yeahbuddy.profile.ProfileRules

object EntityVocabulary {
    const val HAS = "has:"
    const val LACKS = "lacks:"
    const val TOPIC_NUTRITION = "topic:nutrition"
    const val TOPIC_SCHEDULE = "topic:schedule"
    private const val TOPIC = "topic:"
    private const val MAX_PHRASE_WORDS = 3
    private val NOT = Regex("n[’']t\\b", RegexOption.IGNORE_CASE)

    val muscles = setOf(
        "abdominals", "abductors", "adductors", "biceps", "calves", "chest", "forearms", "glutes", "hamstrings",
        "lats", "lower back", "middle back", "neck", "quadriceps", "shoulders", "traps", "triceps",
    )

    val equipment = setOf(
        "bands", "barbell", "body only", "cable", "dumbbell", "e-z curl bar", "exercise ball", "foam roll",
        "kettlebells", "machine", "medicine ball", "other",
    )

    private val areaWords: Map<String, String> = buildMap {
        ProfileRules.bodyAreas.filter { it != "other" }.forEach { put(it.replace('_', ' '), it) }
        words("shoulder", "shoulders", "rotator cuff", "ac joint", "delt", "delts", "deltoid", "deltoids")
        words("elbow", "elbows", "tennis elbow", "golfers elbow")
        words("wrist", "wrists", "carpal tunnel")
        words("upper back", "thoracic", "middle back", "mid back")
        words("lower back", "low back", "lumbar", "back", "spine", "disc", "sciatica")
        words("hip", "hips", "groin")
        words("knee", "knees", "kneecap", "acl", "mcl", "meniscus", "patella")
        words("ankle", "ankles", "achilles")
        words("neck")
    }

    private val sideWords = mapOf(
        "left" to ProfileRules.SIDE_LEFT,
        "right" to ProfileRules.SIDE_RIGHT,
        "both" to ProfileRules.SIDE_BOTH,
        "both sides" to ProfileRules.SIDE_BOTH,
        "bilateral" to ProfileRules.SIDE_BOTH,
    )

    private val muscleWords: Map<String, List<String>> = buildMap {
        muscles.filter { it != "lower back" && it != "shoulders" && it != "neck" }.forEach { put(it, listOf(it)) }
        group("abdominals", "abs", "abdominal", "core", "six pack")
        group("abductors", "abductor")
        group("adductors", "adductor")
        group("biceps", "bicep")
        group("calves", "calf")
        group("chest", "pec", "pecs", "pectorals")
        group("forearms", "forearm")
        group("glutes", "glute", "butt")
        group("hamstrings", "hamstring", "hams")
        group("lats", "lat")
        group("middle back", "mid back", "rhomboids")
        group("quadriceps", "quad", "quads")
        group("traps", "trap", "trapezius")
        group("triceps", "tricep")
        // Common lifts → what they load (muscles, plus the area for the low back).
        lift(listOf("quadriceps", "glutes"), "squat", "squats", "lunge", "lunges", "leg press", "split squat")
        lift(listOf("hamstrings", "glutes", "lower_back"), "deadlift", "deadlifts", "good morning", "good mornings")
        lift(listOf("chest", "triceps", "shoulders"), "bench", "bench press", "push up", "push ups", "pushups")
        lift(listOf("shoulders", "triceps"), "overhead press", "ohp", "military press", "shoulder press")
        lift(listOf("lats", "biceps"), "pull up", "pull ups", "pullups", "chin up", "chin ups", "chinups")
        lift(listOf("middle back", "lats"), "rows", "barbell row", "bent over row", "cable row")
        lift(listOf("chest", "triceps"), "dip", "dips")
        lift(listOf("biceps"), "curl", "curls")
        lift(listOf("glutes"), "hip thrust", "hip thrusts", "glute bridge")
        lift(listOf("abdominals"), "plank", "planks", "crunch", "crunches", "sit ups", "situps")
    }

    /** Equipment phrases → the catalog value (EquipmentParser decides has/lacks). */
    internal val equipmentWords: Map<String, String> = buildMap {
        equipment.forEach { put(it.replace('-', ' '), it) }
        gear("barbell", "barbells", "olympic bar")
        gear("dumbbell", "dumbbells", "db", "dbs")
        gear("kettlebells", "kettlebell", "kb", "kbs")
        gear("bands", "band", "resistance band", "resistance bands")
        gear("cable", "cables", "cable machine", "cable station")
        gear("machine", "machines", "smith machine")
        gear("medicine ball", "medicine balls", "med ball", "med balls")
        gear("exercise ball", "swiss ball", "stability ball", "yoga ball")
        gear("foam roll", "foam roller")
        gear("e-z curl bar", "ez bar", "e z bar", "ez curl bar", "curl bar")
        gear("body only", "bodyweight", "body weight")
        gear("other", "pull up bar", "rack", "squat rack")
    }

    private val topicWords: Map<String, String> = buildMap {
        listOf(
            "eat", "eating", "diet", "food", "meal", "meals", "protein", "calories", "calorie", "carbs", "vegetarian",
            "vegan", "keto", "allergy", "allergic", "lactose", "gluten", "nutrition", "fasting",
        ).forEach { put(it, TOPIC_NUTRITION) }
        listOf(
            "monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday", "weekday", "weekdays",
            "weekend", "weekends", "morning", "mornings", "evening", "evenings", "schedule", "shift", "shifts",
            "travel", "travelling", "traveling",
        ).forEach { put(it, TOPIC_SCHEDULE) }
    }

    /** One entity from the model onto the vocabulary, or null when it isn't one of ours. */
    fun normalise(raw: String): String? {
        val key = raw.trim().lowercase()
        return when {
            key.startsWith(HAS) -> gearOf(key.removePrefix(HAS))?.let { HAS + it }
            key.startsWith(LACKS) -> gearOf(key.removePrefix(LACKS))?.let { LACKS + it }
            key.startsWith(TOPIC) -> key.takeIf { it == TOPIC_NUTRITION || it == TOPIC_SCHEDULE }
            else -> wordOf(phrase(key))
        }
    }

    /** The entities [text] mentions: areas (+ sides when an area is named), muscles, equipment has/lacks, topics. */
    fun fromText(text: String): List<String> {
        val tokens = tokens(text)
        val areas = matches(tokens, areaWords).map { it.second }
        val sides = if (areas.isEmpty()) emptyList() else matches(tokens, sideWords).map { it.second }
        val found = areas + sides +
            matches(tokens, muscleWords).flatMap { it.second } +
            EquipmentParser.parse(text).entities() +
            matches(tokens, topicWords).map { it.second }
        return MemoryRules.capEntities(found)
    }

    private fun wordOf(phrase: String): String? =
        areaWords[phrase] ?: sideWords[phrase] ?: muscleWords[phrase]?.singleOrNull()

    private fun gearOf(raw: String): String? = equipmentWords[phrase(raw)]

    /** "Lower_Back" / "e-z  curl bar" → "lower back" / "e z curl bar": the key the maps use. */
    private fun phrase(raw: String) = Fingerprint.normalise(raw.replace('_', ' '))

    /** [text] as lower-case words ("don't" → "do", "not"), for whole-word phrase matching. */
    internal fun tokens(text: String): List<String> = Fingerprint.normalise(text.replace(NOT, " not"))
        .split(' ')
        .filter { it.isNotEmpty() }

    /** Non-overlapping phrase hits in [tokens] (longest first at each position): (start index, value). */
    internal fun <T> matches(tokens: List<String>, words: Map<String, T>): List<Pair<Int, T>> {
        val hits = mutableListOf<Pair<Int, T>>()
        var i = 0
        while (i < tokens.size) {
            val hit = (minOf(MAX_PHRASE_WORDS, tokens.size - i) downTo 1).firstNotNullOfOrNull { length ->
                words[tokens.subList(i, i + length).joinToString(" ")]?.let { length to it }
            }
            if (hit == null) {
                i++
            } else {
                hits += i to hit.second
                i += hit.first
            }
        }
        return hits
    }

    private fun MutableMap<String, String>.words(vararg phrases: String) {
        val area = phrases.first().replace(' ', '_')
        require(area in ProfileRules.bodyAreas) { "unknown body area $area" }
        phrases.forEach { put(it, area) }
    }

    private fun MutableMap<String, List<String>>.group(muscle: String, vararg synonyms: String) =
        (synonyms.toList() + muscle).forEach { put(it, listOf(muscle)) }

    private fun MutableMap<String, List<String>>.lift(loads: List<String>, vararg names: String) =
        names.forEach { put(it, loads) }

    private fun MutableMap<String, String>.gear(value: String, vararg synonyms: String) =
        (synonyms.toList() + value.replace('-', ' ')).forEach { put(it, value) }
}
