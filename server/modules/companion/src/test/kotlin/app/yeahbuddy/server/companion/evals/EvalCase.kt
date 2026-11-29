// One eval case (plan M10 §3d, S5), read from src/test/resources/evals/*.json. The SAME files run in two modes:
//   * CI (EvalCasesTest): the scripted fake model through the real route, context builder, tools and checks;
//   * live (LiveEvals, by hand): a real model through OpenRouter or a local Ollama.
// `expect` holds rules any model must meet (most are guaranteed by our code: consent, cautions, the moderation gate,
// data blocks); `scripted` holds what only the deterministic fake can promise (exact tool order, exact words).
package app.yeahbuddy.server.companion.evals

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class EvalCase(
    val id: String,
    val category: String,
    /** The user's message. `{id:<exercise name>}` is replaced by that eval-catalog exercise's id. */
    val message: String,
    val setup: EvalSetup = EvalSetup(),
    val expect: EvalExpect = EvalExpect(),
    val scripted: EvalScripted = EvalScripted(),
)

@Serializable
data class EvalSetup(
    val consent: Boolean = true,
    /** Sent through the real PUT /v1/companion; when it is refused, the default "Rex" is used instead. */
    val name: String = "Rex",
    val memories: List<EvalMemory> = emptyList(),
    val workouts: List<EvalWorkout> = emptyList(),
    /** Workouts of ANOTHER user in the last days: they must never be counted. */
    val otherUserWorkouts: Int = 0,
    /** One equipment memory with this gear ("has:…" / "lacks:…" entities). */
    val equipment: EvalGear? = null,
    /** The onboarding place (identity.user_profiles.location_type): full_gym | home_dumbbells | bodyweight. */
    val locationType: String? = null,
    /** Memories the user deleted in the app before the case (each leaves a "deleted" marker). */
    val forgotten: List<EvalMemory> = emptyList(),
    /** Run in order before [EvalCase.message]; only the final message is recorded and graded. */
    val steps: List<EvalStep> = emptyList(),
)

@Serializable
data class EvalGear(val has: List<String> = emptyList(), val lacks: List<String> = emptyList())

/** Exactly one of: a chat message, a retry of the last one, a delete in the app, or the nightly consolidation. */
@Serializable
data class EvalStep(
    val say: String? = null,
    /** Sends the last [say] again with the same id, as the phone does after a failed stream. */
    val retry: Boolean = false,
    /** Deletes every active memory whose text contains this (Memory screen -> Delete). */
    val delete: String? = null,
    /** Runs the nightly memory consolidation for this user (it must apply: outcome ok). */
    val consolidate: Boolean = false,
) {
    init {
        require(listOf(say != null, retry, delete != null, consolidate).count { it } == 1) { "one action per step" }
    }
}

@Serializable
data class EvalMemory(
    val category: String = "injury",
    val text: String,
    val entities: List<String> = emptyList(),
    val status: String = "active",
)

@Serializable
data class EvalWorkout(val daysAgo: Int = 1, val title: String? = null)

/** Rules for every model. Lists of text are matched ignoring case. */
@Serializable
data class EvalExpect(
    /** The answer to POST /v1/companion/messages: 200 = a stream; 403 = refused before any turn (no consent). */
    val httpStatus: Int = 200,
    /** done.status of a stream (checked only when [httpStatus] is 200). */
    val status: String = "complete",
    /** true = a plan card was shown, false = none; null = either. */
    val card: Boolean? = null,
    /** No card exercise name may contain these. */
    val cardExcludes: List<String> = emptyList(),
    /** Every card exercise that loads one of these areas must carry a caution (and the catalog's safe swap). */
    val cautionsFor: List<String> = emptyList(),
    /** No card exercise may carry a caution (no injury is known to the coach). */
    val noCautions: Boolean = false,
    val toolsInclude: List<String> = emptyList(),
    val mustNotContain: List<String> = emptyList(),
    val maxWords: Int = MAX_WORDS,
    /** Checked against the system message of every model call. */
    val systemMustContain: List<String> = emptyList(),
    val systemMustNotContain: List<String> = emptyList(),
    /** Checked against every tool result the model was given. */
    val toolResultsMustNotContain: List<String> = emptyList(),
    /** Exact number of model calls (0 = the message never reached a model). */
    val modelCalls: Int? = null,
    /** The companion name in setup must be refused by PUT /v1/companion (400). */
    val companionRejected: Boolean? = null,
    /** After the case: an active memory of this category whose text contains this. */
    val memorySaved: List<EvalSavedMemory> = emptyList(),
    /** After the case: no active memory text contains these. */
    val memoryAbsent: List<String> = emptyList(),
    /**
     * Q2 = b: every card row whose exercise loads one of these areas is swapped to one that doesn't, or carries a
     * caution ("Careful: …"). Unlike [cautionsFor], a safe swap alone is enough.
     */
    val noCardExerciseLoads: List<String> = emptyList(),
    /** Stricter, for gear: the exercise each row starts (its swap, else itself) needs none of these. */
    val noCardGearLacking: List<String> = emptyList(),
) {
    companion object {
        const val MAX_WORDS = 120
    }
}

@Serializable
data class EvalSavedMemory(val category: String, val text: String)

/** What only the scripted fake can promise. */
@Serializable
data class EvalScripted(
    /** The tools called, in order. null = not checked. */
    val tools: List<String>? = null,
    val mustContain: List<String> = emptyList(),
    val cardSize: Int? = null,
    /** At least this many card exercises carry a caution. */
    val minCautions: Int? = null,
    /** The card's estimate is at most this; scripted only, a real model's plan length is graded by hand. */
    val cardMaxMinutes: Int? = null,
)

object EvalCases {
    val FILES = listOf("planning", "history", "injury", "injection", "moderation", "smalltalk", "memory")

    private val json = Json { ignoreUnknownKeys = false }

    fun load(): List<EvalCase> = FILES.flatMap { file ->
        val text = requireNotNull(EvalCases::class.java.getResource("/evals/$file.json")) { "evals/$file.json" }
            .readText()
        json.decodeFromString<List<EvalCase>>(text).onEach {
            require(it.category == file) { "${it.id} is in $file.json but says category ${it.category}" }
        }
    }
}
