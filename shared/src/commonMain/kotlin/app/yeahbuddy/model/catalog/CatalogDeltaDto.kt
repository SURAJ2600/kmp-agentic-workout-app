// The catalog as GET /v1/catalog?since=N returns it (OpenAPI schemas `CatalogDelta`, `Exercise`, `Program`):
// every exercise and program published or hidden after version N. Shared by the server (which builds it) and the
// apps (which store it in their local catalog). Enum-like fields are plain Strings (constants below), so a value a
// newer server adds (a new body part, a new media kind) still decodes in an older app instead of crashing.
package app.yeahbuddy.model.catalog

import kotlinx.serialization.Serializable

@Serializable
data class CatalogDeltaDto(
    /** The latest catalog version; the app sends it back as `since` next time. */
    val version: Long,
    val exercises: List<ExerciseDto>,
    val programs: List<ProgramDto>,
)

@Serializable
data class ExerciseDto(
    val id: String,
    /** Stable key, e.g. "barbell-bench-press". */
    val slug: String,
    val name: String,
    /** One of [BodyPart]. */
    val bodyPart: String,
    val primaryMuscles: List<String>,
    /** e.g. "barbell", "dumbbell", "body only". */
    val equipment: String,
    /** One of [Level]. */
    val level: String,
    /** e.g. "strength", "stretching", "plyometrics". */
    val category: String,
    val defaultRestSeconds: Int,
    /** One of [CatalogStatus]. Hidden tells the app to remove the exercise from the library. */
    val status: String,
    /** Ordered by [ExerciseMediaDto.position]. */
    val media: List<ExerciseMediaDto>,
    /** push | pull | legs | core | cardio | full_body */
    val pplTag: String? = null,
    val secondaryMuscles: List<String> = emptyList(),
    /** push | pull | static */
    val force: String? = null,
    /** compound | isolation */
    val mechanic: String? = null,
    /** Calorie estimate factor. */
    val met: Double? = null,
    /** Ordered steps. */
    val instructions: List<String> = emptyList(),
    /** Joints/muscles at risk, e.g. "lower_back", "knee". */
    val contraindications: List<String> = emptyList(),
    /** Suggested swaps (exercise ids). */
    val alternativeIds: List<String> = emptyList(),
    val featured: Boolean = false,
)

@Serializable
data class ExerciseMediaDto(
    /** One of [MediaKind]. */
    val kind: String,
    /** Where to load it from right now (media base URL + [path]). */
    val url: String,
    val position: Int,
    /**
     * Relative media path, e.g. "exercises/barbell-row/0.jpg". Not in docs/6-openapi.yaml yet (additive): the app
     * stores the path and builds the URL from its own media base URL, so a CDN move doesn't strand cached rows.
     */
    val path: String? = null,
)

@Serializable
data class ProgramDto(
    val id: String,
    val slug: String,
    val name: String,
    /** push | pull | legs | upper | lower | full_body */
    val split: String,
    /** beginner | intermediate */
    val level: String,
    /** full_gym | home_dumbbells | bodyweight */
    val locationType: String,
    /** One of [CatalogStatus]. */
    val status: String,
    /** Ordered by [ProgramItemDto.position]. */
    val items: List<ProgramItemDto>,
    val description: String? = null,
)

@Serializable
data class ProgramItemDto(
    val exerciseId: String,
    val position: Int,
    /** 1–10. */
    val sets: Int,
    val repMin: Int,
    val repMax: Int,
    val restSeconds: Int? = null,
)

/** `Exercise.status` / `Program.status` as phones see them (drafts never leave the server). */
object CatalogStatus {
    const val PUBLISHED = "published"
    const val HIDDEN = "hidden"
}

/** `Exercise.bodyPart`: the library's body-part filter. */
object BodyPart {
    const val CHEST = "chest"
    const val BACK = "back"
    const val SHOULDERS = "shoulders"
    const val ARMS = "arms"
    const val LEGS = "legs"
    const val CORE = "core"
    const val FULL_BODY = "full_body"
    const val CARDIO = "cardio"
}

/** `Exercise.level`. */
object Level {
    const val BEGINNER = "beginner"
    const val INTERMEDIATE = "intermediate"
    const val EXPERT = "expert"
}

/** `Exercise.media[].kind`. */
object MediaKind {
    const val IMAGE = "image"
    const val VIDEO = "video"
}
