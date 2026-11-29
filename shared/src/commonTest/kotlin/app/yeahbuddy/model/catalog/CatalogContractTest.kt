// Contract test: the hand-written catalog DTOs (built by the server, stored by the apps) must match the OpenAPI
// schemas `CatalogDelta`, `Exercise` and `Program` (generated into app.yeahbuddy.model.api). Like the other contract
// tests we go through JSON both ways with strict settings, so a renamed, missing or extra field fails. The one
// known extra is `media[].path` (additive, not in the YAML yet), which is checked and then removed explicitly.
package app.yeahbuddy.model.catalog

import app.yeahbuddy.model.api.CatalogDelta
import app.yeahbuddy.model.api.Exercise
import app.yeahbuddy.model.api.ExerciseMediaInner
import app.yeahbuddy.model.api.Program
import app.yeahbuddy.model.api.ProgramItemsInner
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals

class CatalogContractTest {

    // Strict: unknown keys fail decoding, and default values are still written out.
    private val strict = Json { encodeDefaults = true }

    // What the app's ApiClient uses.
    private val app = Json { ignoreUnknownKeys = true }

    private val exerciseId = "0193a1b2-0000-7000-8000-000000000001"
    private val swapId = "0193a1b2-0000-7000-8000-000000000002"
    private val programId = "0193a1b2-0000-7000-8000-0000000000a1"
    private val url = "http://10.0.2.2:8080/media/exercises/barbell-row/0.jpg"

    @Test
    fun given_contractCatalogDelta_when_decodedAsDto_then_everyFieldArrives() {
        val decoded = strict.decodeFromString<CatalogDeltaDto>(strict.encodeToString(fullContractDelta()))

        assertEquals(fullDto(path = null), decoded)
    }

    @Test
    fun given_dto_when_decodedAsContract_then_everyFieldArrives_andOnlyPathIsExtra() {
        val encoded = strict.encodeToJsonElement(
            CatalogDeltaDto.serializer(),
            fullDto(path = "exercises/barbell-row/0.jpg"),
        )
        val exercises = encoded.jsonObject.getValue("exercises").jsonArray
        assertEquals(
            JsonPrimitive("exercises/barbell-row/0.jpg"),
            exercises[0].jsonObject.getValue("media").jsonArray[0].jsonObject["path"],
        )

        val withoutPath = JsonObject(
            encoded.jsonObject + (
                "exercises" to JsonArray(
                    exercises.map { exercise ->
                        val media = exercise.jsonObject.getValue("media").jsonArray
                        JsonObject(
                            exercise.jsonObject +
                                ("media" to JsonArray(media.map { JsonObject(it.jsonObject - "path") })),
                        )
                    },
                )
                ),
        )

        assertEquals(fullContractDelta(), strict.decodeFromJsonElement(CatalogDelta.serializer(), withoutPath))
    }

    @Test
    fun given_onlyRequiredFields_when_decoded_then_optionalOnesGetDefaults() {
        val body = """
            {"version":3,"programs":[],"exercises":[{"id":"e","slug":"plank","name":"Plank","bodyPart":"core",
             "primaryMuscles":["abdominals"],"equipment":"body only","level":"beginner","category":"strength",
             "defaultRestSeconds":60,"status":"published","media":[]}]}
        """.trimIndent()

        val exercise = strict.decodeFromString<CatalogDeltaDto>(body).exercises.single()

        assertEquals(emptyList(), exercise.instructions)
        assertEquals(emptyList(), exercise.secondaryMuscles)
        assertEquals(emptyList(), exercise.alternativeIds)
        assertEquals(false, exercise.featured)
        assertEquals(null, exercise.pplTag)
        assertEquals(null, exercise.met)
    }

