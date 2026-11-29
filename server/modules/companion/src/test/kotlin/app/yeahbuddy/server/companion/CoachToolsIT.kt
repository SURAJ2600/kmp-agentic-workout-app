// The real coach tools and the context source over Postgres (as app_api): search_exercises (published only, LIKE
// escaping), get_history (own rows only, last N days, local dates, units, 1,500-char cap), propose_workout (card row
// + card event, bad ids refused), and one whole coach turn with the scripted fake model ending in a saved card.
package app.yeahbuddy.server.companion

import app.yeahbuddy.model.companion.CompanionStreamEvent
import app.yeahbuddy.server.ai.AiCallContext
import app.yeahbuddy.server.ai.AiMessage
import app.yeahbuddy.server.ai.AiTask
import app.yeahbuddy.server.ai.BilledTo
import app.yeahbuddy.server.companion.CompanionDb.owner
import app.yeahbuddy.server.companion.agent.LoopCoachAgent
import app.yeahbuddy.server.companion.agent.TurnInput
import app.yeahbuddy.server.companion.context.ContextBuilder
import app.yeahbuddy.server.companion.context.DbContextSource
import app.yeahbuddy.server.companion.tools.CoachToolset
import app.yeahbuddy.server.companion.tools.ExerciseSearch
import app.yeahbuddy.server.companion.tools.GetHistoryTool
import app.yeahbuddy.server.companion.tools.HistoryReader
import app.yeahbuddy.server.companion.tools.HistoryRequest
import app.yeahbuddy.server.companion.tools.ProposeWorkoutTool
import app.yeahbuddy.server.companion.tools.SearchExercisesTool
import app.yeahbuddy.server.companion.tools.ToolContext
import app.yeahbuddy.server.companion.tools.ToolTurn
import app.yeahbuddy.server.identity.HealthAiConsent
import app.yeahbuddy.server.memory.MemoryStore
import kotlinx.coroutines.runBlocking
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
import kotlin.test.assertTrue

@Testcontainers(disabledWithoutDocker = true)
class CoachToolsIT {
    private val db = CompanionDb.db.exposed
    private val search = ExerciseSearch(db)
    private val history = HistoryReader(db)
    private val cards = CardRepository(db)
    private val tag = (1..6).map { ('a'..'z').random() }.joinToString("") // makes this test's exercise names unique

    private val events = CopyOnWriteArrayList<CompanionStreamEvent>()
    private fun context(uid: String) =
        ToolContext(AiCallContext(AiTask.CHAT, BilledTo.USER, uid, UUID.randomUUID()), { events += it })

    private fun parse(json: String): JsonObject = Json.parseToJsonElement(json).jsonObject

    /** A catalog exercise as the owner; published unless [status] says otherwise. */
    private fun exercise(
        name: String,
        status: String = "published",
        ppl: String = "legs",
        contra: String = "{}",
        alternatives: List<UUID> = emptyList(),
    ): UUID {
        val id = UUID.randomUUID()
        val version = if (status == "draft") 0 else 1
        val alts = alternatives.joinToString(",", "{", "}")
        owner(
            "INSERT INTO catalog.exercises (id, slug, name, body_part, ppl_tag, equipment, level, category, status, " +
                "catalog_version, contraindications, alternative_ids) VALUES ('$id', 'ex-$id', '$name', 'legs', " +
                "'$ppl', 'barbell', 'beginner', 'strength', '$status', $version, '$contra', '$alts')",
        )
        return id
    }

    /** A reply row the cards can hang on. */
    private fun reply(uid: String): UUID = UUID.randomUUID().also {
        owner(
            "INSERT INTO companion.chat_messages (id, user_id, role, status) " +
                "VALUES ('$it', '$uid', 'assistant', 'streaming')",
        )
    }

    /** propose_workout as a real turn gets it (fresh SafetyFacts reads behind it). */
    private fun propose(turn: ToolTurn) = CoachToolset(
        search,
        history,
        cards,
        MemoryStore(db),
    ).forTurn(turn).filterIsInstance<ProposeWorkoutTool>().single()

