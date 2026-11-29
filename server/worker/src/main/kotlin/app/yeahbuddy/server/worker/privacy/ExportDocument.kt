// The GDPR export file, schemaVersion 1 (plan M17-interfaces §1). An ALLOW-LIST: each class below names the only
// fields that leave the database, and ExportBuilder's SQL selects only those columns. Never in it: push tokens,
// install hashes, memory fingerprints, idempotency keys, other users' rows. Times are ISO-8601 UTC strings.
package app.yeahbuddy.server.worker.privacy

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import java.io.Writer

@Serializable
data class ExportAccount(
    val id: String,
    val email: String?,
    val authProvider: String,
    val displayName: String?,
    val country: String?,
    val timezone: String,
    val units: String,
    val createdAt: String?,
)

@Serializable
data class ExportProfile(
    val goal: String?,
    val experience: String?,
    val daysPerWeek: Int?,
    val trainingDays: List<String>,
    val sessionMinutes: Int?,
    val locationType: String?,
    val heightCm: Double?,
    val weightKg: Double?,
    val birthYear: Int?,
    val sex: String?,
    val onboardingCompletedAt: String?,
    val updatedAt: String?,
)

@Serializable
data class ExportConsent(
    val kind: String,
    val granted: Boolean,
    val policyVersion: String,
    val source: String,
    val createdAt: String?,
)

@Serializable
data class ExportDevice(
    val platform: String,
    val model: String?,
    val osVersion: String?,
    val appVersion: String?,
    val lastSeenAt: String?,
)

@Serializable
data class ExportDataRequest(
    val kind: String,
    val status: String,
    val createdAt: String?,
    val dueAt: String?,
    val completedAt: String?,
)

@Serializable
data class ExportWorkout(
    val id: String,
    val startedAt: String?,
    val endedAt: String?,
    val source: String,
    val programId: String?,
    val title: String?,
    val notes: String?,
    val caloriesEst: Int?,
    val exercises: List<ExportWorkoutExercise>,
)

@Serializable
data class ExportWorkoutExercise(
    val exerciseId: String,
    val position: Int,
    val notes: String?,
    val sets: List<ExportSet>,
)

@Serializable
data class ExportSet(
    val position: Int,
    val kind: String,
    val reps: Int?,
    val weightKg: Double?,
    val durationSeconds: Int?,
    val distanceM: Int?,
    val completedAt: String?,
    val isPr: Boolean,
)

@Serializable
data class ExportPersonalRecord(val exerciseId: String, val kind: String, val value: Double?, val achievedAt: String?)

@Serializable
data class ExportExerciseSetting(
    val exerciseId: String,
    val restSeconds: Int?,
    val repMin: Int?,
    val repMax: Int?,
    val incrementKg: Double?,
)

@Serializable
data class ExportCompanion(
    val name: String,
    val emoji: String,
    val personaPresetId: String,
    val tone: Int,
    val createdAt: String?,
    /** The coach's running summary of older chat (companion.conversation_summaries), if any. */
    val summary: String?,
)

@Serializable
data class ExportChatMessage(
    val id: String,
    val role: String,
    val content: String,
    val status: String,
    val createdAt: String?,
)

@Serializable
data class ExportCard(
    val messageId: String,
    val type: String,
    val payload: JsonElement,
    val status: String,
    val createdAt: String?,
)

@Serializable
data class ExportReport(val messageId: String, val reason: String, val comment: String?, val createdAt: String?)

@Serializable
data class ExportMemory(
    val category: String,
    val text: String,
    val entities: List<String>,
    val severity: String?,
    val source: String,
    val status: String,
    val createdAt: String?,
    val updatedAt: String?,
    val expiresAt: String?,
)

@Serializable
data class ExportMemoryEvent(val action: String, val createdAt: String?)

@Serializable
data class ExportForgottenTopic(val topic: String, val reason: String, val createdAt: String?)

@Serializable
data class ExportAiUsage(
    val task: String,
    val model: String,
    val inputTokens: Int,
    val outputTokens: Int,
    val creditsCharged: Int,
    val createdAt: String?,
)

/**
 * Writes one JSON document piece by piece, so a 12-month chat never sits in memory as a whole. Each value is encoded
 * by kotlinx.serialization (correct JSON escaping); this class only adds the braces, keys and commas around them.
 */
internal class JsonStreamWriter(private val out: Writer) {
    private val firstInScope = ArrayDeque<Boolean>()

    fun document(block: JsonStreamWriter.() -> Unit) = scope('{', '}', block)

    fun obj(name: String, block: JsonStreamWriter.() -> Unit) {
        key(name)
        scope('{', '}', block)
    }

    fun <T> value(name: String, serializer: KSerializer<T>, value: T) {
        key(name)
        out.write(json.encodeToString(serializer, value))
    }

    /** `"name": [ … ]`; [fill] gets an `emit` to call once per item, as rows arrive. */
    fun <T> array(name: String, serializer: KSerializer<T>, fill: ((T) -> Unit) -> Unit) {
        key(name)
        scope('[', ']') {
            fill { item ->
                separator()
                out.write(json.encodeToString(serializer, item))
            }
        }
    }

    private fun key(name: String) {
        separator()
        out.write(json.encodeToString(String.serializer(), name))
        out.write(":")
    }

    private fun separator() {
        if (firstInScope.last()) firstInScope[firstInScope.lastIndex] = false else out.write(",")
    }

    private fun scope(open: Char, close: Char, block: JsonStreamWriter.() -> Unit) {
        out.append(open)
        firstInScope.addLast(true)
        block()
        firstInScope.removeLast()
        out.append(close)
    }

    private companion object {
        val json = Json { encodeDefaults = true }
    }
}
