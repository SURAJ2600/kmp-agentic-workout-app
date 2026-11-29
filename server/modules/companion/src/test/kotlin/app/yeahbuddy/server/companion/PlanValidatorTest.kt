// propose_workout's check (docs/plans/M10-interfaces.md §5): argument ranges, library ids only, the injury caution
// with a safe alternative, and the minutes our code computes. The card is built from validated values only.
// M11 S3b: risk areas worked out in code, gear (swap or drop), alternatives found in code (Q2 = b: an injury clash
// with no safe alternative is kept with its caution; only gear clashes are dropped).
package app.yeahbuddy.server.companion

import app.yeahbuddy.model.companion.CardStatus
import app.yeahbuddy.model.companion.SwapReason
import app.yeahbuddy.server.companion.safety.EquipmentAccess
import app.yeahbuddy.server.companion.safety.PlanSafety
import app.yeahbuddy.server.companion.tools.CatalogExercise
import app.yeahbuddy.server.companion.tools.PlanValidator
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

class PlanValidatorTest {
    private val squat = exercise("Back squat", listOf("knee", "lower_back"), rest = 120)
    private val boxSquat = exercise("Box squat", listOf("knee")) // also loads the knee: not a safe swap
    private val legPress = exercise("Leg press", emptyList())
    private val bench = exercise("Bench press", listOf("shoulder"))
    private val catalog = listOf(
        squat.copy(alternativeIds = listOf(boxSquat.id, legPress.id)),
        boxSquat,
        legPress,
        bench,
    )
        .associateBy { it.id }

    private fun exercise(name: String, contra: List<String>, rest: Int = 90) =
        CatalogExercise(UUID.randomUUID(), name, "barbell", listOf("quads"), contra, emptyList(), rest)

    private fun row(id: Any, sets: Any = 3, repMin: Any = 8, repMax: Any = 12, rest: Any? = 90, note: Any? = null) =
        """{"exerciseId":${json(id)},"sets":$sets,"repMin":$repMin,"repMax":$repMax,"restSeconds":${json(rest)},""" +
            """"note":${json(note)}}"""

    private fun json(value: Any?) = when (value) {
        null -> "null"
        is String -> "\"$value\""
        is UUID -> "\"$value\""
        else -> value.toString()
    }

    private fun args(vararg rows: String, title: String = "Leg day") =
        """{"title":"$title","exercises":[${rows.joinToString(",")}]}"""

    private fun invalid(argumentsJson: String): String =
        assertIs<PlanValidator.Parsed.Invalid>(PlanValidator.parse(argumentsJson), argumentsJson).message

    private fun build(
        argumentsJson: String,
        injuries: Set<String> = emptySet(),
        catalog: Map<UUID, CatalogExercise> = this.catalog,
        gear: EquipmentAccess = EquipmentAccess.ANY,
    ) = PlanValidator.build(
        assertIs<PlanValidator.Parsed.Ok>(PlanValidator.parse(argumentsJson)).plan,
        catalog,
        PlanSafety(injuries, gear),
    )

    // Real catalog rows (no contraindications, no alternatives: C1), so only the code rules decide.
    private fun real(
        name: String,
        primary: String,
        equipment: String,
        bodyPart: String = "legs",
        featured: Boolean = false,
    ) = CatalogExercise(
        id = UUID.randomUUID(),
        name = name,
        equipment = equipment,
        primaryMuscles = listOf(primary),
        contraindications = emptyList(),
        alternativeIds = emptyList(),
        defaultRestSeconds = 60,
        bodyPart = bodyPart,
        featured = featured,
    )

    private val barbellSquat = real("Barbell Squat", "quadriceps", "barbell")
    private val bodyweightSquat = real("Bodyweight Squat", "quadriceps", "body only")
    private val legExtension = real("Leg Extensions", "quadriceps", "machine")
    private val bridge = real("Butt Lift (Bridge)", "glutes", "body only")
    private val hipThrust = real("Barbell Hip Thrust", "glutes", "barbell", featured = true)
    private val pushups = real("Pushups", "chest", "body only", bodyPart = "chest")
    private val bodyweight = EquipmentAccess(setOf("body only"))

