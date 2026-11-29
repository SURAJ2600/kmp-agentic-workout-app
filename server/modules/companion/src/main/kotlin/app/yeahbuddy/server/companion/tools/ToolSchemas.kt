// The coach tools as the model sees them: name, one-line purpose and JSON Schema (docs/plans/M10-interfaces.md §5;
// the memory tools: M11-interfaces.md §3). The schemas help the model; the tools still validate every argument.
package app.yeahbuddy.server.companion.tools

import app.yeahbuddy.model.memory.MemoryCategory
import app.yeahbuddy.model.memory.MemoryLimits
import app.yeahbuddy.server.ai.AiTool
import app.yeahbuddy.server.memory.EntityVocabulary
import app.yeahbuddy.server.memory.MemoryRules
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

object ToolSchemas {
    const val SEARCH = "search_exercises"
    const val HISTORY = "get_history"
    const val PROPOSE = "propose_workout"
    const val SAVE_MEMORY = "save_memory"
    const val UPDATE_MEMORY = "update_memory"
    const val FORGET_MEMORY = "forget_memory"

    val PPL_TAGS = listOf("push", "pull", "legs", "core", "cardio", "full_body")
    val BODY_PARTS = listOf("chest", "back", "shoulders", "arms", "legs", "core", "full_body", "cardio")
    const val QUERY_MAX = 60
    const val EQUIPMENT_MAX = 40
    const val SEARCH_LIMIT_MAX = 10

    val SEVERITIES = MemoryRules.severities.toList()
    val EQUIPMENT = EntityVocabulary.equipment.sorted()
    const val ENTITIES_MAX = 8
    const val REF_MAX = 6 // "m" + up to 5 digits
    private const val TEXT_MAX = MemoryLimits.TEXT_MAX
    private const val ENTITY_MAX = MemoryRules.ENTITY_MAX_LENGTH

    val search = AiTool(
        SEARCH,
        "Find exercises in the app's library. Returns ids to use in propose_workout, and contraindications.",
        schema(
            """
            {"type":"object","additionalProperties":false,"properties":{
              "query":{"type":"string","maxLength":$QUERY_MAX,"description":"words in the exercise name"},
              "pplTag":{"type":"string","enum":${list(PPL_TAGS)},"description":"full_body = any split"},
              "bodyPart":{"type":"string","enum":${list(BODY_PARTS)}},
              "equipment":{"type":"string","maxLength":$EQUIPMENT_MAX,"description":"e.g. barbell, dumbbell, body only"},
              "limit":{"type":"integer","minimum":1,"maximum":$SEARCH_LIMIT_MAX,"default":${ExerciseQuery.DEFAULT_LIMIT}}
            }}
            """,
        ),
    )

    val history = AiTool(
        HISTORY,
        "The user's logged workouts of the last days (newest first), optionally for one exercise.",
        schema(
            """
            {"type":"object","additionalProperties":false,"properties":{
              "exerciseId":{"type":"string","format":"uuid"},
              "days":{"type":"integer","minimum":1,"maximum":${HistoryRequest.MAX_DAYS},"default":${HistoryRequest.DEFAULT_DAYS}}
            }}
            """,
        ),
    )

    val propose = AiTool(
        PROPOSE,
        "Show the user a workout plan card they can start. Use only exercise ids from search_exercises.",
        schema(
            """
            {"type":"object","additionalProperties":false,"required":["title","exercises"],"properties":{
              "title":{"type":"string","minLength":1,"maxLength":${PlanValidator.TITLE_MAX}},
              "exercises":{"type":"array","minItems":1,"maxItems":${PlanValidator.MAX_EXERCISES},"items":{
                "type":"object","additionalProperties":false,
                "required":["exerciseId","sets","repMin","repMax"],"properties":{
                  "exerciseId":{"type":"string","format":"uuid"},
                  "sets":{"type":"integer","minimum":${PlanValidator.SETS.first},"maximum":${PlanValidator.SETS.last}},
                  "repMin":{"type":"integer","minimum":${PlanValidator.REPS.first},"maximum":${PlanValidator.REPS.last}},
                  "repMax":{"type":"integer","minimum":${PlanValidator.REPS.first},"maximum":${PlanValidator.REPS.last}},
                  "restSeconds":{"type":["integer","null"],"minimum":${PlanValidator.REST.first},"maximum":${PlanValidator.REST.last}},
                  "note":{"type":["string","null"],"maxLength":${PlanValidator.NOTE_MAX}}
                }}}
            }}
            """,
        ),
    )

    val saveMemory = AiTool(
        SAVE_MEMORY,
        "Remember a lasting fact the user told you about themselves " +
            "(injury, gear, goal, preference, diet, schedule). status blocked = the user removed it earlier: " +
            "don't save it again unless they say it again; " +
            "limit_reached = memory full.",
        schema(
            """
            {"type":"object","additionalProperties":false,"required":["category","text"],"properties":{
              "category":{"type":"string","enum":${list(MemoryCategory.ALL)}},
              "text":{"type":"string","minLength":1,"maxLength":$TEXT_MAX,"description":"short, in the user's words"},
              "entities":{"type":"array","maxItems":$ENTITIES_MAX,"items":{"type":"string","maxLength":$ENTITY_MAX},
                "description":"body areas, sides or muscles, e.g. knee, left"},
              "severity":{"type":"string","enum":${list(SEVERITIES)},"description":"injury only"},
              "expiresInDays":{"type":"integer","minimum":${MemoryLimits.EXPIRES_DAYS.first},
                "maximum":${MemoryLimits.EXPIRES_DAYS.last},"description":"short-lived facts, e.g. sore today = 3"},
              "equipment":{"type":"object","additionalProperties":false,"description":"equipment only","properties":{
                "has":{"type":"array","items":{"type":"string","enum":${list(EQUIPMENT)}}},
                "lacks":{"type":"array","items":{"type":"string","enum":${list(EQUIPMENT)}}}
              }}
            }}
            """,
        ),
    )

    val updateMemory = AiTool(
        UPDATE_MEMORY,
        "Change a remembered fact, by its ref from <user_facts> (e.g. m3) or from save_memory.",
        schema(
            """
            {"type":"object","additionalProperties":false,"required":["ref"],"properties":{
              "ref":{"type":"string","maxLength":$REF_MAX},
              "text":{"type":"string","minLength":1,"maxLength":$TEXT_MAX},
              "category":{"type":"string","enum":${list(MemoryCategory.ALL)}},
              "severity":{"type":"string","enum":${list(SEVERITIES)}},
              "expiresInDays":{"type":"integer","minimum":${MemoryLimits.EXPIRES_DAYS.first},
                "maximum":${MemoryLimits.EXPIRES_DAYS.last}}
            }}
            """,
        ),
    )

    val forgetMemory = AiTool(
        FORGET_MEMORY,
        "Stop using a remembered fact that is no longer true (e.g. an injury that healed), by its ref.",
        schema(
            """
            {"type":"object","additionalProperties":false,"required":["ref"],"properties":{
              "ref":{"type":"string","maxLength":$REF_MAX}
            }}
            """,
        ),
    )

    private fun list(values: List<String>) = values.joinToString(",", "[", "]") { "\"$it\"" }

    private fun schema(json: String): JsonObject = Json.parseToJsonElement(json).jsonObject
}
