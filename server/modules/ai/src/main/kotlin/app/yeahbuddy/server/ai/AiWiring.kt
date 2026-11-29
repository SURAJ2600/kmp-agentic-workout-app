// Builds the AI gateway for the API from config (application.conf `ai { }`) and decides, at START-UP, what is safe:
//
//   environment        dev extension found        provider
//   local / dev        dev policy + dev routes    key set -> OpenRouter; blank key or AI_PROVIDER=fake -> fake
//   staging / prod /   server refuses to start    key set -> OpenRouter; blank key or fake -> refuses to start
//   unset
//   no dev extension (the image) -> DenyAllAccessPolicy (402 for user-billed calls until M08), no dev routes
//
//   OLLAMA_BASE_URL set (M10, optional): `ollama/<name>` route ids go to a local Ollama server — local/dev only;
//   staging / prod / unset refuse to start with it set (dev code and an internal URL must never reach production).
//
// The key itself is never logged; the start-up line only says whether it is set.
package app.yeahbuddy.server.ai

import app.yeahbuddy.server.core.auth.DeployEnv
import app.yeahbuddy.server.core.http.IdempotencyStore
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.HttpTimeout
import io.ktor.server.config.ApplicationConfig
import org.slf4j.LoggerFactory
import java.time.Clock
import java.util.ServiceLoader
import org.jetbrains.exposed.v1.jdbc.Database as ExposedDatabase

/** `ai { }` in application.conf. [provider] is auto | openrouter | fake. */
data class AiSettings(
    val provider: String,
    val apiKey: String,
    val baseUrl: String,
    val appTitle: String,
    val referer: String,
    val gateway: AiGatewayConfig,
    /** Blank = off. e.g. `http://localhost:11434/v1`; local/dev only. */
    val ollamaBaseUrl: String = "",
) {
    override fun toString() = "AiSettings(provider=$provider, apiKey=${if (apiKey.isBlank()) "not set" else "set"})"

    companion object {
        fun from(config: ApplicationConfig) = AiSettings(
            provider = config.string("ai.provider"),
            apiKey = config.string("ai.openrouter.apiKey").trim(),
            baseUrl = config.string("ai.openrouter.baseUrl"),
            appTitle = config.string("ai.openrouter.appTitle"),
            referer = config.string("ai.openrouter.referer"),
            gateway = AiGatewayConfig(
                feeBasisPoints = config.string("ai.feeBasisPoints").toInt(),
                firstTokenMs = config.string("ai.timeouts.firstTokenMs").toLong(),
                attemptMs = config.string("ai.timeouts.attemptMs").toLong(),
                totalMs = config.string("ai.timeouts.totalMs").toLong(),
            ),
            ollamaBaseUrl = config.propertyOrNull("ai.ollama.baseUrl")?.getString()?.trim().orEmpty(),
        )

        private fun ApplicationConfig.string(path: String) = property(path).getString()
    }
}

/** The model provider chosen at start-up; [clients] are the HTTP clients to close on shutdown (none for the fake). */
class ChosenProvider internal constructor(val name: String, val provider: AiProvider, val clients: List<HttpClient>)

/** What the API gets: the gateway (built on first use, after the DB is connected) and the dev routes, if allowed. */
class AiApi internal constructor(
    db: () -> ExposedDatabase,
    private val chosen: ChosenProvider,
    val accessPolicy: AccessPolicy,
    val devExtension: DevAiExtension?,
    gatewayConfig: AiGatewayConfig,
) : AutoCloseable {
    val providerName: String get() = chosen.name

    val killSwitches: KillSwitches by lazy { KillSwitches(db()) }

    /** Safe to hand out during start-up (routes): the real gateway is built on the first call. */
    val gateway: AiGateway = LazyAiGateway {
        DefaultAiGateway(
            repository = AiRepository(db()),
            killSwitches = killSwitches,
            spendGuard = SpendGuard(db(), Clock.systemUTC()),
            access = accessPolicy,
            provider = chosen.provider,
            config = gatewayConfig,
        )
    }

    override fun close() {
        chosen.clients.forEach { it.close() }
    }
}

private class LazyAiGateway(create: () -> AiGateway) : AiGateway {
    private val real by lazy(create)

    override fun stream(ctx: AiCallContext, request: AiRequest) = real.stream(ctx, request)

    override suspend fun complete(ctx: AiCallContext, request: AiRequest) = real.complete(ctx, request)
}

