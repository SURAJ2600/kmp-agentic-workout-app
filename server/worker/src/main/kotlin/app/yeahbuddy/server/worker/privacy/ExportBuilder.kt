// Builds one user's export (ExportDocument) straight from the database into an output stream. Every query binds the
// user's id and names its columns (the allow-list); lists are written row by row as Postgres streams them, so a
// 12-month chat or years of sets never sit in memory at once. Tombstoned training rows (deleted = true) are left out.
package app.yeahbuddy.server.worker.privacy

import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.nullable
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import java.io.OutputStream
import java.io.OutputStreamWriter
import java.sql.Connection
import java.sql.ResultSet
import java.time.OffsetDateTime
import java.time.ZoneOffset

internal class ExportBuilder(private val c: Connection, private val uid: String) {

    /** Writes the whole JSON document (UTF-8) to [out]; [now] is its generatedAt. */
    fun write(now: OffsetDateTime, out: OutputStream) {
        val writer = OutputStreamWriter(out, Charsets.UTF_8).buffered(BUFFER_CHARS)
        JsonStreamWriter(writer).document {
            value("schemaVersion", Int.serializer(), SCHEMA_VERSION)
            value("generatedAt", String.serializer(), now.withOffsetSameInstant(ZoneOffset.UTC).toInstant().toString())
            value("account", ExportAccount.serializer().nullable, account())
            value("profile", ExportProfile.serializer().nullable, profile())
            rows("consents", ExportConsent.serializer(), CONSENTS) { it.consent() }
            rows("devices", ExportDevice.serializer(), DEVICES) { it.device() }
            rows("dataRequests", ExportDataRequest.serializer(), DATA_REQUESTS) { it.dataRequest() }
            obj("training") {
                array("workouts", ExportWorkout.serializer()) { emit -> workouts(emit) }
                rows("personalRecords", ExportPersonalRecord.serializer(), PERSONAL_RECORDS) { it.personalRecord() }
                rows("exerciseSettings", ExportExerciseSetting.serializer(), EXERCISE_SETTINGS) { it.setting() }
            }
            value("companion", ExportCompanion.serializer().nullable, companion())
            rows("chat", ExportChatMessage.serializer(), CHAT) { it.chatMessage() }
            rows("cards", ExportCard.serializer(), CARDS) { it.card() }
            rows("reports", ExportReport.serializer(), REPORTS) { it.report() }
            rows("memories", ExportMemory.serializer(), MEMORIES) { it.memory() }
            rows("memoryHistory", ExportMemoryEvent.serializer(), MEMORY_EVENTS) { it.memoryEvent() }
            rows("forgottenTopics", ExportForgottenTopic.serializer(), FORGOTTEN) { it.forgotten() }
            rows("aiUsage", ExportAiUsage.serializer(), AI_USAGE) { it.aiUsage() }
        }
        writer.flush()
    }

    /** `"name": [ … ]` from one query: [sql] has a single `?`, the user's id. */
    private fun <T> JsonStreamWriter.rows(
        name: String,
        serializer: KSerializer<T>,
        sql: String,
        map: (ResultSet) -> T,
    ) = array(name, serializer) { emit -> c.forEachRow(sql, uid, fetchSize = FETCH_SIZE) { emit(map(it)) } }

    private fun account(): ExportAccount? = c.query(ACCOUNT, uid) {
        ExportAccount(
            id = it.getString("id"),
            email = it.getString("email"),
            authProvider = it.getString("auth_provider"),
            displayName = it.getString("display_name"),
            country = it.getString("country"),
            timezone = it.getString("timezone"),
            units = it.getString("units"),
            createdAt = it.instant("created_at"),
        )
    }.singleOrNull()

    private fun profile(): ExportProfile? = c.query(PROFILE, uid) {
        ExportProfile(
            goal = it.getString("goal"),
            experience = it.getString("experience"),
            daysPerWeek = it.intOrNull("days_per_week"),
            trainingDays = it.list("training_days"),
            sessionMinutes = it.intOrNull("session_minutes"),
            locationType = it.getString("location_type"),
            heightCm = it.doubleOrNull("height_cm"),
            weightKg = it.doubleOrNull("weight_kg"),
            birthYear = it.intOrNull("birth_year"),
            sex = it.getString("sex"),
            onboardingCompletedAt = it.instant("onboarding_completed_at"),
            updatedAt = it.instant("updated_at"),
        )
    }.singleOrNull()

    private fun companion(): ExportCompanion? = c.query(COMPANION, uid) {
        ExportCompanion(
            name = it.getString("name"),
            emoji = it.getString("emoji"),
            personaPresetId = it.getString("persona_preset_id"),
            tone = it.getInt("tone"),
            createdAt = it.instant("created_at"),
            summary = it.getString("summary"),
        )
    }.singleOrNull()

