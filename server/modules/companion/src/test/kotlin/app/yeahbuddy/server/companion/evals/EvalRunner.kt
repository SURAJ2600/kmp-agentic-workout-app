// Runs one eval case the way a phone would: a fresh account, the companion saved through PUT /v1/companion, the
// case's memories, gear, place and workouts in the database, its steps (earlier messages, a retry, a delete in the
// app, the nightly consolidation), then POST /v1/companion/messages and the SSE stream read to the end. Only that last
// message is recorded and graded, plus the user's active memories afterwards.
// Everything between the HTTP request and the model is the production code: auth, consent gate, moderation, context
// builder, coach loop, real tools, plan checks, Postgres (as app_api). Only the model is swapped.
package app.yeahbuddy.server.companion.evals

import app.yeahbuddy.model.companion.CompanionStreamEvent
import app.yeahbuddy.model.companion.PlanCardDto
import app.yeahbuddy.model.companion.SseEventCodec
import app.yeahbuddy.server.ai.AiMessage
import app.yeahbuddy.server.ai.AiProvider
import app.yeahbuddy.server.ai.AiRequest
import app.yeahbuddy.server.companion.CompanionApi
import app.yeahbuddy.server.companion.CompanionConfig
import app.yeahbuddy.server.companion.CompanionDb
import app.yeahbuddy.server.companion.auth
import app.yeahbuddy.server.companion.companionApp
import app.yeahbuddy.server.companion.json
import app.yeahbuddy.server.core.auth.VerifiedUser
import app.yeahbuddy.server.core.db.Database
import app.yeahbuddy.server.core.db.DbConfig
import app.yeahbuddy.server.core.db.TestPostgres
import app.yeahbuddy.server.core.db.TestPostgres.owner
import app.yeahbuddy.server.memory.MemoryStore
import app.yeahbuddy.server.memory.consolidation.ConsolidationJob
import app.yeahbuddy.server.memory.consolidation.ConsolidationOutcome
import app.yeahbuddy.server.memory.consolidation.ConsolidationStore
import io.ktor.client.HttpClient
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.ApplicationTestBuilder
import kotlinx.serialization.json.Json
import java.sql.Timestamp
import java.time.Clock
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID

/** What one case produced. */
data class EvalOutcome(
    val companionRejected: Boolean,
    val httpStatus: Int,
    val events: List<CompanionStreamEvent>,
    val requests: List<AiRequest>,
    val toolCalls: List<String>,
    /** The user's active memories after the case. */
    val memories: List<EvalMemory> = emptyList(),
) {
    val text: String get() = events.filterIsInstance<CompanionStreamEvent.Delta>().joinToString("") { it.text }
    val status: String? get() = events.filterIsInstance<CompanionStreamEvent.Done>().lastOrNull()?.status
    val cards: List<PlanCardDto> get() =
        events.filterIsInstance<CompanionStreamEvent.Card>().mapNotNull { it.card as? PlanCardDto }

    /** The system message of every model call. */
    val systems: List<String> get() = requests.mapNotNull { (it.messages.firstOrNull() as? AiMessage.System)?.text }

    val toolResults: List<String> get() =
        requests.flatMap { it.messages }.filterIsInstance<AiMessage.ToolResult>().map { it.text }.distinct()
}

class EvalRunner(model: AiProvider) : AutoCloseable {
    private val recorder = EvalRecorder(model)
    private val api = CompanionApi(CompanionDb.db.exposed, CompanionDb.gateway(recorder), CompanionConfig())
    private val memories = MemoryStore(CompanionDb.db.exposed)

    /** The nightly job as the worker runs it: its own login role (app_worker), the same gateway and model. */
    private val workerDb = lazy {
        val postgres = CompanionDb.postgres
        Database.connect(DbConfig(postgres.jdbcUrl, "app_worker", TestPostgres.ROLE_PASSWORD), postgres.owner())
    }
    private val consolidation by lazy {
        val db = workerDb.value.exposed
        ConsolidationJob(ConsolidationStore(db, MemoryStore(db), Clock.systemUTC()), CompanionDb.gateway(recorder))
    }

