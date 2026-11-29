// Sends a model id to the provider registered for its prefix (`ollama/…` -> the local Ollama server) and every other
// id to the default provider (OpenRouter or the fake). The gateway, prices and routes don't know there are two.
package app.yeahbuddy.server.ai

import kotlinx.coroutines.flow.Flow

class PrefixRoutingProvider(private val default: AiProvider, private val byPrefix: Map<String, AiProvider>) :
    AiProvider {

    override fun stream(model: String, request: AiRequest, maxOutputTokens: Int): Flow<ProviderEvent> {
        val provider = byPrefix.entries.firstOrNull { model.startsWith(it.key) }?.value ?: default
        return provider.stream(model, request, maxOutputTokens)
    }
}
