// Small catalog DTOs for the catalog tests: one builder with defaults, so each test names only what it cares about.
package app.yeahbuddy.testing

import app.yeahbuddy.model.catalog.CatalogDeltaDto
import app.yeahbuddy.model.catalog.CatalogStatus
import app.yeahbuddy.model.catalog.ExerciseDto
import app.yeahbuddy.model.catalog.ExerciseMediaDto
import app.yeahbuddy.model.catalog.MediaKind
import app.yeahbuddy.model.catalog.ProgramDto
import app.yeahbuddy.model.catalog.ProgramItemDto
import kotlinx.serialization.json.Json

object CatalogFixtures {

    fun exercise(
        id: String,
        name: String = "Exercise $id",
        bodyPart: String = "back",
        equipment: String = "barbell",
        level: String = "beginner",
        category: String = "strength",
        status: String = CatalogStatus.PUBLISHED,
        featured: Boolean = false,
        primaryMuscles: List<String> = listOf("lats"),
        secondaryMuscles: List<String> = emptyList(),
        instructions: List<String> = listOf("Step one.", "Step two."),
        imagePaths: List<String> = listOf("exercises/$id/0.jpg"),
        pplTag: String? = "pull",
    ) = ExerciseDto(
        id = id,
        slug = id,
        name = name,
        bodyPart = bodyPart,
        primaryMuscles = primaryMuscles,
        equipment = equipment,
        level = level,
        category = category,
        defaultRestSeconds = 90,
        status = status,
        media = imagePaths.mapIndexed { i, path ->
            ExerciseMediaDto(kind = MediaKind.IMAGE, url = "http://server/media/$path", position = i, path = path)
        },
        pplTag = pplTag,
        secondaryMuscles = secondaryMuscles,
        instructions = instructions,
        featured = featured,
    )

    fun program(id: String, exerciseIds: List<String>) = ProgramDto(
        id = id,
        slug = id,
        name = "Program $id",
        split = "pull",
        level = "beginner",
        locationType = "full_gym",
        status = CatalogStatus.PUBLISHED,
        items = exerciseIds.mapIndexed { i, e -> ProgramItemDto(e, position = i, sets = 3, repMin = 8, repMax = 12) },
    )

    fun delta(version: Long, vararg exercises: ExerciseDto, programs: List<ProgramDto> = emptyList()) =
        CatalogDeltaDto(version = version, exercises = exercises.toList(), programs = programs)

    fun json(delta: CatalogDeltaDto): String = Json.encodeToString(CatalogDeltaDto.serializer(), delta)
}