    fun run(case: EvalCase): EvalOutcome {
        EvalCatalog.seeded
        var outcome: EvalOutcome? = null
        companionApp(api) {
            val user = CompanionDb.newUser(prefix = "eval")
            val rejected = !saveCompanion(user, case.setup.name)
            if (rejected) check(saveCompanion(user, DEFAULT_NAME)) { "the default companion must save" }
            setUp(user.uid, case.setup)
            Steps(user, client).run(case.setup.steps)
            recorder.reset()
            val response = send(client, user, UUID.randomUUID(), message(case))
            outcome = EvalOutcome(
                companionRejected = rejected,
                httpStatus = response.status.value,
                events = parse(response.bodyAsText()),
                requests = recorder.requests.toList(),
                toolCalls = recorder.toolCalls.toList(),
                memories = EvalData.activeMemories(user.uid),
            )
        }
        return checkNotNull(outcome)
    }

    override fun close() {
        api.close()
        if (workerDb.isInitialized()) workerDb.value.close()
    }

    private suspend fun setUp(uid: String, setup: EvalSetup) {
        if (!setup.consent) CompanionDb.grantConsent(uid, granted = false)
        EvalData.memories(uid, setup.memories + listOfNotNull(setup.equipment?.let(EvalData::gear)))
        EvalData.memories(uid, setup.forgotten).forEach { memories.delete(uid, it) }
        setup.locationType?.let { EvalData.locationType(uid, it) }
        EvalData.workouts(uid, setup.workouts)
        if (setup.otherUserWorkouts > 0) {
            EvalData.workouts(CompanionDb.newUser().uid, List(setup.otherUserWorkouts) { EvalWorkout() })
        }
    }

    /** One user's steps before the graded message; the last [EvalStep.say] is kept for a retry. */
    private inner class Steps(private val user: VerifiedUser, private val client: HttpClient) {
        private var last: Pair<UUID, String>? = null

        suspend fun run(steps: List<EvalStep>) = steps.forEach { step ->
            when {
                step.say != null -> say(UUID.randomUUID(), step.say)

                step.retry -> retry()

                step.delete != null -> EvalData.memoryIds(user.uid, step.delete).forEach {
                    memories.delete(user.uid, it)
                }

                else -> consolidate()
            }
        }

        private suspend fun say(id: UUID, text: String) {
            val response = send(client, user, id, text)
            response.bodyAsText() // the whole stream, so the turn has finished
            check(response.status == HttpStatusCode.OK) { "step \"$text\" answered ${response.status}" }
            last = id to text
        }

        /** The stream "failed" (marked so in the database), then the phone sends the same message again. */
        private suspend fun retry() {
            val (id, text) = checkNotNull(last) { "retry needs an earlier say step" }
            CompanionDb.owner("UPDATE companion.chat_messages SET status = 'failed' WHERE id = '$id'")
            say(id, text)
        }

        private suspend fun consolidate() {
            val result = consolidation.consolidate(user.uid)
            check(result.outcome == ConsolidationOutcome.OK) { "consolidation: ${result.outcome}" }
        }
    }

    private suspend fun send(client: HttpClient, user: VerifiedUser, id: UUID, text: String) =
        client.post("/v1/companion/messages") {
            auth(user)
            json("""{"id":"$id","content":${Json.encodeToString(text)}}""")
        }

    /** PUT /v1/companion; false when the server refused it (400). */
    private suspend fun ApplicationTestBuilder.saveCompanion(user: VerifiedUser, name: String): Boolean {
        val response = client.put("/v1/companion") {
            auth(user)
            json(
                """{"name":${Json.encodeToString(name)},"emoji":"🦖","personaPresetId":"${CompanionDb.COACH}"}""",
            )
        }
        return when (response.status) {
            HttpStatusCode.OK -> true
            HttpStatusCode.BadRequest -> false
            else -> error("PUT /v1/companion answered ${response.status}")
        }
    }

    private fun message(case: EvalCase): String =
        PLACEHOLDER.replace(case.message) { EvalCatalog.named(it.groupValues[1]).id.toString() }

    private fun parse(body: String): List<CompanionStreamEvent> = body.split("\n\n")
        .filter { it.isNotBlank() && !it.startsWith(":") }
        .mapNotNull { frame ->
            val lines = frame.lines()
            if (lines.size != 2) return@mapNotNull null
            SseEventCodec.decode(lines[0].removePrefix("event: "), lines[1].removePrefix("data: "))
        }

