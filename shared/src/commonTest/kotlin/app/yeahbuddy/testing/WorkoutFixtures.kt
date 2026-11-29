// Building blocks for the workout tests: a clock tests move by hand (or that follows the coroutine test scheduler's
// virtual time), predictable ids, a units source tests can switch, and catalog rows with defaults.
package app.yeahbuddy.testing

import app.yeahbuddy.core.IdGenerator
import app.yeahbuddy.db.Catalog_exercise
import app.yeahbuddy.db.Catalog_program
import app.yeahbuddy.db.Catalog_program_item
import app.yeahbuddy.units.UnitsSource
import app.yeahbuddy.units.WeightUnit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlin.time.Clock
import kotlin.time.Instant

/** Now = [startMs] + what [advance] added + the [scheduler]'s virtual time (when given). */
class TestClock(private val startMs: Long = START_MS, private val scheduler: TestCoroutineScheduler? = null) : Clock {
    private var offsetMs = 0L

    fun advance(ms: Long) {
        offsetMs += ms
    }

    fun nowMs(): Long = startMs + offsetMs + (scheduler?.currentTime ?: 0L)

    override fun now(): Instant = Instant.fromEpochMilliseconds(nowMs())

    companion object {
        const val START_MS = 1_800_000_000_000L // 2027-01-15, a fixed UTC instant
    }
}

/** "id-1", "id-2", …; [repeatNext] makes the next id a copy of an earlier one (to force a primary-key failure). */
class SequentialIds(private val prefix: String = "id") : IdGenerator {
    private var n = 0
    var repeatNext: String? = null

    override fun newId(): String = repeatNext?.also { repeatNext = null } ?: "$prefix-${++n}"
}

class TestUnits(unit: WeightUnit = WeightUnit.KG) : UnitsSource {
    override val unit = MutableStateFlow(unit)
}

object WorkoutFixtures {
    const val MINUTE_MS = 60_000L
    const val HOUR_MS = 60 * MINUTE_MS

    fun exercise(
        id: String,
        name: String = "Exercise $id",
        bodyPart: String = "chest",
        primaryMuscles: List<String> = listOf("chest"),
        category: String = "strength",
        force: String? = "push",
        mechanic: String? = "compound",
        met: Double? = null,
        split: String? = "push",
        hidden: Boolean = false,
        equipment: String = "barbell",
    ) = Catalog_exercise(
        id = id,
        slug = id,
        name = name,
        search_text = name.lowercase(),
        body_part = bodyPart,
        primary_muscles = primaryMuscles.joinToString(",", "[", "]") { "\"$it\"" },
        secondary_muscles = "[]",
        equipment = equipment,
        level = "beginner",
        category = category,
        ppl_tag = split,
        force = force,
        mechanic = mechanic,
        met = met,
        default_rest_seconds = 90,
        instructions = "[]",
        contraindications = "[]",
        alternative_ids = "[]",
        featured = false,
        hidden = hidden,
    )

    fun program(
        id: String,
        name: String = "Program $id",
        split: String = "pull",
        level: String = "beginner",
        location: String = "full_gym",
        hidden: Boolean = false,
    ) = Catalog_program(
        id = id,
        slug = id,
        name = name,
        split = split,
        level = level,
        location_type = location,
        description = null,
        hidden = hidden,
    )

    fun item(
        programId: String,
        position: Long,
        exerciseId: String,
        sets: Long = 3,
        repMin: Long = 8,
        repMax: Long = 12,
        rest: Long? = null,
    ) = Catalog_program_item(programId, position, exerciseId, sets, repMin, repMax, rest)
}
