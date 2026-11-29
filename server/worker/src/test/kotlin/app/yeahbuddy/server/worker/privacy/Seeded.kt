// Test data for the privacy jobs: one user with a row in EVERY table that holds a user_id (plus identity.users), all
// written as the owner. HardDeleteIT compares SEEDED_TABLES with information_schema, so a new user_id table fails it
// until it is seeded here (and erased by the job).
package app.yeahbuddy.server.worker.privacy

import app.yeahbuddy.server.core.db.TestPostgres.run
import java.sql.Connection
import java.util.UUID

/** What [seedEverything] wrote that must never appear in an export (and the ids a test checks). */
internal class Seeded(val uid: String, val exportRequest: UUID) {
    val pushToken = "push-token-$uid"
    val installHash = "install-hash-$uid"
    val requestHash = "idem-hash-$uid"
    val chatText = "my knee hurts $uid"
}

/** Every table with a user_id column that [seedEverything] fills (schema.table). */
internal val SEEDED_TABLES = setOf(
    "ai.ai_calls", "companion.cards", "companion.chat_messages", "companion.companions",
    "companion.conversation_summaries", "companion.message_reports", "identity.consents", "identity.data_requests",
    "identity.devices", "identity.export_files", "identity.user_profiles", "memory.consolidation_state",
    "memory.forgotten", "memory.memories", "memory.memory_events", "ops.idempotency_keys", "sync.applied_changes",
    "training.personal_records", "training.sets", "training.user_exercise_settings", "training.workout_exercises",
    "training.workouts",
)

internal fun Connection.seedExercise(): UUID = UUID.randomUUID().also { id ->
    run(
        "INSERT INTO catalog.exercises (id, slug, name, body_part, equipment, level, category) " +
            "VALUES ('$id', 'ex-$id', 'Row $id', 'back', 'barbell', 'beginner', 'strength')",
    )
}

internal fun Connection.seedUser(uid: String, provider: String = "google", status: String = "active") = run(
    "INSERT INTO identity.users (id, email, auth_provider, display_name, status, last_active_at) " +
        "VALUES ('$uid', ${if (provider == "anonymous") "NULL" else "'$uid@example.com'"}, '$provider', " +
        "'Name $uid', '$status', now())",
)