    @Test
    fun given_unknownFieldsAndEnumValues_when_decodedByTheApp_then_theyArriveAsStrings_insteadOfCrashing() {
        // A newer server could add fields, a body part, a status or a media kind this app version has never seen.
        val body = """
            {"version":9,"nextHint":"x","programs":[{"id":"p","slug":"s","name":"N","split":"arms",
              "level":"expert","locationType":"park","status":"archived","coachNote":"new","items":[
                {"exerciseId":"e","position":0,"sets":3,"repMin":8,"repMax":12,"tempo":"3-1-1"}]}],
             "exercises":[{"id":"e","slug":"s","name":"N","bodyPart":"neck","primaryMuscles":[],
              "equipment":"sled","level":"elite","category":"strongman","defaultRestSeconds":90,"status":"archived",
              "videoUrl":"v","media":[{"kind":"gif","url":"u","position":0,"blurHash":"LKO2"}]}]}
        """.trimIndent()

        val delta = app.decodeFromString<CatalogDeltaDto>(body)

        val exercise = delta.exercises.single()
        assertEquals("neck", exercise.bodyPart)
        assertEquals("elite", exercise.level)
        assertEquals("archived", exercise.status)
        assertEquals("gif", exercise.media.single().kind)
        val program = delta.programs.single()
        assertEquals("arms", program.split)
        assertEquals("park", program.locationType)
        assertEquals(12, program.items.single().repMax)
    }

    private fun fullContractDelta() = CatalogDelta(
        version = 9_000_000_000L,
        exercises = listOf(
            Exercise(
                id = exerciseId,
                slug = "barbell-row",
                name = "Barbell row",
                bodyPart = "back",
                primaryMuscles = listOf("middle back", "lats"),
                equipment = "barbell",
                level = Exercise.Level.intermediate,
                category = "strength",
                defaultRestSeconds = 120,
                status = Exercise.Status.hidden,
                media = listOf(ExerciseMediaInner(ExerciseMediaInner.Kind.image, url, position = 0)),
                pplTag = Exercise.PplTag.pull,
                secondaryMuscles = listOf("biceps"),
                force = Exercise.Force.pull,
                mechanic = Exercise.Mechanic.compound,
                met = 5.5,
                instructions = listOf("Hinge at the hips.", "Pull the bar to your belly."),
                contraindications = listOf("lower_back"),
                alternativeIds = listOf(swapId),
                featured = true,
            ),
        ),
        programs = listOf(
            Program(
                id = programId,
                slug = "pull-beginner-gym",
                name = "Pull day",
                split = Program.Split.pull,
                level = Program.Level.beginner,
                locationType = Program.LocationType.full_gym,
                status = Program.Status.published,
                items = listOf(ProgramItemsInner(exerciseId, 0, sets = 3, repMin = 8, repMax = 12, restSeconds = 90)),
                description = "Back and biceps.",
            ),
        ),
    )

    private fun fullDto(path: String?) = CatalogDeltaDto(
        version = 9_000_000_000L,
        exercises = listOf(
            ExerciseDto(
                id = exerciseId,
                slug = "barbell-row",
                name = "Barbell row",
                bodyPart = BodyPart.BACK,
                primaryMuscles = listOf("middle back", "lats"),
                equipment = "barbell",
                level = Level.INTERMEDIATE,
                category = "strength",
                defaultRestSeconds = 120,
                status = CatalogStatus.HIDDEN,
                media = listOf(ExerciseMediaDto(MediaKind.IMAGE, url, position = 0, path = path)),
                pplTag = "pull",
                secondaryMuscles = listOf("biceps"),
                force = "pull",
                mechanic = "compound",
                met = 5.5,
                instructions = listOf("Hinge at the hips.", "Pull the bar to your belly."),
                contraindications = listOf("lower_back"),
                alternativeIds = listOf(swapId),
                featured = true,
            ),
        ),
        programs = listOf(
            ProgramDto(
                id = programId,
                slug = "pull-beginner-gym",
                name = "Pull day",
                split = "pull",
                level = "beginner",
                locationType = "full_gym",
                status = CatalogStatus.PUBLISHED,
                items = listOf(ProgramItemDto(exerciseId, 0, sets = 3, repMin = 8, repMax = 12, restSeconds = 90)),
                description = "Back and biceps.",
            ),
        ),
    )
}