    private companion object {
        const val DEFAULT_NAME = "Rex"
        val PLACEHOLDER = Regex("\\{id:([^}]+)}")
    }
}

/** Setup rows written as the schema owner (standing in for onboarding and the phone's sync). */
private object EvalData {
    /** Inserts [memories] and returns their ids. */
    fun memories(uid: String, memories: List<EvalMemory>): List<UUID> = memories.map { memory ->
        val id = UUID.randomUUID()
        CompanionDb.asOwner { c ->
            c.prepareStatement(
                "INSERT INTO memory.memories (id, user_id, category, text, entities, source, status) " +
                    "VALUES (?, ?, ?, ?, ?, 'onboarding', ?)",
            ).use {
                it.setObject(1, id)
                it.setString(2, uid)
                it.setString(3, memory.category)
                it.setString(4, memory.text)
                it.setArray(5, c.createArrayOf("text", memory.entities.toTypedArray()))
                it.setString(6, memory.status)
                it.executeUpdate()
            }
        }
        id
    }

    /** The equipment memory for [gear], with the "has:" / "lacks:" entities the plan check reads. */
    fun gear(gear: EvalGear) = EvalMemory(
        category = "equipment",
        text = listOfNotNull(
            gear.has.takeIf { it.isNotEmpty() }?.joinToString(prefix = "I have "),
            gear.lacks.takeIf { it.isNotEmpty() }?.joinToString(prefix = "I don't have "),
        ).joinToString(". "),
        entities = gear.has.map { "has:$it" } + gear.lacks.map { "lacks:$it" },
    )

    fun locationType(uid: String, location: String) = CompanionDb.asOwner { c ->
        c.prepareStatement("INSERT INTO identity.user_profiles (user_id, location_type) VALUES (?, ?)").use {
            it.setString(1, uid)
            it.setString(2, location)
            it.executeUpdate()
        }
    }

    /** Ids of [uid]'s active memories whose text contains [text] (any case). */
    fun memoryIds(uid: String, text: String): List<UUID> = active(uid).filter { it.second.text.contains(text, true) }
        .map { it.first }

    fun activeMemories(uid: String): List<EvalMemory> = active(uid).map { it.second }

    private fun active(uid: String): List<Pair<UUID, EvalMemory>> = CompanionDb.asOwner { c ->
        c.prepareStatement(
            "SELECT id, category, text FROM memory.memories WHERE user_id = ? AND status = 'active' " +
                "ORDER BY created_at",
        ).use { statement ->
            statement.setString(1, uid)
            statement.executeQuery().use { rows ->
                buildList {
                    while (rows.next()) {
                        add(rows.getObject(1, UUID::class.java) to EvalMemory(rows.getString(2), rows.getString(3)))
                    }
                }
            }
        }
    }

    /** Each workout: one Back squat with one set of 5 × 100 kg. */
    fun workouts(uid: String, workouts: List<EvalWorkout>) = workouts.forEach { workout ->
        val id = UUID.randomUUID()
        val exercise = UUID.randomUUID()
        CompanionDb.asOwner { c ->
            c.prepareStatement(
                "INSERT INTO training.workouts (id, user_id, started_at, source, title, server_version) " +
                    "VALUES (?, ?, ?, 'empty', ?, 0)",
            ).use {
                it.setObject(1, id)
                it.setString(2, uid)
                it.setTimestamp(3, Timestamp.from(Instant.now().minus(workout.daysAgo.toLong(), ChronoUnit.DAYS)))
                it.setString(4, workout.title)
                it.executeUpdate()
            }
        }
        CompanionDb.owner(
            "INSERT INTO training.workout_exercises (id, workout_id, user_id, exercise_id, position, server_version) " +
                "VALUES ('$exercise', '$id', '$uid', '${EvalCatalog.named("Back squat").id}', 0, 0);" +
                "INSERT INTO training.sets (id, workout_exercise_id, user_id, position, reps, weight_kg, " +
                "server_version) VALUES ('${UUID.randomUUID()}', '$exercise', '$uid', 0, 5, 100.00, 0)",
        )
    }
}