    private fun catalogOf(vararg exercises: CatalogExercise) = exercises.associateBy { it.id }

    @Test
    fun given_outOfRangeOrWrongTypes_when_parsed_then_shortErrorForTheModel() {
        val id = legPress.id
        assertEquals("arguments must be a JSON object", invalid("[1]"))
        assertEquals("arguments must be a JSON object", invalid("not json"))
        assertEquals("title must be 1..60 characters", invalid(args(row(id), title = "")))
        assertEquals("title must be 1..60 characters", invalid(args(row(id), title = "x".repeat(61))))
        assertEquals("exercises must be a list of 1..12 items", invalid("""{"title":"A","exercises":[]}"""))
        assertEquals("exercises must be a list of 1..12 items", invalid(args(*Array(13) { row(id) })))
        assertEquals("exercises[0].exerciseId must be an id from search_exercises", invalid(args(row("squat"))))
        assertEquals("exercises[1].sets must be 1..10", invalid(args(row(id), row(id, sets = 99))))
        assertEquals("exercises[0].sets must be 1..10", invalid(args(row(id, sets = 0))))
        assertEquals("exercises[0].sets must be 1..10", invalid(args(row(id, sets = "\"3\""))))
        assertEquals("exercises[0].sets must be 1..10", invalid(args(row(id, sets = 2.5))))
        assertEquals("exercises[0].repMin must be 1..50", invalid(args(row(id, repMin = 0))))
        assertEquals("exercises[0].repMax must be repMin..50", invalid(args(row(id, repMin = 10, repMax = 8))))
        assertEquals("exercises[0].repMax must be repMin..50", invalid(args(row(id, repMax = 51))))
        assertEquals("exercises[0].restSeconds must be 0..600 or null", invalid(args(row(id, rest = 601))))
        assertEquals(
            "exercises[0].note must be text of at most 120 characters or null",
            invalid(args(row(id, note = "n".repeat(121)))),
        )
    }

    @Test
    fun given_unknownOrUnpublishedId_when_built_then_searchAgainError() {
        val unknown = UUID.randomUUID()

        val result = build(args(row(legPress.id), row(unknown)))

        assertEquals(
            "exerciseId $unknown is not in the library; search again",
            assertIs<PlanValidator.Built.Invalid>(result).message,
        )
    }

    @Test
    fun given_validPlan_when_built_then_cardFromCatalogNamesAndComputedMinutes() {
        val result = assertIs<PlanValidator.Built.Ok>(
            build(
                args(
                    row(legPress.id, sets = 3, repMin = 8, repMax = 12, rest = 90, note = "Slow\n<b>down</b>"),
                    row(bench.id, sets = 4, repMin = 5, repMax = 5, rest = null),
                ),
            ),
        )
        val card = result.card

        assertEquals("Leg day", card.title)
        assertEquals(CardStatus.PROPOSED, card.status)
        assertEquals(listOf("Leg press", "Bench press"), card.exercises.map { it.name })
        assertEquals("Slow <b>down</b>", card.exercises[0].note) // flattened for display, not HTML-escaped
        assertNull(card.exercises[1].restSeconds) // kept as the model sent it; minutes use the default rest
        // 3 × (10 × 4 + 90) = 390 s; 4 × (5 × 4 + 90 default) = 440 s; 830 s / 60 = 13.8 → 14
        assertEquals(14, card.estimatedMinutes)
        assertEquals(emptyList(), result.cautions)
    }

