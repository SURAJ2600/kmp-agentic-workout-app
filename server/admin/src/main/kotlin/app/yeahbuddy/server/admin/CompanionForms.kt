// Form parsing for the coach pages (M10 S10). Limits mirror V012's and V015's CHECKs (and the 2,000-char prompt cap,
// plan §5 #11), so the admin gets a clear 422 message instead of a database error. Every problem is reported at once.
package app.yeahbuddy.server.admin

import io.ktor.http.Parameters
import java.time.OffsetDateTime

/** POST /companion/personas/{id}. [sampleLine] is the coach style's preview line in the setup screen. */
data class PersonaForm(
    val name: String,
    val description: String,
    val systemPrompt: String,
    val sampleLine: String,
    val active: Boolean,
    val expectedUpdatedAt: OffsetDateTime?,
    val reason: String?,
)

/** POST /companion/settings. */
data class ChatLimitsForm(
    val messagesPerMinute: Int,
    val maxModelCalls: Int,
    val historyMessages: Int,
    val expectedUpdatedAt: OffsetDateTime?,
    val reason: String?,
)

object CompanionForms {
    const val NAME_MAX = 40
    const val DESCRIPTION_MAX = 120
    const val PROMPT_MAX = 2_000
    const val SAMPLE_MAX = 160
    val MESSAGES_PER_MINUTE = 1..60
    val MAX_MODEL_CALLS = 1..6
    val HISTORY_MESSAGES = 0..50

    fun persona(form: Parameters): PersonaForm {
        val p = Problems()
        val name = p.need(text(form, "name", NAME_MAX), "Name: 1–$NAME_MAX characters.")
        val description = p.need(
            text(form, "description", DESCRIPTION_MAX),
            "Description: 1–$DESCRIPTION_MAX characters.",
        )
        val prompt = p.need(text(form, "system_prompt", PROMPT_MAX), "Prompt: 1–$PROMPT_MAX characters.")
        val sample = p.need(text(form, "sample_line", SAMPLE_MAX), "Sample line: 1–$SAMPLE_MAX characters.")
        val reason = AiForms.reason(form, p)
        return p.result {
            PersonaForm(
                name = name!!,
                description = description!!,
                systemPrompt = prompt!!,
                sampleLine = sample!!,
                active = form["active"] != null,
                expectedUpdatedAt = AiForms.stamp(form),
                reason = reason,
            )
        }
    }

    fun limits(form: Parameters): ChatLimitsForm {
        val p = Problems()
        val perMinute = p.need(int(form, "messages_per_minute", MESSAGES_PER_MINUTE), "Messages per minute: 1–60.")
        val calls = p.need(int(form, "max_model_calls", MAX_MODEL_CALLS), "Model calls per message: 1–6.")
        val history = p.need(int(form, "history_messages", HISTORY_MESSAGES), "History messages: 0–50.")
        val reason = AiForms.reason(form, p)
        return p.result { ChatLimitsForm(perMinute!!, calls!!, history!!, AiForms.stamp(form), reason) }
    }

    /** Trimmed, 1..[max] characters (CRLF from a textarea becomes LF), or null. */
    private fun text(form: Parameters, name: String, max: Int): String? =
        form[name]?.replace("\r\n", "\n")?.trim()?.takeIf { it.length in 1..max }

    private fun int(form: Parameters, name: String, range: IntRange): Int? =
        form[name]?.trim()?.toIntOrNull()?.takeIf { it in range }
}