    /**
     * Workouts with their exercises and sets nested, from ONE ordered join: rows of the same workout arrive together,
     * so each workout is emitted as soon as the next one starts (only one workout is held at a time).
     */
    private fun workouts(emit: (ExportWorkout) -> Unit) {
        var current: WorkoutRows? = null
        c.forEachRow(WORKOUTS, uid, fetchSize = FETCH_SIZE) { rs ->
            val id = rs.getString("w_id")
            val workout = current?.takeIf { it.id == id } ?: WorkoutRows(rs).also { next ->
                current?.let { emit(it.build()) }
                current = next
            }
            workout.add(rs)
        }
        current?.let { emit(it.build()) }
    }

    private class WorkoutRows(rs: ResultSet) {
        val id: String = rs.getString("w_id")
        private val head = ExportWorkout(
            id = id,
            startedAt = rs.instant("started_at"),
            endedAt = rs.instant("ended_at"),
            source = rs.getString("source"),
            programId = rs.getString("program_id"),
            title = rs.getString("title"),
            notes = rs.getString("notes"),
            caloriesEst = rs.intOrNull("calories_est"),
            exercises = emptyList(),
        )
        private val exercises = LinkedHashMap<String, Pair<ExportWorkoutExercise, MutableList<ExportSet>>>()

        fun add(rs: ResultSet) {
            val exerciseRow = rs.getString("e_id") ?: return
            val (_, sets) = exercises.getOrPut(exerciseRow) {
                ExportWorkoutExercise(
                    exerciseId = rs.getString("exercise_id"),
                    position = rs.getInt("e_position"),
                    notes = rs.getString("e_notes"),
                    sets = emptyList(),
                ) to mutableListOf()
            }
            if (rs.getString("s_id") != null) sets += rs.set()
        }

        fun build() = head.copy(exercises = exercises.values.map { (exercise, sets) -> exercise.copy(sets = sets) })
    }

    private companion object {
        const val SCHEMA_VERSION = 1
        const val FETCH_SIZE = 500
        const val BUFFER_CHARS = 64 * 1024

        const val ACCOUNT = "SELECT id, email::text AS email, auth_provider, display_name, country, timezone, " +
            "units, created_at FROM identity.users WHERE id = ?"
        const val PROFILE = "SELECT goal, experience, days_per_week, training_days, session_minutes, " +
            "location_type, height_cm, weight_kg, birth_year, sex, onboarding_completed_at, updated_at " +
            "FROM identity.user_profiles WHERE user_id = ?"
        const val CONSENTS = "SELECT kind, granted, policy_version, source, created_at FROM identity.consents " +
            "WHERE user_id = ? ORDER BY created_at, id"
        const val DEVICES = "SELECT platform, model, os_version, app_version, last_seen_at FROM identity.devices " +
            "WHERE user_id = ? ORDER BY created_at, id"
        const val DATA_REQUESTS = "SELECT kind, status, created_at, due_at, completed_at " +
            "FROM identity.data_requests WHERE user_id = ? ORDER BY created_at, id"
        const val WORKOUTS = "SELECT w.id AS w_id, w.started_at, w.ended_at, w.source, w.program_id, w.title, " +
            "w.notes, w.calories_est, e.id AS e_id, e.exercise_id, e.position AS e_position, e.notes AS e_notes, " +
            "s.id AS s_id, s.position AS s_position, s.kind AS s_kind, s.reps, s.weight_kg, s.duration_seconds, " +
            "s.distance_m, s.completed_at AS s_completed_at, s.is_pr " +
            "FROM training.workouts w " +
            "LEFT JOIN training.workout_exercises e " +
            "ON e.workout_id = w.id AND e.user_id = w.user_id AND NOT e.deleted " +
            "LEFT JOIN training.sets s ON s.workout_exercise_id = e.id AND s.user_id = w.user_id AND NOT s.deleted " +
            "WHERE w.user_id = ? AND NOT w.deleted ORDER BY w.started_at, w.id, e.position, e.id, s.position, s.id"
        const val PERSONAL_RECORDS = "SELECT exercise_id, kind, value, achieved_at FROM training.personal_records " +
            "WHERE user_id = ? AND NOT deleted ORDER BY achieved_at, id"
        const val EXERCISE_SETTINGS = "SELECT exercise_id, rest_seconds, rep_min, rep_max, increment_kg " +
            "FROM training.user_exercise_settings WHERE user_id = ? AND NOT deleted ORDER BY created_at, id"
        const val COMPANION = "SELECT c.name, c.emoji, c.persona_preset_id, c.tone, c.created_at, s.summary " +
            "FROM companion.companions c " +
            "LEFT JOIN companion.conversation_summaries s ON s.user_id = c.user_id WHERE c.user_id = ?"
        const val CHAT = "SELECT id, role, content, status, created_at FROM companion.chat_messages " +
            "WHERE user_id = ? ORDER BY created_at, id"
        const val CARDS = "SELECT message_id, type, payload::text AS payload, status, created_at " +
            "FROM companion.cards WHERE user_id = ? ORDER BY created_at, id"
        const val REPORTS = "SELECT message_id, reason, comment, created_at FROM companion.message_reports " +
            "WHERE user_id = ? ORDER BY created_at, id"
        const val MEMORIES = "SELECT category, text, entities, severity, source, status, created_at, updated_at, " +
            "expires_at FROM memory.memories WHERE user_id = ? ORDER BY created_at, id"
        const val MEMORY_EVENTS = "SELECT action, created_at FROM memory.memory_events " +
            "WHERE user_id = ? ORDER BY created_at, id"
        const val FORGOTTEN = "SELECT topic, reason, created_at FROM memory.forgotten " +
            "WHERE user_id = ? ORDER BY created_at, id"
        const val AI_USAGE = "SELECT task, model, input_tokens, output_tokens, credits_charged, created_at " +
            "FROM ai.ai_calls WHERE user_id = ? ORDER BY created_at, id"
    }
}