    @Test
    fun given_titleAndNoteWithMarkupAndControlChars_when_built_then_shownAsTyped_flattenedAndCapped() {
        val tail = "x".repeat(PlanValidator.NOTE_MAX - 12) // a note of exactly NOTE_MAX characters
        val card = assertIs<PlanValidator.Built.Ok>(
            build(args(row(bench.id, note = "Tempo 3<1>1\\u0007$tail"), title = "Push & <pull>\\u0000day")),
        ).card

        assertEquals("Push & <pull> day", card.title)
        assertEquals("Tempo 3<1>1 $tail", card.exercises[0].note) // whole: escaping no longer pushes it past the cap
    }

    @Test
    fun given_kneeInjury_when_planHasSquat_then_cautionAndFirstSafeAlternative() {
        val result = assertIs<PlanValidator.Built.Ok>(build(args(row(squat.id), row(bench.id)), setOf("knee", "left")))

        val squatRow = result.card.exercises[0]
        assertEquals("may load your knee", squatRow.caution)
        assertEquals(legPress.id.toString(), squatRow.alternativeExerciseId) // box squat skipped: also the knee
        assertEquals("Leg press", squatRow.alternativeName)
        assertNull(result.card.exercises[1].caution)
        assertEquals(listOf("Back squat may load your knee"), result.cautions)
    }

    @Test
    fun given_twoInjuriesAndNoSafeAlternative_when_built_then_bothNamedAndNoAlternative() {
        val noSafeOne = catalog - legPress.id - bench.id // nothing else in the library that spares the knee
        val result = assertIs<PlanValidator.Built.Ok>(
            build(args(row(boxSquat.id)), setOf("knee", "lower_back"), noSafeOne),
        )

        assertEquals("may load your knee", result.card.exercises[0].caution)
        assertNull(result.card.exercises[0].alternativeExerciseId)
        assertNull(result.card.exercises[0].alternativeName)

        val both = assertIs<PlanValidator.Built.Ok>(build(args(row(squat.id)), setOf("knee", "lower_back"), noSafeOne))
        assertEquals("may load your knee and lower back", both.card.exercises[0].caution)
        assertEquals("knee and lower back", both.card.exercises[0].cautionArea) // the phone's "Safer swap for … (…)"
    }

    @Test
    fun given_kneeInjury_andNoAdminAlternatives_when_built_then_swappedForASafeOneOfTheSameBodyPart() {
        val library = catalogOf(barbellSquat, legExtension, bridge, hipThrust, pushups)

        val result = assertIs<PlanValidator.Built.Ok>(
            build(args(row(barbellSquat.id), row(hipThrust.id)), setOf("knee"), library),
        )

        val squatRow = result.card.exercises[0]
        assertEquals(barbellSquat.id.toString(), squatRow.exerciseId) // the row stays; Start uses the swap (D25)
        assertEquals("may load your knee", squatRow.caution)
        assertEquals(bridge.id.toString(), squatRow.alternativeExerciseId) // hip thrust is already in the plan
        assertEquals("knee", squatRow.cautionArea)
        assertNull(result.card.exercises[1].cautionArea)
        assertEquals("Butt Lift (Bridge)", squatRow.alternativeName)
        assertEquals(SwapReason.INJURY, squatRow.swapReason)
        assertNull(result.card.exercises[1].swapReason)
        assertEquals(listOf(PlanValidator.Swap("Barbell Squat", "Butt Lift (Bridge)", "injury")), result.swapped)
        assertEquals(listOf("Barbell Squat may load your knee"), result.cautions)
        assertEquals(emptyList(), result.removed)
    }