object AiWiring {
    private val log = LoggerFactory.getLogger(AiWiring::class.java)
    private const val CONNECT_TIMEOUT_MS = 10_000L
    private const val NO_ENGINE_TIMEOUT = 0L // the gateway owns first-token / attempt / total timeouts

    /** Throws [IllegalStateException] (the server does not start) on an unsafe combination. */
    fun create(
        settings: AiSettings,
        env: DeployEnv?,
        db: () -> ExposedDatabase,
        extensions: List<DevAiExtension> = ServiceLoader.load(DevAiExtension::class.java).toList(),
    ): AiApi {
        val leaseMs = IdempotencyStore.IN_PROGRESS_LEASE.toMillis()
        check(settings.gateway.totalMs < leaseMs) {
            "ai.timeouts.totalMs (${settings.gateway.totalMs}) must stay below the idempotency lease ($leaseMs ms): " +
                "a slower AI call would let a retry with the same Idempotency-Key run it a second time"
        }
        val local = env == DeployEnv.LOCAL || env == DeployEnv.DEV
        val dev = devExtension(extensions, local, env)
        check(settings.ollamaBaseUrl.isBlank() || local) {
            "OLLAMA_BASE_URL is set but APP_ENV is ${env?.name?.lowercase() ?: "not set"}: Ollama is local/dev only"
        }
        val chosen = withOllama(provider(settings, local), settings.ollamaBaseUrl)
        val api = AiApi(db, chosen, dev?.accessPolicy() ?: DenyAllAccessPolicy, dev, settings.gateway)
        log.info("ai: provider={}, key={}", api.providerName, if (settings.apiKey.isBlank()) "not set" else "set")
        return api
    }

    /** With a base URL, `ollama/…` model ids go to Ollama and every other id to [base]. */
    private fun withOllama(base: ChosenProvider, baseUrl: String): ChosenProvider {
        if (baseUrl.isBlank()) return base
        val client = streamingClient()
        val ollama = OpenAiCompatibleProvider(client, baseUrl)
        val routing = PrefixRoutingProvider(base.provider, mapOf(OpenAiCompatibleProvider.OLLAMA_PREFIX to ollama))
        return ChosenProvider("${base.name}+ollama", routing, base.clients + client)
    }

    /** The env guard: dev-only code may run in local/dev only. */
    private fun devExtension(extensions: List<DevAiExtension>, local: Boolean, env: DeployEnv?): DevAiExtension? {
        check(extensions.size <= 1) { "More than one DevAiExtension on the classpath" }
        val dev = extensions.singleOrNull()
        check(dev == null || local) {
            "Dev-only AI code is on the classpath but APP_ENV is ${env?.name?.lowercase() ?: "not set"}. " +
                "It must never ship in an image (server/api/src/dev)."
        }
        return dev
    }

    private fun provider(settings: AiSettings, local: Boolean): ChosenProvider {
        val useFake = when (settings.provider) {
            "fake" -> true
            "openrouter" -> false
            "auto" -> settings.apiKey.isBlank()
            else -> error("ai.provider (AI_PROVIDER) '${settings.provider}' is not one of auto, openrouter, fake")
        }
        check(!useFake || local) {
            "No OpenRouter key (OPENROUTER_API_KEY) or AI_PROVIDER=fake outside local/dev: the fake model is local only"
        }
        check(useFake || settings.apiKey.isNotBlank()) { "ai.provider is openrouter but OPENROUTER_API_KEY is empty" }
        if (useFake) return ChosenProvider("fake", FakeAiProvider(::localFakeFailure), emptyList())
        val client = streamingClient()
        val openRouter =
            OpenRouterProvider(client, settings.apiKey, settings.baseUrl, settings.appTitle, settings.referer)
        return ChosenProvider("openrouter", openRouter, listOf(client))
    }

    private fun streamingClient() = HttpClient(CIO) {
        engine { requestTimeout = NO_ENGINE_TIMEOUT } // CIO's own 15 s default would cut a 45 s stream
        install(HttpTimeout) { connectTimeoutMillis = CONNECT_TIMEOUT_MS }
    }
}

/** Local demo of the fallback without a key: a route whose model id starts with `local/fail` fails like a 5xx. */
internal fun localFakeFailure(model: String): FakeFailure? =
    if (model.startsWith(LOCAL_FAIL_PREFIX)) FakeFailure(ProviderError.SERVER) else null

private const val LOCAL_FAIL_PREFIX = "local/fail"