    private fun names(result: String) =
        parse(result)["exercises"]!!.jsonArray.map { it.jsonObject["name"]!!.jsonPrimitive.content }

    @Test
    fun given_catalog_when_searched_then_publishedOnly_andWildcardsAreLiteral() = runTest {
        exercise("$tag squat")
        exercise("$tag 100% squat")
        exercise("$tag draft squat", status = "draft")
        exercise("$tag hidden squat", status = "hidden")
        exercise("$tag a_b press", ppl = "push")
        val tool = SearchExercisesTool(search)
        val uid = "nobody"

        val legs = names(tool.call("""{"query":"$tag","pplTag":"legs"}""", context(uid)))
        assertEquals(listOf("$tag 100% squat", "$tag squat"), legs)
        assertEquals(listOf("$tag 100% squat"), names(tool.call("""{"query":"$tag 100%"}""", context(uid))))
        assertEquals(emptyList(), names(tool.call("""{"query":"$tag %"}""", context(uid)))) // % is not "anything"
        assertEquals(listOf("$tag a_b press"), names(tool.call("""{"query":"$tag a_b"}""", context(uid))))
        assertEquals(emptyList(), names(tool.call("""{"query":"$tag a_c"}""", context(uid)))) // _ is not "any char"
        assertEquals(1, names(tool.call("""{"query":"$tag","limit":1}""", context(uid))).size)
        assertEquals(3, names(tool.call("""{"query":"$tag","pplTag":"full_body"}""", context(uid))).size) // any split
    }

    @Test
    fun given_badSearchArguments_when_called_then_errorForTheModel() = runTest {
        val tool = SearchExercisesTool(search)
        val cases = mapOf(
            """{"pplTag":"arms"}""" to "pplTag must be one of push, pull, legs, core, cardio, full_body",
            """{"limit":11}""" to "limit must be a whole number in 1..10",
            """{"query":"${"q".repeat(61)}"}""" to "query must be at most 60 characters",
            """{"query":5}""" to "query must be text",
            """nope""" to "arguments must be a JSON object",
        )
        for ((args, error) in cases) assertEquals("""{"error":"$error"}""", tool.call(args, context("x")), args)
    }

    @Test
    fun given_workouts_when_historyRead_then_ownRecentRowsInLocalDatesAndUnits() = runTest {
        val me = CompanionDb.newUser(units = "lb").uid
        val other = CompanionDb.newUser().uid
        val squat = exercise("$tag squat")
        val press = exercise("$tag press")
        workout(me, "now() - interval '1 day'", "Leg <day>", squat to listOf("100.00" to 5, null to 8))
        workout(me, "now() - interval '3 days'", null, press to listOf("50.00" to 10))
        workout(me, "now() - interval '10 days'", "Old", squat to listOf("90.00" to 5))
        workout(other, "now() - interval '1 day'", "Not mine", squat to listOf("200.00" to 1))
        val turn = ToolTurn(me, UUID.randomUUID(), ZoneId.of("Asia/Kuala_Lumpur"), "lb", consented = true)
        val tool = GetHistoryTool(history, turn)

        val week = parse(tool.call("{}", context(me)))
        val sessions = week["sessions"]!!.jsonArray.map { it.jsonObject }

        assertEquals("lb", week["unit"]!!.jsonPrimitive.content)
        assertEquals(2, sessions.size) // 10 days ago and the other user's are out
        assertEquals("Leg &lt;day&gt;", sessions[0]["title"]!!.jsonPrimitive.content)
        val sets = sessions[0]["exercises"]!!.jsonArray[0].jsonObject["sets"]!!.jsonArray.map { it.jsonObject }
        assertEquals("220.5", sets[0]["weight"]!!.jsonPrimitive.content) // 100 kg in lb, one decimal
        assertEquals(null, sets[1]["weight"]) // bodyweight set: no weight
        assertEquals(3, parse(tool.call("""{"days":28}""", context(me)))["sessions"]!!.jsonArray.size)
        val onlyPress = parse(tool.call("""{"exerciseId":"$press"}""", context(me)))["sessions"]!!.jsonArray
        assertEquals(1, onlyPress.size)
        assertEquals("""{"error":"days must be a whole number in 1..28"}""", tool.call("""{"days":29}""", context(me)))
    }

