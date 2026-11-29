// propose_workout and search_exercises against the user's injuries and gear as they are NOW (plan M11 S3b, B1/C5),
// over Postgres as app_api: an injury saved earlier in the same turn already protects the plan; an injury that is the
// 11th memory still counts; the onboarding place + equipment memories swap or drop rows; search flags and sorts;
// without a current consent nothing is known (M10 behaviour).
package app.yeahbuddy.server.companion

import app.yeahbuddy.model.companion.CompanionStreamEvent
import app.yeahbuddy.model.companion.PlanCardDto
import app.yeahbuddy.model.companion.SwapReason
import app.yeahbuddy.server.ai.AiCallContext
import app.yeahbuddy.server.ai.AiTask
import app.yeahbuddy.server.ai.BilledTo
import app.yeahbuddy.server.companion.CompanionDb.owner
import app.yeahbuddy.server.companion.tools.CoachTool
import app.yeahbuddy.server.companion.tools.CoachToolset
import app.yeahbuddy.server.companion.tools.ExerciseSearch
import app.yeahbuddy.server.companion.tools.HistoryReader
import app.yeahbuddy.server.companion.tools.ProposeWorkoutTool
import app.yeahbuddy.server.companion.tools.SaveMemoryTool
import app.yeahbuddy.server.companion.tools.SearchExercisesTool
import app.yeahbuddy.server.companion.tools.ToolContext
import app.yeahbuddy.server.companion.tools.ToolTurn
import app.yeahbuddy.server.memory.MemoryStore
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.testcontainers.junit.jupiter.Testcontainers
import java.time.ZoneId
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

@Testcontainers(disabledWithoutDocker = true)
class ProposeWorkoutToolIT {
    private val db = CompanionDb.db.exposed
    private val toolset = CoachToolset(ExerciseSearch(db), HistoryReader(db), CardRepository(db), MemoryStore(db))
    private val tag = (1..6).map { ('a'..'z').random() }.joinToString("") // this test's exercise names are unique
    private val events = CopyOnWriteArrayList<CompanionStreamEvent>()

    private fun context(uid: String) =
        ToolContext(AiCallContext(AiTask.CHAT, BilledTo.USER, uid, UUID.randomUUID()), { events += it })

    private fun parse(json: String): JsonObject = Json.parseToJsonElement(json).jsonObject

    private fun lastCard() = (events.last() as CompanionStreamEvent.Card).card as PlanCardDto

    /** A published catalog exercise with real-looking muscles and gear (no contraindications, like the catalog). */
    private fun exercise(
        name: String,
        primary: String,
        equipment: String = "barbell",
        bodyPart: String = "legs",
        alternatives: List<UUID> = emptyList(),
    ): UUID = UUID.randomUUID().also { id ->
        owner(
            "INSERT INTO catalog.exercises (id, slug, name, body_part, ppl_tag, primary_muscles, equipment, level, " +
                "category, status, catalog_version, alternative_ids) VALUES ('$id', 'ex-$id', '$tag $name', " +
                "'$bodyPart', 'legs', '{$primary}', '$equipment', 'beginner', 'strength', 'published', 1, " +
                "'${alternatives.joinToString(",", "{", "}")}')",
        )
    }

    private inline fun <reified T : CoachTool> tool(turnTools: List<CoachTool>): T =
        turnTools.filterIsInstance<T>().single()

    /** A user message and its reply (what the turn answers), and that turn's real tools. */
    private fun turn(uid: String): List<CoachTool> {
        val message = UUID.randomUUID()
        val reply = UUID.randomUUID()
        owner(
            """
            INSERT INTO companion.chat_messages (id, user_id, role, content, status, created_at)
                VALUES ('$message', '$uid', 'user', 'hi', 'streaming', now() - interval '1 minute');
            INSERT INTO companion.chat_messages (id, user_id, role, status, reply_to_id)
                VALUES ('$reply', '$uid', 'assistant', 'streaming', '$message');
            """,
        )
        return toolset.forTurn(
            ToolTurn(uid, reply, ZoneId.of("UTC"), "kg", consented = true, sourceMessageId = message),
        )
    }

    private fun memory(uid: String, category: String, entities: String, minutesAgo: Int = 1) = owner(
        "INSERT INTO memory.memories (id, user_id, category, text, entities, source, created_at) VALUES " +
            "('${UUID.randomUUID()}', '$uid', '$category', 'A $category fact', '$entities', 'chat', " +
            "now() - interval '$minutesAgo minutes')",
    )

    private fun plan(vararg ids: UUID) = """{"title":"Legs","exercises":[""" +
        ids.joinToString(",") { """{"exerciseId":"$it","sets":3,"repMin":8,"repMax":12}""" } + "]}"

    @Test
    fun given_injurySavedEarlierInTheSameTurn_when_proposed_then_itAlreadyCounts() = runTest {
        val me = CompanionDb.newUser().uid
        val bridge = exercise("bridge", "glutes", "body only")
        val squat = exercise("squat", "quadriceps", alternatives = listOf(bridge))
        val tools = turn(me)
        val propose = tool<ProposeWorkoutTool>(tools)

        propose.call(plan(squat), context(me))
        assertNull(lastCard().exercises.single().caution) // nothing known yet

        val saved = tool<SaveMemoryTool>(tools).call(
            """{"category":"injury","text":"My left knee hurts","entities":["knee","left"]}""",
            context(me),
        )
        assertEquals("saved", parse(saved)["status"]!!.jsonPrimitive.content)
        val result = parse(propose.call(plan(squat), context(me)))

        val row = lastCard().exercises.single()
        assertEquals("may load your knee", row.caution)
        assertEquals(bridge.toString(), row.alternativeExerciseId)
        assertEquals(SwapReason.INJURY, row.swapReason)
        val swap = result["swapped"]!!.jsonArray.single().jsonObject
        assertEquals("$tag squat", swap["from"]!!.jsonPrimitive.content)
        assertEquals("$tag bridge", swap["to"]!!.jsonPrimitive.content)
        assertEquals("injury", swap["reason"]!!.jsonPrimitive.content)
    }

