// Checks the model's propose_workout arguments and builds the plan card from VALIDATED values only (plan M10 §5 #3:
// the card never copies raw model JSON). Two steps, so the catalog is read once in between:
//   parse(argumentsJson)        -> ranges and shapes (docs/plans/M10-interfaces.md §5), or a short error for the model
//   build(plan, catalog, safety) -> every id must be a published exercise; names come from the catalog. Then, against
//                                  the user's injuries and gear (M11 S3b, ExerciseRisk + EquipmentRules):
//                                  * loads an injured area -> caution ("may load your knee") + the first safe
//                                    alternative when there is one (swapReason "injury", D25); none -> the row is
//                                    KEPT with the caution (Q2 = b);
//                                  * needs gear the user lacks -> the first safe alternative (swapReason "equipment",
//                                    "Swapped for one you have"); none -> dropped (listed in `removed`);
//                                  * every row dropped -> Invalid, so the model picks again.
//                                  A swap keeps the row's own id and name (+ cautionArea, "knee"); the phone shows
//                                  the alternative's name, "Safer swap for <name> (knee)", and Start uses it.
// The title and notes are shown on the card, never put in a prompt: flattened and capped, not HTML-escaped.
// estimatedMinutes = Σ sets × (average reps × 4 s + rest) / 60, rounded (rest = the exercise's default when null).
package app.yeahbuddy.server.companion.tools

import app.yeahbuddy.model.companion.CardStatus
import app.yeahbuddy.model.companion.PlanCardDto
import app.yeahbuddy.model.companion.PlanExerciseDto
import app.yeahbuddy.model.companion.SwapReason
import app.yeahbuddy.server.companion.context.PromptText
import app.yeahbuddy.server.companion.safety.ExerciseRisk
import app.yeahbuddy.server.companion.safety.PlanSafety
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import java.util.UUID
import kotlin.math.roundToInt

object PlanValidator {
    const val TITLE_MAX = 60
    const val NOTE_MAX = 120
    const val MAX_EXERCISES = 12
    val SETS = 1..10
    val REPS = 1..50
    val REST = 0..600
    private const val SECONDS_PER_REP = 4
    private const val SECONDS_PER_MINUTE = 60.0
    const val ALL_REMOVED =
        "every exercise needs equipment the user doesn't have; search again for exercises they can do"

    fun parse(argumentsJson: String): Parsed = try {
        Parsed.Ok(planOf(argumentsJson))
    } catch (e: BadArguments) {
        Parsed.Invalid(e.message)
    }