    @Test
    fun given_noCurrentConsent_when_historyRead_then_noConsentErrorAndNothingRead() = runTest {
        val me = CompanionDb.newUser().uid
        workout(me, "now() - interval '1 day'", "Leg day", exercise("$tag squat") to listOf("100.00" to 5))
        val tool = GetHistoryTool(history, ToolTurn(me, UUID.randomUUID(), ZoneId.of("UTC"), "kg", false))

        assertEquals("""{"error":"no_consent"}""", tool.call("""{"days":7}""", context(me)))
    }

    @Test
    fun given_manyWorkouts_when_historyRead_then_capped_oldestDropped() = runTest {
        val me = CompanionDb.newUser().uid
        val squat = exercise("$tag squat with a rather long name to fill the budget quickly")
        repeat(12) { hour ->
            workout(
                me,
                "now() - interval '$hour hours'",
                "Session $hour",
                squat to List(5) { "60" to 8 },
            )
        }

        val result = history.read(me, HistoryRequest(), ZoneId.of("UTC"), "kg")
        val json = HistoryReader.encode(result)

        assertTrue(json.length <= HistoryReader.MAX_CHARS, "${json.length}")
        assertTrue(result.sessions.size in 1..11)
        assertEquals("Session 0", result.sessions.first().title) // the newest stays
    }

    @Test
    fun given_validPlan_when_proposed_then_cardSavedEmittedAndConfirmedToModel() = runTest {
        val me = CompanionDb.newUser().uid
        val replyId = reply(me)
        val press = exercise("$tag leg press")
        val squat = exercise("$tag squat", contra = "{knee}", alternatives = listOf(press))
        owner(
            "INSERT INTO memory.memories (id, user_id, category, text, entities, source) " +
                "VALUES ('${UUID.randomUUID()}', '$me', 'injury', 'Sore knee', '{knee}', 'chat')",
        )
        val tool = propose(ToolTurn(me, replyId, ZoneId.of("UTC"), "kg", consented = true))

        val result = parse(
            tool.call(
                """{"title":"Legs","exercises":[{"exerciseId":"$squat","sets":3,"repMin":8,"repMax":12}]}""",
                context(me),
            ),
        )

        val card = (events.single() as CompanionStreamEvent.Card).card as app.yeahbuddy.model.companion.PlanCardDto
        assertEquals(card.id, result["cardId"]!!.jsonPrimitive.content)
        assertEquals("$tag squat may load your knee", result["cautions"]!!.jsonArray.single().jsonPrimitive.content)
        assertEquals(press.toString(), card.exercises.single().alternativeExerciseId)
        assertEquals(listOf(card), cards.cardsOf(me, listOf(replyId))[replyId])
    }

    @Test
    fun given_draftOrUnknownExercise_when_proposed_then_errorAndNoCard() = runTest {
        val me = CompanionDb.newUser().uid
        val replyId = reply(me)
        val draft = exercise("$tag draft", status = "draft")
        val tool = propose(ToolTurn(me, replyId, ZoneId.of("UTC"), "kg", consented = true))

        val args = """{"title":"X","exercises":[{"exerciseId":"$draft","sets":3,"repMin":8,"repMax":8}]}"""
        val result = tool.call(args, context(me))

        assertEquals("""{"error":"exerciseId $draft is not in the library; search again"}""", result)
        assertEquals(emptyList(), events)
        assertEquals(emptyMap(), cards.cardsOf(me, listOf(replyId)))
    }