    @Test
    fun given_twoKneeRows_when_built_then_eachSwappedForADifferentExercise_orKeptWhenNoOtherIsSafe() {
        val lunge = real("Barbell Lunge", "quadriceps", "barbell")
        val calfPress = real("Calf Press", "calves", "machine")
        val plan = args(row(barbellSquat.id), row(lunge.id))

        val two = assertIs<PlanValidator.Built.Ok>(
            build(plan, setOf("knee"), catalogOf(barbellSquat, lunge, bridge, calfPress, pushups)),
        )
        assertEquals(
            listOf(bridge.id.toString(), calfPress.id.toString()), // QA: both rows got the same swap (Calf Press ×2)
            two.card.exercises.map { it.alternativeExerciseId },
        )

        val one = assertIs<PlanValidator.Built.Ok>(
            build(plan, setOf("knee"), catalogOf(barbellSquat, lunge, bridge, pushups)),
        )
        val (first, second) = one.card.exercises
        assertEquals(bridge.id.toString(), first.alternativeExerciseId)
        assertNull(second.alternativeExerciseId) // Q2 = b: kept with its caution, not a second bridge
        assertEquals("may load your knee", second.caution)
        assertEquals(listOf(PlanValidator.Swap("Barbell Squat", "Butt Lift (Bridge)", "injury")), one.swapped)
    }

    @Test
    fun given_kneeInjury_andNoSafeAlternative_when_built_then_rowKeptWithCaution() {
        val library = catalogOf(barbellSquat, legExtension, pushups) // every legs option loads the knee

        val result = assertIs<PlanValidator.Built.Ok>(build(args(row(barbellSquat.id)), setOf("knee"), library))

        val kept = result.card.exercises.single()
        assertEquals("Barbell Squat", kept.name)
        assertEquals("may load your knee", kept.caution)
        assertNull(kept.alternativeExerciseId)
        assertNull(kept.swapReason)
        assertEquals(emptyList(), result.swapped)
        assertEquals(emptyList(), result.removed)
    }

    @Test
    fun given_bodyweightOnly_when_planNeedsABarbell_then_swappedForOneTheyHave_sharingTheMuscleFirst() {
        val library = catalogOf(barbellSquat, bridge, bodyweightSquat, pushups)

        val result = assertIs<PlanValidator.Built.Ok>(
            build(args(row(barbellSquat.id)), catalog = library, gear = bodyweight),
        )

        val swapped = result.card.exercises.single()
        assertNull(swapped.caution) // no injury: nothing to be careful about
        assertEquals(bodyweightSquat.id.toString(), swapped.alternativeExerciseId) // quadriceps, like the squat
        assertEquals(SwapReason.EQUIPMENT, swapped.swapReason)
        assertEquals(listOf(PlanValidator.Swap("Barbell Squat", "Bodyweight Squat", "equipment")), result.swapped)
        assertEquals(emptyList(), result.cautions)
    }

    @Test
    fun given_gearMissing_andNoAlternative_when_built_then_rowDropped_andListedAsRemoved() {
        val library = catalogOf(barbellSquat, legExtension, pushups) // no legs exercise without gear

        val result = assertIs<PlanValidator.Built.Ok>(
            build(args(row(barbellSquat.id), row(pushups.id, rest = 60)), catalog = library, gear = bodyweight),
        )

        assertEquals(listOf("Pushups"), result.card.exercises.map { it.name })
        assertEquals(listOf(PlanValidator.Removed("Barbell Squat", "equipment")), result.removed)
        assertEquals(5, result.card.estimatedMinutes) // 3 × (10 × 4 + 60) = 300 s: the dropped row doesn't count
    }

    @Test
    fun given_gearMissing_andInjured_when_onlyAlternativeLoadsTheInjury_then_dropped() {
        val library = catalogOf(barbellSquat, bodyweightSquat, pushups)

        val result = build(args(row(barbellSquat.id)), setOf("knee"), library, bodyweight)

        assertEquals(PlanValidator.ALL_REMOVED, assertIs<PlanValidator.Built.Invalid>(result).message)
    }

    @Test
    fun given_everyRowNeedsMissingGear_when_built_then_invalidSoTheModelPicksAgain() {
        val library = catalogOf(barbellSquat, legExtension, hipThrust)

        val result = build(args(row(barbellSquat.id), row(hipThrust.id)), catalog = library, gear = bodyweight)

        assertEquals(PlanValidator.ALL_REMOVED, assertIs<PlanValidator.Built.Invalid>(result).message)
    }
}
