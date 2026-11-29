// The shared OnDeviceEngine on Android: ML Kit's GenAI Prompt API, which runs Gemini Nano through AICore on phones
// that have it (Pixel 9+, recent Galaxy flagships…). Everywhere else (emulators, older phones) checkStatus() says
// UNAVAILABLE or throws, and the shared code hides what it would have written. It never calls download() (M10 D20):
// DOWNLOADABLE / DOWNLOADING are reported as they are and the shared code treats them as unavailable.
package app.yeahbuddy.android.ai

import app.yeahbuddy.ai.OnDeviceAvailability
import app.yeahbuddy.ai.OnDeviceEngine
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.prompt.Generation
import com.google.mlkit.genai.prompt.GenerativeModel

class MlKitOnDeviceEngine(private val newClient: () -> GenerativeModel = { Generation.getClient() }) : OnDeviceEngine {
    // Made on first use, so app start never touches AICore.
    private val model: GenerativeModel by lazy { newClient() }

    override suspend fun availability(): OnDeviceAvailability = availabilityOf(model.checkStatus())

    /** One prompt: the instructions, a blank line, then the task's facts (system prompts aren't on every phone). */
    override suspend fun generateText(instructions: String, prompt: String): String? =
        model.generateContent("$instructions\n\n$prompt").candidates.firstOrNull()?.text

    companion object {
        /** ML Kit's FeatureStatus int → ours; anything unknown counts as unavailable. */
        fun availabilityOf(status: Int): OnDeviceAvailability = when (status) {
            FeatureStatus.AVAILABLE -> OnDeviceAvailability.AVAILABLE
            FeatureStatus.DOWNLOADABLE -> OnDeviceAvailability.DOWNLOADABLE
            FeatureStatus.DOWNLOADING -> OnDeviceAvailability.DOWNLOADING
            else -> OnDeviceAvailability.UNAVAILABLE
        }
    }
}