    @Test
    fun given_userWithCompanionAndInjury_when_contextBuilt_fromDatabase_then_factsHistoryAndPersona() = runTest {
        val me = CompanionDb.newUser(timezone = "Europe/Berlin", units = "lb").uid
        CompanionDb.createCompanion(me, CompanionDb.DRILL)
        owner(
            """
            INSERT INTO identity.user_profiles (user_id, goal, experience) VALUES ('$me', 'build_muscle', 'under_1y');
            INSERT INTO memory.memories (id, user_id, category, text, entities, source)
                VALUES ('${UUID.randomUUID()}', '$me', 'injury', 'Knee pain on stairs', '{knee}', 'onboarding');
            INSERT INTO companion.chat_messages (id, user_id, role, content, status, created_at) VALUES
                ('${UUID.randomUUID()}', '$me', 'user', 'Earlier question', 'complete', now() - interval '2 minutes'),
                ('${UUID.randomUUID()}', '$me', 'assistant', 'Earlier answer', 'complete', now() - interval '1 minute'),
                ('${UUID.randomUUID()}', '$me', 'user', 'Failed one', 'failed', now() - interval '30 seconds');
            """,
        )
        val current = UUID.randomUUID()
        owner(
            "INSERT INTO companion.chat_messages (id, user_id, role, content, status) " +
                "VALUES ('$current', '$me', 'user', 'Now', 'streaming')",
        )
        val source = DbContextSource(db, HealthAiConsent(db), history, MemoryStore(db))

        val context = ContextBuilder(source).build(me, current, "Now", historyLimit = 20)
        val system = (context.messages.first() as AiMessage.System).text

        assertTrue("Persona: You are a direct, demanding coach." in system)
        val facts = "- Goal: build muscle\n- Training experience: under 1 year\n" +
            "- [m1] injury (knee): Knee pain on stairs"
        assertTrue(facts in system, system)
        assertEquals(ZoneId.of("Europe/Berlin"), context.zone)
        assertEquals(
            listOf(AiMessage.User("Earlier question"), AiMessage.Assistant("Earlier answer"), AiMessage.User("Now")),
            context.messages.drop(1),
        )
    }

    @Test
    fun given_trainingQuestion_when_wholeTurnRuns_withRealTools_then_cardSaved() = runBlocking {
        // real timeouts
        val me = CompanionDb.newUser().uid
        repeat(4) { exercise("$tag legs $it") }
        val replyId = reply(me)
        val agent = LoopCoachAgent(CompanionDb.gateway())
        val turn = ToolTurn(me, replyId, ZoneId.of("UTC"), "kg", consented = true)
        val tools = CoachToolset(search, history, cards, MemoryStore(db)).forTurn(turn)
        val ctx = AiCallContext(AiTask.CHAT, BilledTo.USER, me, UUID.randomUUID(), "req-${UUID.randomUUID()}")

        val output = agent.run(
            TurnInput(ctx, listOf(AiMessage.User("What should I train today?")), tools),
        ) { events += it }

        assertEquals("Here's your plan. Tap Start when you're ready.", output.text)
        val card = cards.cardsOf(me, listOf(replyId))[replyId]!!.single()
        assertEquals(4, card.exercises.size)
        assertTrue(events.any { it is CompanionStreamEvent.Card })
    }

    private fun workout(uid: String, startedAt: String, title: String?, vararg exercises: Pair<UUID, List<KgReps>>) {
        val workout = UUID.randomUUID()
        val sql = StringBuilder(
            "INSERT INTO training.workouts (id, user_id, started_at, source, title, server_version) VALUES " +
                "('$workout', '$uid', $startedAt, 'empty', ${title?.let { "'$it'" } ?: "NULL"}, 0);",
        )
        exercises.forEachIndexed { position, (exerciseId, sets) ->
            val we = UUID.randomUUID()
            sql.append(
                "INSERT INTO training.workout_exercises " +
                    "(id, workout_id, user_id, exercise_id, position, server_version) " +
                    "VALUES ('$we', '$workout', '$uid', '$exerciseId', $position, 0);",
            )
            sets.forEachIndexed { i, (kg, reps) ->
                sql.append(
                    "INSERT INTO training.sets " +
                        "(id, workout_exercise_id, user_id, position, reps, weight_kg, server_version) " +
                        "VALUES ('${UUID.randomUUID()}', '$we', '$uid', $i, $reps, ${kg ?: "NULL"}, 0);",
                )
            }
        }
        owner(sql.toString())
    }
}

private typealias KgReps = Pair<String?, Int>
