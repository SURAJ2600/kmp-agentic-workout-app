// The phone's own language model, behind one small interface (PRD addendum: on-device AI vs OpenRouter routing).
// Android: ML Kit GenAI Prompt (Gemini Nano, androidApp's MlKitOnDeviceEngine); iOS: Apple Foundation Models (M10 S7b).
// Builds without one use UnavailableOnDeviceEngine. Nothing here downloads a model (M10 D20).
package app.yeahbuddy.ai

/** Can the phone run its model right now? Only [AVAILABLE] is used: a model still to download counts as missing. */
enum class OnDeviceAvailability { AVAILABLE, DOWNLOADABLE, DOWNLOADING, UNAVAILABLE }

interface OnDeviceEngine {
    suspend fun availability(): OnDeviceAvailability

    /** The model's answer to [prompt] under [instructions]; null = no answer. May throw (the caller catches). */
    suspend fun generateText(instructions: String, prompt: String): String?
}

/** No on-device model on this build or platform: every task is skipped. */
object UnavailableOnDeviceEngine : OnDeviceEngine {
    override suspend fun availability() = OnDeviceAvailability.UNAVAILABLE

    override suspend fun generateText(instructions: String, prompt: String): String? = null
}