private fun ResultSet.consent() = ExportConsent(
    kind = getString("kind"),
    granted = getBoolean("granted"),
    policyVersion = getString("policy_version"),
    source = getString("source"),
    createdAt = instant("created_at"),
)

private fun ResultSet.device() = ExportDevice(
    platform = getString("platform"),
    model = getString("model"),
    osVersion = getString("os_version"),
    appVersion = getString("app_version"),
    lastSeenAt = instant("last_seen_at"),
)

private fun ResultSet.dataRequest() = ExportDataRequest(
    kind = getString("kind"),
    status = getString("status"),
    createdAt = instant("created_at"),
    dueAt = instant("due_at"),
    completedAt = instant("completed_at"),
)

private fun ResultSet.set() = ExportSet(
    position = getInt("s_position"),
    kind = getString("s_kind"),
    reps = intOrNull("reps"),
    weightKg = doubleOrNull("weight_kg"),
    durationSeconds = intOrNull("duration_seconds"),
    distanceM = intOrNull("distance_m"),
    completedAt = instant("s_completed_at"),
    isPr = getBoolean("is_pr"),
)

private fun ResultSet.personalRecord() = ExportPersonalRecord(
    exerciseId = getString("exercise_id"),
    kind = getString("kind"),
    value = doubleOrNull("value"),
    achievedAt = instant("achieved_at"),
)

private fun ResultSet.setting() = ExportExerciseSetting(
    exerciseId = getString("exercise_id"),
    restSeconds = intOrNull("rest_seconds"),
    repMin = intOrNull("rep_min"),
    repMax = intOrNull("rep_max"),
    incrementKg = doubleOrNull("increment_kg"),
)

private fun ResultSet.chatMessage() = ExportChatMessage(
    id = getString("id"),
    role = getString("role"),
    content = getString("content"),
    status = getString("status"),
    createdAt = instant("created_at"),
)

private fun ResultSet.card() = ExportCard(
    messageId = getString("message_id"),
    type = getString("type"),
    payload = getString("payload")?.let(Json::parseToJsonElement) ?: JsonNull,
    status = getString("status"),
    createdAt = instant("created_at"),
)

private fun ResultSet.report() = ExportReport(
    messageId = getString("message_id"),
    reason = getString("reason"),
    comment = getString("comment"),
    createdAt = instant("created_at"),
)

private fun ResultSet.memory() = ExportMemory(
    category = getString("category"),
    text = getString("text"),
    entities = list("entities"),
    severity = getString("severity"),
    source = getString("source"),
    status = getString("status"),
    createdAt = instant("created_at"),
    updatedAt = instant("updated_at"),
    expiresAt = instant("expires_at"),
)

private fun ResultSet.memoryEvent() = ExportMemoryEvent(action = getString("action"), createdAt = instant("created_at"))

private fun ResultSet.forgotten() = ExportForgottenTopic(
    topic = getString("topic"),
    reason = getString("reason"),
    createdAt = instant("created_at"),
)

private fun ResultSet.aiUsage() = ExportAiUsage(
    task = getString("task"),
    model = getString("model"),
    inputTokens = getInt("input_tokens"),
    outputTokens = getInt("output_tokens"),
    creditsCharged = getInt("credits_charged"),
    createdAt = instant("created_at"),
)
