// The model-id grammar the routes/prices forms accept (same regex as the ai.model_prices CHECK in V011). The dev-only
// Ollama ids (`ollama/<name>:<tag>`, plan M10 D21) must fit it, or a local route to Ollama could not be saved.
package app.yeahbuddy.server.admin

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ModelIdsTest {

    @Test
    fun openRouterAndOllamaIds_areValid() {
        listOf("google/gemini-3-flash", "anthropic/claude-haiku-4.5", "ollama/qwen3:4b", "ollama/llama3.2")
            .forEach { assertTrue(ModelIds.isValid(it), it) }
    }

    @Test
    fun idsWithoutVendorOrWithSpacesOrUppercaseVendor_areInvalid() {
        listOf("qwen3:4b", "ollama/", "Ollama/qwen3", "ollama/qwen 3", "ollama/q/x")
            .forEach { assertFalse(ModelIds.isValid(it), it) }
    }
}
