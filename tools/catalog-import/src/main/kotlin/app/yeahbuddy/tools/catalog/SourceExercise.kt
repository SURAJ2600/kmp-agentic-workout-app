// One record of free-exercise-db's dist/exercises.json (https://github.com/yuhonas/free-exercise-db, Unlicense),
// and how it becomes a catalog row. The dataset has no body-part grouping, push/pull/legs tag or slug, and some
// records lack force/mechanic/equipment, so those are derived here (PRD "Exercise dataset", step 3-4).
package app.yeahbuddy.tools.catalog

import app.yeahbuddy.model.catalog.BodyPart
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.UUID

@Serializable
data class SourceExercise(
    /** Dataset id, e.g. "Barbell_Squat"; stored as `source_key` so a re-import finds the row again. */
    val id: String,
    val name: String,
    val force: String? = null,
    val level: String,
    val mechanic: String? = null,
    val equipment: String? = null,
    val primaryMuscles: List<String> = emptyList(),
    val secondaryMuscles: List<String> = emptyList(),
    val instructions: List<String> = emptyList(),
    val category: String,
    /** Relative to the dataset's exercises/ folder, e.g. "Barbell_Squat/0.jpg". */
    val images: List<String> = emptyList(),
) {
    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        fun parseAll(text: String): List<SourceExercise> = json.decodeFromString(text)
    }
}

/** What the import writes for one dataset record (columns of catalog.exercises + its images). */
data class MappedExercise(
    val id: UUID,
    val sourceKey: String,
    val slug: String,
    val name: String,
    val bodyPart: String,
    val pplTag: String?,
    val primaryMuscles: List<String>,
    val secondaryMuscles: List<String>,
    val equipment: String,
    val level: String,
    val category: String,
    val force: String?,
    val mechanic: String?,
    val instructions: List<String>,
    /** Dataset images (relative to exercises/), in display order. */
    val images: List<String>,
) {
    /** Dataset image -> media path ("exercises/<slug>/<position>.jpg"), in display order. */
    fun media(): List<Pair<String, String>> =
        images.mapIndexed { i, image -> image to "exercises/$slug/$i.${ExerciseMapping.extensionOf(image)}" }
}

object ExerciseMapping {

    /** Equipment the dataset leaves empty. "other" is already one of its own values. */
    const val UNKNOWN_EQUIPMENT = "other"

    // A fixed namespace for name-based ids (any constant UUID works; it must never change).
    private val ID_NAMESPACE = UUID.fromString("6f0d6c1e-3b8e-4f4e-9a57-0c7a3b1d2e01")
    private const val UUID_BYTES = 16
    private const val VERSION_BYTE = 6
    private const val VARIANT_BYTE = 8
    private const val LOW_NIBBLE = 0x0f
    private const val VERSION_5 = 0x50 // high nibble of byte 6 = the UUID version
    private const val LOW_SIX_BITS = 0x3f
    private const val VARIANT_IETF = 0x80 // top bits 10 of byte 8 = the standard (RFC 9562) variant

    fun map(source: SourceExercise): MappedExercise = MappedExercise(
        id = idFor(source.id),
        sourceKey = source.id,
        slug = slugOf(source.name),
        name = source.name.trim(),
        bodyPart = bodyPartOf(source),
        pplTag = pplTagOf(source),
        // The dataset repeats some muscles (in one list, or as both primary and secondary): store each once.
        primaryMuscles = source.primaryMuscles.distinct(),
        secondaryMuscles = source.secondaryMuscles.distinct() - source.primaryMuscles.toSet(),
        equipment = source.equipment?.trim()?.ifEmpty { null } ?: UNKNOWN_EQUIPMENT,
        level = source.level,
        category = source.category,
        force = source.force,
        mechanic = source.mechanic,
        instructions = source.instructions.map(String::trim).filter(String::isNotEmpty),
        images = source.images,
    )