    @Test
    fun given_injuryIsThe11thMemory_when_proposed_then_stillCounts() = runTest {
        val me = CompanionDb.newUser().uid
        memory(me, "injury", "{knee}", minutesAgo = 60) // the oldest: last in the prompt's order and budget
        repeat(10) { memory(me, "goal", "{}", minutesAgo = it + 1) }
        val squat = exercise("squat", "quadriceps")

        tool<ProposeWorkoutTool>(turn(me)).call(plan(squat), context(me))

        assertEquals("may load your knee", lastCard().exercises.single().caution)
    }

    @Test
    fun given_onlyExpiredOrArchivedInjuries_when_proposed_then_theyDoNotCount() = runTest {
        val me = CompanionDb.newUser().uid
        owner(
            "INSERT INTO memory.memories (id, user_id, category, text, entities, source, status, expires_at) VALUES " +
                "('${UUID.randomUUID()}', '$me', 'injury', 'Sore knee', '{knee}', 'chat', 'active', " +
                "now() - interval '1 minute'), " +
                "('${UUID.randomUUID()}', '$me', 'injury', 'Old knee', '{knee}', 'chat', 'archived', NULL)",
        )
        val squat = exercise("squat", "quadriceps")

        tool<ProposeWorkoutTool>(turn(me)).call(plan(squat), context(me))

        assertNull(lastCard().exercises.single().caution)
    }

    @Test
    fun given_homeDumbbellsAndGearMemories_when_proposed_then_hasKept_lacksSwapped_noAlternativeRemoved() = runTest {
        val me = CompanionDb.newUser().uid
        owner("INSERT INTO identity.user_profiles (user_id, location_type) VALUES ('$me', 'home_dumbbells')")
        memory(me, "equipment", "{lacks:barbell}", minutesAgo = 10)
        memory(me, "equipment", "{has:barbell,lacks:kettlebells}") // newer: bought a barbell after all
        val dumbbellCurl = exercise("dumbbell curl", "biceps", "dumbbell", bodyPart = "arms")
        val barbellCurl = exercise("barbell curl", "biceps", "barbell", bodyPart = "arms")
        val kettlebellCurl = exercise("kettlebell curl", "biceps", "kettlebells", "arms", listOf(dumbbellCurl))
        val machineRaise = exercise("machine raise", "shoulders", "machine", bodyPart = "shoulders")

        val result = parse(
            tool<ProposeWorkoutTool>(turn(me)).call(plan(barbellCurl, kettlebellCurl, machineRaise), context(me)),
        )

        val rows = lastCard().exercises
        assertEquals(listOf("$tag barbell curl", "$tag kettlebell curl"), rows.map { it.name })
        assertNull(rows[0].swapReason)
        assertEquals(dumbbellCurl.toString(), rows[1].alternativeExerciseId)
        assertEquals(SwapReason.EQUIPMENT, rows[1].swapReason)
        assertEquals("equipment", result["swapped"]!!.jsonArray.single().jsonObject["reason"]!!.jsonPrimitive.content)
        val removed = result["removed"]!!.jsonArray.single().jsonObject
        assertEquals("$tag machine raise", removed["name"]!!.jsonPrimitive.content)
        assertEquals("equipment", removed["reason"]!!.jsonPrimitive.content)
    }

    @Test
    fun given_injuryAndBodyweight_when_searched_then_flaggedOnesAfterSafeOnes_notHidden() = runTest {
        val me = CompanionDb.newUser().uid
        owner("INSERT INTO identity.user_profiles (user_id, location_type) VALUES ('$me', 'bodyweight')")
        memory(me, "injury", "{knee}")
        exercise("a squat", "quadriceps", "barbell")
        exercise("b lunge", "quadriceps", "body only")
        exercise("c bridge", "glutes", "body only")

        val found = parse(tool<SearchExercisesTool>(turn(me)).call("""{"query":"$tag"}""", context(me)))

        val items = found["exercises"]!!.jsonArray.map { it.jsonObject }
        val names = items.map { it["name"]!!.jsonPrimitive.content }
        assertEquals(listOf("$tag c bridge", "$tag a squat", "$tag b lunge"), names) // flagged ones keep name order
        assertEquals(
            listOf(null, listOf("injury", "no_equipment"), listOf("injury")),
            items.map { item -> item["flags"]?.jsonArray?.map { it.jsonPrimitive.content } },
        )
    }

    @Test
    fun given_noCurrentConsent_when_proposed_then_nothingKnown_noCaution() = runTest {
        val me = CompanionDb.newUser(consent = false).uid
        memory(me, "injury", "{knee}")
        val squat = exercise("squat", "quadriceps")

        tool<ProposeWorkoutTool>(turn(me)).call(plan(squat), context(me))

        assertNull(lastCard().exercises.single().caution)
    }
}
