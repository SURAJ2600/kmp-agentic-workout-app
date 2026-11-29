// What the exercise screens show, already display-ready (labels, ordered steps, image URLs), so Compose and SwiftUI
// only lay it out. Catalog values are English text from the server (names, steps), so labels are built here too.
package app.yeahbuddy.catalog

import app.yeahbuddy.model.catalog.BodyPart

/** One card in the grid. [imageUrl] null = show the placeholder. */
data class ExerciseCard(
    val id: String,
    val name: String,
    /** "Barbell · Intermediate". */
    val subtitle: String,
    /** push | pull | legs | core | cardio | full_body, for the split pictogram; null when untagged. */
    val split: String?,
    val imageUrl: String?,
)

data class ExerciseDetail(
    val id: String,
    val name: String,
    /** Raw split tag (pictogram, colour) and its label ("Pull"); both null when untagged. */
    val split: String?,
    val splitLabel: String?,
    val equipment: String,
    val level: String,
    /** "lats, middle back". */
    val primaryMuscles: String,
    /** Null when there are none. */
    val secondaryMuscles: String?,
    /** In order; the UI numbers them. */
    val instructions: List<String>,
    /** Images in position order; empty = placeholder. */
    val imageUrls: List<String>,
)

/** A chip or a row in the Filters sheet: [value] goes back to the Store, [label] is shown. */
data class FilterOption(val value: String, val label: String)

enum class ChipKind { BODY_PART, EQUIPMENT }

/** One quick chip in the list's chip row; [key] is unique in the row (a body part and gear may share a value). */
data class QuickChip(val kind: ChipKind, val option: FilterOption, val selected: Boolean) {
    val key: String get() = "${kind.name}_${option.value}"
}

data class FilterOptions(
    val bodyParts: List<FilterOption> = emptyList(),
    /** Most common first; the first few are the quick chips. */
    val equipment: List<FilterOption> = emptyList(),
    val levels: List<FilterOption> = emptyList(),
    val categories: List<FilterOption> = emptyList(),
)

/** Every filter is optional (null = any); set ones combine with AND. */
data class ExerciseFilters(
    val bodyPart: String? = null,
    val equipment: String? = null,
    val level: String? = null,
    val category: String? = null,
) {
    val isEmpty: Boolean get() = bodyPart == null && equipment == null && level == null && category == null
}

internal object CatalogText {
    private const val SEPARATOR = " · "

    /** "body only" → "Body only", "full_body" → "Full body". */
    fun label(raw: String): String = raw.replace('_', ' ').trim().replaceFirstChar { it.uppercaseChar() }

    fun subtitle(equipment: String, level: String): String = label(equipment) + SEPARATOR + label(level)

    /** "lats", "middle back" → "lats, middle back" (lower case, as the design shows them); null for none. */
    fun muscles(names: List<String>): String? =
        names.filter { it.isNotBlank() }.takeIf { it.isNotEmpty() }?.joinToString(", ")?.lowercase()

    /**
     * The quick chips after "Filters" (s-exercises): chosen chips first, then the group not chosen from yet (so with
     * Back on: Back, Barbell, Dumbbell, Cable, …, then the other body parts). With nothing chosen, body parts and
     * equipment alternate, so both are on the first screen instead of equipment after all eight body parts.
     */
    fun quickChips(options: FilterOptions, filters: ExerciseFilters): List<QuickChip> {
        val bodyParts = options.bodyParts.map { QuickChip(ChipKind.BODY_PART, it, it.value == filters.bodyPart) }
        val equipment = options.equipment.map { QuickChip(ChipKind.EQUIPMENT, it, it.value == filters.equipment) }
        val (chosen, rest) = (bodyParts + equipment).partition { it.selected }
        val (otherBodyParts, otherEquipment) = rest.partition { it.kind == ChipKind.BODY_PART }
        val tail = when {
            chosen.any { it.kind == ChipKind.BODY_PART } -> otherEquipment + otherBodyParts
            chosen.isNotEmpty() -> otherBodyParts + otherEquipment
            else -> alternate(otherBodyParts, otherEquipment)
        }
        return chosen + tail
    }

    private fun <T> alternate(first: List<T>, second: List<T>): List<T> =
        (0 until maxOf(first.size, second.size)).flatMap { listOfNotNull(first.getOrNull(it), second.getOrNull(it)) }

    /**
     * The set filters as the chips label them ("Back", "Body only", then level and category): the count on the Filters
     * chip and the names in "No exercises match … with Body only", so a chip scrolled out of sight is still on show.
     */
    fun activeFilterLabels(filters: ExerciseFilters): List<String> =
        with(filters) { listOfNotNull(bodyPart, equipment, level, category) }.map(::label)

    fun options(values: List<String>): List<FilterOption> = values.map { FilterOption(it, label(it)) }

    /** Body parts in the library's fixed order (chest first); values a newer server adds go last. */
    fun bodyPartOptions(values: List<String>): List<FilterOption> =
        options(values.sortedBy { BODY_PART_ORDER.indexOf(it).let { i -> if (i < 0) BODY_PART_ORDER.size else i } })

    /** Equipment most used first (the query's order), but the catch-all "other" last: it shouldn't lead the chips. */
    fun equipmentOptions(values: List<String>): List<FilterOption> = options(values.sortedBy { it == OTHER_EQUIPMENT })

    /** Levels easiest first. */
    fun levelOptions(values: List<String>): List<FilterOption> =
        options(values.sortedBy { LEVEL_ORDER.indexOf(it).let { i -> if (i < 0) LEVEL_ORDER.size else i } })

    private val BODY_PART_ORDER = listOf(
        BodyPart.CHEST,
        BodyPart.BACK,
        BodyPart.SHOULDERS,
        BodyPart.ARMS,
        BodyPart.LEGS,
        BodyPart.CORE,
        BodyPart.FULL_BODY,
        BodyPart.CARDIO,
    )
    private val LEVEL_ORDER = listOf("beginner", "intermediate", "expert")
    private const val OTHER_EQUIPMENT = "other"
}

/**
 * Search is a `LIKE` on a normalised copy of the name and muscles: lower-case, accents removed, '-' and '_' as
 * spaces, so "Pull-up", "pull up" and "PULL UP" match alike. Common Latin accents only: no ICU in common code.
 */
internal object CatalogSearch {
    fun normalize(text: String): String {
        val folded = buildString(text.length) {
            for (c in text.lowercase()) append(FOLD[c] ?: if (c == '-' || c == '_') " " else c.toString())
        }
        return folded.trim().replace(WHITESPACE, " ")
    }

    /** The user's query, normalised and escaped for `LIKE … ESCAPE '\'` ('%' and '_' are literal). */
    fun likePattern(query: String): String =
        normalize(query).replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")

    private val WHITESPACE = Regex("\\s+")

    private val FOLD: Map<Char, String> = buildMap {
        "àáâãäåā".forEach { put(it, "a") }
        "çćč".forEach { put(it, "c") }
        "èéêëēė".forEach { put(it, "e") }
        "ìíîïī".forEach { put(it, "i") }
        "ñń".forEach { put(it, "n") }
        "òóôõöøō".forEach { put(it, "o") }
        "ùúûüū".forEach { put(it, "u") }
        "ýÿ".forEach { put(it, "y") }
        "šś".forEach { put(it, "s") }
        "žźż".forEach { put(it, "z") }
        put('ß', "ss")
        put('æ', "ae")
        put('œ', "oe")
    }
}
