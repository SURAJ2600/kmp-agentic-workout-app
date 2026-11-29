// Kill switches (ai.kill_switches, is_off = true means OFF): admin turns parts of AI off without a deploy. Read fresh
// on every call (no cache), so a switch takes effect on the very next request.
//
//   all          every AI task
//   companion    every user-facing task (chat, photo)
//   task:<wire>  one task, e.g. task:photo
//   model:<id>   one model; the gateway then tries the route's fallback
package app.yeahbuddy.server.ai

import app.yeahbuddy.server.core.db.readCommitted
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.select

/** Kill switch keys: all | companion | task:<task> | model:<model id>. */
object SwitchKeys {
    const val ALL = "all"
    const val COMPANION = "companion"
    const val MODEL_PREFIX = "model:"
    private const val TASK_PREFIX = "task:"

    fun task(task: AiTask) = TASK_PREFIX + task.wire

    fun model(id: String) = MODEL_PREFIX + id
}

/** What /v1/config tells the apps (true = OFF), mapped to `ConfigResponse.KillSwitches` by the API. */
data class ConfigSwitches(val companion: Boolean, val photo: Boolean)

/** The keys that are switched off right now. */
data class KillSwitchState(val off: Set<String>) {
    fun blocksTask(task: AiTask): Boolean =
        SwitchKeys.ALL in off || SwitchKeys.task(task) in off || (task.userFacing && SwitchKeys.COMPANION in off)

    fun blocksModel(model: String): Boolean = SwitchKeys.model(model) in off

    fun configSwitches() = ConfigSwitches(companion = blocksTask(AiTask.CHAT), photo = blocksTask(AiTask.PHOTO))
}

class KillSwitches(private val db: Database) {

    suspend fun snapshot(): KillSwitchState = db.readCommitted {
        val off = KillSwitchRows.select(KillSwitchRows.key).where { KillSwitchRows.isOff eq true }
            .map { it[KillSwitchRows.key] }
        KillSwitchState(off.toSet())
    }
}