    private fun planOf(argumentsJson: String): PlanArgs {
        val args = try {
            Json.parseToJsonElement(argumentsJson) as? JsonObject
        } catch (_: SerializationException) {
            null
        } ?: bad("arguments must be a JSON object")
        val title = (args["title"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()
            ?.takeIf { it.length in 1..TITLE_MAX } ?: bad("title must be 1..$TITLE_MAX characters")
        val rows = (args["exercises"] as? JsonArray)?.takeIf { it.size in 1..MAX_EXERCISES }
            ?: bad("exercises must be a list of 1..$MAX_EXERCISES items")
        return PlanArgs(title, rows.mapIndexed { i, row -> row(i, row) })
    }

    fun build(plan: PlanArgs, catalog: Map<UUID, CatalogExercise>, safety: PlanSafety = PlanSafety.NONE): Built {
        val unknown = plan.exercises.firstOrNull { it.exerciseId !in catalog }
        if (unknown !=
            null
        ) {
            return Built.Invalid("exerciseId ${unknown.exerciseId} is not in the library; search again")
        }
        // In plan order: an alternative picked for an earlier row isn't picked again (QA: Calf Press twice).
        val picked = mutableSetOf<UUID>()
        val taken = Taken(planIds = plan.exercises.map { it.exerciseId }.toSet(), picked = picked)
        val checked = plan.exercises.map { row ->
            check(row, catalog.getValue(row.exerciseId), catalog, taken, safety)
                .also { it.dto?.alternativeExerciseId?.let { id -> picked += UUID.fromString(id) } }
        }
        return if (checked.all { it.dto == null }) Built.Invalid(ALL_REMOVED) else built(plan.title, checked, catalog)
    }

    private fun built(title: String, checked: List<Checked>, catalog: Map<UUID, CatalogExercise>): Built.Ok {
        val kept = checked.filter { it.dto != null }
        val card = PlanCardDto(
            id = "", // set when the card is saved
            title = PromptText.display(title, TITLE_MAX),
            status = CardStatus.PROPOSED,
            estimatedMinutes = minutes(kept.map { it.row }, catalog),
            exercises = kept.mapNotNull { it.dto },
        )
        return Built.Ok(
            card = card,
            cautions = card.exercises.mapNotNull { row -> row.caution?.let { "${row.name} $it" } },
            swapped = kept.mapNotNull { it.swap },
            removed = checked.mapNotNull { it.removed },
        )
    }

    /**
     * One row against the user's safety: gear they lack -> the first safe alternative ("equipment" swap) or dropped;
     * an injured area -> caution, plus the first safe alternative ("injury" swap) when there is one (Q2 = b: kept).
     */
    private fun check(
        row: PlanRow,
        exercise: CatalogExercise,
        catalog: Map<UUID, CatalogExercise>,
        taken: Taken,
        safety: PlanSafety,
    ): Checked {
        val area = ExerciseRisk.clashes(exercise, safety.injured).takeIf { it.isNotEmpty() }
            ?.joinToString(" and ") { it.replace('_', ' ') }
        val caution = area?.let { "may load your $it" }
        val gearOk = safety.gear.allows(exercise.equipment)
        val alternative = if (caution == null && gearOk) null else safeAlternative(exercise, catalog, taken, safety)
        if (!gearOk && alternative == null) {
            return Checked(row, null, null, Removed(exercise.name, SwapReason.EQUIPMENT))
        }
        val reason = alternative?.let { if (gearOk) SwapReason.INJURY else SwapReason.EQUIPMENT }
        val dto = PlanExerciseDto(
            exerciseId = exercise.id.toString(),
            name = exercise.name,
            sets = row.sets,
            repMin = row.repMin,
            repMax = row.repMax,
            restSeconds = row.restSeconds,
            note = row.note,
            caution = caution,
            alternativeExerciseId = alternative?.id?.toString(),
            alternativeName = alternative?.name,
            swapReason = reason,
            cautionArea = area,
        )
        val swap = alternative?.let { Swap(exercise.name, it.name, checkNotNull(reason)) }
        return Checked(row, dto, swap, null)
    }

    /**
     * The admin's first safe alternative, else (C1: the catalog has none) the best safe published exercise of the
     * same body part that isn't already in the plan: sharing a primary muscle first, then featured, then by name.
     * Safe = no injured area and gear the user has. Never one an earlier row was already swapped to.
     */
    private fun safeAlternative(
        exercise: CatalogExercise,
        catalog: Map<UUID, CatalogExercise>,
        taken: Taken,
        safety: PlanSafety,
    ): CatalogExercise? {
        fun safe(it: CatalogExercise) = it.id != exercise.id && it.id !in taken.picked &&
            safety.gear.allows(it.equipment) && ExerciseRisk.clashes(it, safety.injured).isEmpty()
        return exercise.alternativeIds.mapNotNull(catalog::get).firstOrNull(::safe)
            ?: catalog.values
                .filter { it.bodyPart == exercise.bodyPart && it.id !in taken.planIds && safe(it) }
                .sortedWith(
                    compareByDescending<CatalogExercise> { it.primaryMuscles.any(exercise.primaryMuscles::contains) }
                        .thenByDescending { it.featured }
                        .thenBy { it.name },
                )
                .firstOrNull()
    }

    private fun minutes(rows: List<PlanRow>, catalog: Map<UUID, CatalogExercise>): Int = (
        rows.sumOf { row ->
            val rest = row.restSeconds ?: catalog.getValue(row.exerciseId).defaultRestSeconds
            row.sets * ((row.repMin + row.repMax) / 2.0 * SECONDS_PER_REP + rest)
        } / SECONDS_PER_MINUTE
        ).roundToInt()

    private fun row(i: Int, row: JsonElement): PlanRow {
        fun badField(message: String): Nothing = bad("exercises[$i].$message")
        val obj = row as? JsonObject ?: badField("must be an object")
        val id = (obj["exerciseId"] as? JsonPrimitive)?.takeIf { it.isString }?.content
            ?.let { runCatching { UUID.fromString(it) }.getOrNull() }
            ?: badField("exerciseId must be an id from search_exercises")
        val sets = int(obj, "sets")?.takeIf { it in SETS } ?: badField("sets must be $SETS")
        val repMin = int(obj, "repMin")?.takeIf { it in REPS } ?: badField("repMin must be $REPS")
        val repMax =
            int(obj, "repMax")?.takeIf { it in repMin..REPS.last } ?: badField("repMax must be repMin..${REPS.last}")
        val restSeconds = if (obj["restSeconds"].isNullOrJsonNull()) {
            null
        } else {
            int(obj, "restSeconds")?.takeIf { it in REST } ?: badField("restSeconds must be $REST or null")
        }
        val note = if (obj["note"].isNullOrJsonNull()) {
            null
        } else {
            val text = (obj["note"] as? JsonPrimitive)?.takeIf { it.isString && it.content.length <= NOTE_MAX }?.content
                ?: badField("note must be text of at most $NOTE_MAX characters or null")
            PromptText.display(text, NOTE_MAX).ifEmpty { null }
        }
        return PlanRow(id, sets, repMin, repMax, restSeconds, note)
    }

    /** The plan's own exercises, and the alternatives earlier rows were swapped to. */
    private data class Taken(val planIds: Set<UUID>, val picked: Set<UUID>)

    /** A checked row: [dto] null = dropped ([removed] says why). */
    private data class Checked(val row: PlanRow, val dto: PlanExerciseDto?, val swap: Swap?, val removed: Removed?)

    /** propose_workout's "swapped" item: [reason] is a SwapReason. */
    data class Swap(val from: String, val to: String, val reason: String)

    /** propose_workout's "removed" item (gear clashes only, Q2 = b). */
    data class Removed(val name: String, val reason: String)

    private fun JsonElement?.isNullOrJsonNull() = this == null || this is JsonNull

    private class BadArguments(override val message: String) : Exception(message)

    private fun bad(message: String): Nothing = throw BadArguments(message)

    /** A whole number (3 or 3.0, not "3"). */
    private fun int(obj: JsonObject, key: String): Int? = (obj[key] as? JsonPrimitive)?.takeIf { !it.isString }?.let {
        it.intOrNull ?: it.content.toDoubleOrNull()?.takeIf { d -> d % 1.0 == 0.0 }?.toInt()
    }

    sealed interface Parsed {
        data class Ok(val plan: PlanArgs) : Parsed
        data class Invalid(val message: String) : Parsed
    }

    sealed interface Built {
        /**
         * [card] has no id yet; [cautions] are short lines for the model ("Back squat may load your knee");
         * [swapped] rows the card swaps (Start uses the alternative); [removed] rows dropped for missing gear.
         */
        data class Ok(
            val card: PlanCardDto,
            val cautions: List<String>,
            val swapped: List<Swap> = emptyList(),
            val removed: List<Removed> = emptyList(),
        ) : Built
        data class Invalid(val message: String) : Built
    }
}

data class PlanArgs(val title: String, val exercises: List<PlanRow>)

data class PlanRow(
    val exerciseId: UUID,
    val sets: Int,
    val repMin: Int,
    val repMax: Int,
    val restSeconds: Int?,
    val note: String?,
)