/** A user in [status] with data in every area: the export reads it all, the hard delete must erase it all. */
@Suppress("LongMethod") // one INSERT per table, on purpose in one place
internal fun Connection.seedEverything(uid: String, exercise: UUID, status: String = "active"): Seeded {
    seedUser(uid, status = status)
    val seeded = Seeded(uid, exportRequest = UUID.randomUUID())
    val (workout, tombstoned, workoutExercise) = List(3) { UUID.randomUUID() }
    val (set, userMessage, reply) = List(3) { UUID.randomUUID() }
    val memory = UUID.randomUUID()
    val fingerprint = "encode(sha256(convert_to('$uid', 'UTF8')), 'hex')"
    run(
        """
        INSERT INTO identity.user_profiles (user_id, goal, height_cm, weight_kg, training_days)
            VALUES ('$uid', 'build_muscle', 180.5, 82.25, '{1,3,5}');
        INSERT INTO identity.consents (id, user_id, kind, granted, policy_version, source)
            VALUES (gen_random_uuid(), '$uid', 'health_ai', true, 'health-ai-2026-11', 'android');
        INSERT INTO identity.devices (id, user_id, install_id_hash, platform, model, push_token, push_enabled)
            VALUES (gen_random_uuid(), '$uid', '${seeded.installHash}', 'android', 'Pixel 8', '${seeded.pushToken}', true);
        INSERT INTO identity.data_requests (id, user_id, kind, status, completed_at)
            VALUES ('${seeded.exportRequest}', '$uid', 'export', 'done', now());
        INSERT INTO identity.export_files (request_id, user_id, body, byte_size, expires_at)
            VALUES ('${seeded.exportRequest}', '$uid', '\x00', 1, now() + interval '7 days');
        INSERT INTO training.workouts (id, user_id, started_at, source, title) VALUES
            ('$workout', '$uid', now() - interval '1 day', 'empty', 'Push day $uid');
        INSERT INTO training.workouts (id, user_id, started_at, source, title, deleted) VALUES
            ('$tombstoned', '$uid', now(), 'empty', 'Tombstoned $uid', true);
        INSERT INTO training.workout_exercises (id, workout_id, user_id, exercise_id, position)
            VALUES ('$workoutExercise', '$workout', '$uid', '$exercise', 0);
        INSERT INTO training.sets (id, workout_exercise_id, user_id, position, reps, weight_kg, completed_at)
            VALUES ('$set', '$workoutExercise', '$uid', 0, 8, 60, now());
        INSERT INTO training.personal_records (id, user_id, exercise_id, kind, value, set_id, achieved_at)
            VALUES (gen_random_uuid(), '$uid', '$exercise', 'max_weight', 60, '$set', now());
        INSERT INTO training.user_exercise_settings (id, user_id, exercise_id, rest_seconds)
            VALUES (gen_random_uuid(), '$uid', '$exercise', 90);
        INSERT INTO sync.applied_changes (user_id, change_id) VALUES ('$uid', gen_random_uuid());
        INSERT INTO companion.companions (user_id, name, emoji, persona_preset_id, tone)
            VALUES ('$uid', 'Rex', 'R', '0193a000-0000-7000-8000-000000000002', 50);
        INSERT INTO companion.chat_messages (id, user_id, role, content, status, created_at) VALUES
            ('$userMessage', '$uid', 'user', '${seeded.chatText}', 'complete', now() - interval '1 minute'),
            ('$reply', '$uid', 'assistant', 'take it easy $uid', 'complete', now());
        INSERT INTO companion.conversation_summaries (user_id, summary, covers_until_id)
            VALUES ('$uid', 'summary of $uid', '$reply');
        INSERT INTO companion.cards (id, user_id, message_id, type, payload)
            VALUES (gen_random_uuid(), '$uid', '$reply', 'plan', '{"title":"Legs"}');
        INSERT INTO companion.message_reports (id, message_id, user_id, reason)
            VALUES (gen_random_uuid(), '$reply', '$uid', 'wrong');
        INSERT INTO memory.memories (id, user_id, category, text, entities, source, source_message_id, fingerprint)
            VALUES ('$memory', '$uid', 'injury', 'Sore knee $uid', '{knee}', 'chat', '$userMessage', $fingerprint);
        INSERT INTO memory.memory_events (id, user_id, memory_id, action, actor, source_message_id)
            VALUES (gen_random_uuid(), '$uid', '$memory', 'created', 'companion', '$userMessage');
        INSERT INTO memory.forgotten (id, user_id, fingerprint, topic, reason)
            VALUES (gen_random_uuid(), '$uid', $fingerprint, 'injury:knee', 'deleted');
        INSERT INTO memory.consolidation_state (user_id, consolidated_until) VALUES ('$uid', now());
        INSERT INTO ai.ai_calls (id, user_id, task, model, billed_to, status, input_tokens) VALUES
            (gen_random_uuid(), '$uid', 'chat', 'test/model', 'user', 'ok', 120),
            (gen_random_uuid(), '$uid', 'memory_upkeep', 'test/model', 'user', 'ok', 30);
        INSERT INTO ops.idempotency_keys (key, user_id, route, request_hash, status_code)
            VALUES (gen_random_uuid(), '$uid', 'POST /v1/me/export', '${seeded.requestHash}', 202);
        """.trimIndent(),
    )
    return seeded
}

/** The user's memory fingerprint as [seedEverything] wrote it (sha256 hex of the uid). */
internal fun fingerprintOf(uid: String): String =
    java.security.MessageDigest.getInstance("SHA-256").digest(uid.toByteArray()).joinToString("") { "%02x".format(it) }
