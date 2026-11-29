// What a coach tool is (docs/plans/M10-interfaces.md §5): a JSON Schema the model sees, and a function from the
// model's raw arguments to a compact JSON result. Tools don't depend on the agent framework, so the loop behind
// CoachAgent can change without touching them. S1 ships the contract; the real tools come in S3a.
package app.yeahbuddy.server.companion.tools

import app.yeahbuddy.server.ai.AiCallContext
import app.yeahbuddy.server.ai.AiTool
import app.yeahbuddy.server.ai.AiToolCall
import app.yeahbuddy.server.companion.agent.TurnSink
import kotlinx.coroutines.CancellationException
import org.slf4j.LoggerFactory

interface CoachTool {
    /** Name, description and JSON Schema, exactly as the model sees them. */
    val definition: AiTool

    /**
     * Runs the call. [argumentsJson] is what the MODEL wrote: validate everything. Returns compact JSON for the model;
     * a bad call answers `{"error":"…"}` so the model can try again. Never log the arguments or the result.
     */
    suspend fun call(argumentsJson: String, context: ToolContext): String
}

/** The turn a tool runs in: the user comes from [call] (never from the model), cards go to [sink]. */
data class ToolContext(val call: AiCallContext, val sink: TurnSink) {
    val userId: String get() = requireNotNull(call.userId) { "coach tools run for a user" }
}

/** The tools of one turn, by name. Unknown names and crashing tools become error results, never exceptions. */
class Toolbox(tools: List<CoachTool>) {
    private val byName = tools.associateBy { it.definition.name }
    private val log = LoggerFactory.getLogger(Toolbox::class.java)

    init {
        require(byName.size == tools.size) { "tool names must be unique" }
    }

    val definitions: List<AiTool> = tools.map { it.definition }

    suspend fun call(call: AiToolCall, context: ToolContext): String {
        val tool = byName[call.name] ?: return UNKNOWN_TOOL
        return try {
            tool.call(call.argumentsJson, context)
        } catch (e: CancellationException) {
            throw e
        } catch (@Suppress("TooGenericExceptionCaught") e: Exception) {
            // Name and type only: the message may quote the arguments, and the arguments may quote the user.
            log.warn("coach_tool_failed tool={} error={}", call.name, e::class.simpleName)
            TOOL_FAILED
        }
    }

    companion object {
        const val UNKNOWN_TOOL = """{"error":"unknown tool"}"""
        const val TOOL_FAILED = """{"error":"tool_failed"}"""
    }
}