    /** "Barbell Bench Press - Medium Grip" -> "barbell-bench-press-medium-grip"; "3/4 Sit-Up" -> "3-4-sit-up". */
    fun slugOf(name: String): String =
        name.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').ifEmpty { error("'$name' has no slug") }

    /**
     * The same dataset record always gets the same id (a name-based UUID, version 5, from its dataset id). So every
     * environment that imports the pinned dataset agrees on ids with the snapshot the apps bundle, and a phone that
     * seeded from the snapshot recognises the rows the server later changes.
     */
    fun idFor(sourceKey: String): UUID {
        val sha1 = MessageDigest.getInstance("SHA-1")
        sha1.update(
            ByteBuffer.allocate(UUID_BYTES).putLong(ID_NAMESPACE.mostSignificantBits)
                .putLong(ID_NAMESPACE.leastSignificantBits).array(),
        )
        val hash = sha1.digest("free-exercise-db:$sourceKey".toByteArray()).copyOf(UUID_BYTES)
        hash[VERSION_BYTE] = (hash[VERSION_BYTE].toInt() and LOW_NIBBLE or VERSION_5).toByte()
        hash[VARIANT_BYTE] = (hash[VARIANT_BYTE].toInt() and LOW_SIX_BITS or VARIANT_IETF).toByte()
        val buffer = ByteBuffer.wrap(hash)
        return UUID(buffer.long, buffer.long)
    }

    /** The library's body-part filter, from the main muscle; cardio and full-body lifts by category. */
    fun bodyPartOf(source: SourceExercise): String = when {
        source.category == "cardio" -> BodyPart.CARDIO
        source.category in FULL_BODY_CATEGORIES -> BodyPart.FULL_BODY
        else -> MUSCLE_BODY_PART[source.primaryMuscles.firstOrNull()] ?: BodyPart.FULL_BODY
    }

    /**
     * Push / pull / legs / core / cardio / full_body for programs and the coach. Upper-body moves follow the
     * dataset's `force` (a face pull works the shoulders but is a pull); without one, the muscle decides.
     * Stretches get no tag: they are not part of a push/pull/legs split.
     */
    fun pplTagOf(source: SourceExercise): String? {
        if (source.category == "stretching") return null
        return when (val part = bodyPartOf(source)) {
            BodyPart.LEGS, BodyPart.CORE, BodyPart.CARDIO, BodyPart.FULL_BODY -> part

            else -> when (source.force) {
                "push", "pull" -> source.force
                else -> if (source.primaryMuscles.firstOrNull() in PULL_MUSCLES) "pull" else "push"
            }
        }
    }

    fun extensionOf(image: String): String =
        image.substringAfterLast('.', "jpg").lowercase().filter { it in 'a'..'z' || it in '0'..'9' }.ifEmpty { "jpg" }

    private val FULL_BODY_CATEGORIES = setOf("olympic weightlifting", "strongman")

    private val PULL_MUSCLES = setOf("lats", "middle back", "lower back", "traps", "biceps", "forearms")

    private val MUSCLE_BODY_PART = mapOf(
        "chest" to BodyPart.CHEST,
        "lats" to BodyPart.BACK,
        "middle back" to BodyPart.BACK,
        "lower back" to BodyPart.BACK,
        "traps" to BodyPart.BACK,
        "shoulders" to BodyPart.SHOULDERS,
        "neck" to BodyPart.SHOULDERS,
        "biceps" to BodyPart.ARMS,
        "triceps" to BodyPart.ARMS,
        "forearms" to BodyPart.ARMS,
        "quadriceps" to BodyPart.LEGS,
        "hamstrings" to BodyPart.LEGS,
        "glutes" to BodyPart.LEGS,
        "calves" to BodyPart.LEGS,
        "adductors" to BodyPart.LEGS,
        "abductors" to BodyPart.LEGS,
        "abdominals" to BodyPart.CORE,
    )
}
