// The ML Kit adapter with ML Kit's model mocked (no AICore on a build machine): status ints map to the shared
// availability, a prompt is the instructions plus the facts, the client is made only on first use and no download is
// ever started.
package app.yeahbuddy.android.ai

import app.yeahbuddy.ai.OnDeviceAvailability
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.prompt.GenerateContentResponse
import com.google.mlkit.genai.prompt.GenerativeModel
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class MlKitOnDeviceEngineTest {
    private val model = mockk<GenerativeModel>(relaxed = true)
    private var clients = 0
    private val engine = MlKitOnDeviceEngine {
        clients++
        model
    }

    @Test
    fun given_eachMlKitStatus_when_checked_then_theSharedAvailability() = runTest {
        val cases = mapOf(
            FeatureStatus.AVAILABLE to OnDeviceAvailability.AVAILABLE,
            FeatureStatus.DOWNLOADABLE to OnDeviceAvailability.DOWNLOADABLE,
            FeatureStatus.DOWNLOADING to OnDeviceAvailability.DOWNLOADING,
            FeatureStatus.UNAVAILABLE to OnDeviceAvailability.UNAVAILABLE,
            42 to OnDeviceAvailability.UNAVAILABLE,
        )
        cases.forEach { (status, expected) ->
            coEvery { model.checkStatus() } returns status

            assertEquals(expected, engine.availability())
        }
        verify(exactly = 0) { model.download() }
    }

    @Test
    fun given_aPrompt_when_generated_then_instructionsAndFactsInOnePrompt_andTheFirstCandidatesText() = runTest {
        val response = mockk<GenerateContentResponse> {
            every { candidates } returns listOf(mockk { every { text } returns "Strong session." })
        }
        coEvery { model.generateContent(any<String>()) } returns response

        assertEquals("Strong session.", engine.generateText("Be brief.", "Sets: 18"))
        coVerify { model.generateContent("Be brief.\n\nSets: 18") }
    }

    @Test
    fun given_noCandidates_when_generated_then_null() = runTest {
        val response = mockk<GenerateContentResponse> { every { candidates } returns emptyList() }
        coEvery { model.generateContent(any<String>()) } returns response

        assertNull(engine.generateText("Be brief.", "Sets: 18"))
    }

    @Test
    fun given_theEngine_when_created_then_noClientUntilFirstUse() = runTest {
        assertEquals(0, clients)
        coEvery { model.checkStatus() } returns FeatureStatus.UNAVAILABLE

        engine.availability()
        engine.availability()

        assertEquals(1, clients)
    }
}
