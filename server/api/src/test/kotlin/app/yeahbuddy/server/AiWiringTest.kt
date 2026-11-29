// AiWiring's start-up rules (plan M09 S6): which provider and access policy each environment gets, and every unsafe
// combination that must stop the server: dev code outside local/dev, the fake model or a blank key in staging/prod.
// No database: the gateway is only built on first use.
package app.yeahbuddy.server

import app.yeahbuddy.server.ai.AccessDecision
import app.yeahbuddy.server.ai.AccessPolicy
import app.yeahbuddy.server.ai.AiGateway
import app.yeahbuddy.server.ai.AiGatewayConfig
import app.yeahbuddy.server.ai.AiSettings
import app.yeahbuddy.server.ai.AiWiring
import app.yeahbuddy.server.ai.DenyAllAccessPolicy
import app.yeahbuddy.server.ai.DenyReason
import app.yeahbuddy.server.ai.DevAiExtension
import app.yeahbuddy.server.core.auth.DeployEnv
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import io.ktor.server.config.ApplicationConfig
import io.ktor.server.routing.Route
import org.slf4j.LoggerFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import org.jetbrains.exposed.v1.jdbc.Database as ExposedDatabase

class AiWiringTest {

    private val devPolicy = object : AccessPolicy {
        override suspend fun reserve(request: app.yeahbuddy.server.ai.AccessRequest) =
            AccessDecision.Denied(DenyReason.CREDITS_EXHAUSTED)
    }
    private val devExtension = object : DevAiExtension {
        override fun accessPolicy() = devPolicy

        override fun Route.devRoutes(gateway: AiGateway) = Unit
    }
    private val noDb: () -> ExposedDatabase = { error("the DB is not touched at start-up") }

    private fun settings(provider: String = "auto", key: String = "", ollama: String = "") = AiSettings(
        provider = provider,
        apiKey = key,
        baseUrl = "https://openrouter.test/api/v1",
        appTitle = "YeahBuddy",
        referer = "https://yeahbuddy.invalid",
        gateway = AiGatewayConfig(),
        ollamaBaseUrl = ollama,
    )

    private fun create(settings: AiSettings, env: DeployEnv?, extensions: List<DevAiExtension> = emptyList()) =
        AiWiring.create(settings, env, noDb, extensions)

    // ---- local / dev ----

    @Test
    fun `local with the dev extension and no key - fake model, dev policy and dev routes`() {
        for (env in listOf(DeployEnv.LOCAL, DeployEnv.DEV)) {
            create(settings(), env, listOf(devExtension)).use { ai ->
                assertEquals("fake", ai.providerName)
                assertSame(devPolicy, ai.accessPolicy)
                assertSame(devExtension, ai.devExtension)
            }
        }
    }

    @Test
    fun `local with a key uses OpenRouter, unless AI_PROVIDER is fake`() {
        create(settings(key = "sk-or-test"), DeployEnv.LOCAL).use { assertEquals("openrouter", it.providerName) }
        create(settings("fake", "sk-or-test"), DeployEnv.LOCAL).use { assertEquals("fake", it.providerName) }
    }

    @Test
    fun `provider openrouter with a blank key refuses to start, even locally`() {
        val error = assertFailsWith<IllegalStateException> { create(settings("openrouter"), DeployEnv.LOCAL) }
        assertTrue("OPENROUTER_API_KEY" in error.message.orEmpty())
    }

    @Test
    fun `the default extension list is what ServiceLoader finds - the dev source set in tests`() {
        AiWiring.create(settings(), DeployEnv.LOCAL, noDb).use { ai ->
            assertEquals("app.yeahbuddy.server.dev.DevAi", ai.devExtension?.javaClass?.name)
            assertEquals("app.yeahbuddy.server.dev.DevAllowAllAccessPolicy", ai.accessPolicy.javaClass.name)
        }
    }

    @Test
    fun `local with OLLAMA_BASE_URL adds the Ollama route next to the chosen provider`() {
        create(settings(ollama = "http://localhost:11434/v1"), DeployEnv.LOCAL, listOf(devExtension)).use {
            assertEquals("fake+ollama", it.providerName)
        }
        create(settings(key = "sk-or-test", ollama = "http://localhost:11434/v1"), DeployEnv.DEV).use {
            assertEquals("openrouter+ollama", it.providerName)
        }
    }

    // ---- staging / prod / unset ----

    @Test
    fun `OLLAMA_BASE_URL outside local or dev stops the server`() {
        for (env in listOf(DeployEnv.STAGING, DeployEnv.PROD, null)) {
            val error = assertFailsWith<IllegalStateException>("env $env") {
                create(settings(key = "sk-or-test", ollama = "http://10.0.0.5:11434/v1"), env)
            }
            assertTrue("OLLAMA_BASE_URL" in error.message.orEmpty(), error.message)
            assertFalse("10.0.0.5" in error.message.orEmpty(), "the URL is not echoed")
        }
    }

    @Test
    fun `dev code outside local or dev stops the server`() {
        for (env in listOf(DeployEnv.STAGING, DeployEnv.PROD, null)) {
            val error = assertFailsWith<IllegalStateException>("env $env") {
                create(settings(key = "sk-or-test"), env, listOf(devExtension))
            }
            assertTrue("Dev-only AI code" in error.message.orEmpty())
        }
    }

    @Test
    fun `the image (no dev extension) with a key - OpenRouter and deny-all`() {
        create(settings(key = "sk-or-test"), DeployEnv.PROD).use { ai ->
            assertEquals("openrouter", ai.providerName)
            assertSame(DenyAllAccessPolicy, ai.accessPolicy)
            assertNull(ai.devExtension)
        }
    }

    @Test
    fun `no key or the fake model outside local or dev stops the server`() {
        for (env in listOf(DeployEnv.STAGING, DeployEnv.PROD, null)) {
            assertFailsWith<IllegalStateException>("blank key, $env") { create(settings(), env) }
            assertFailsWith<IllegalStateException>("fake, $env") { create(settings("fake", "sk-or-test"), env) }
        }
    }

    @Test
    fun `a total AI timeout as long as the idempotency lease stops the server`() {
        val slow = settings().copy(gateway = AiGatewayConfig(totalMs = 120_000))

        val error = assertFailsWith<IllegalStateException> { create(slow, DeployEnv.LOCAL, listOf(devExtension)) }

        assertTrue("idempotency lease" in error.message.orEmpty(), error.message)
        create(settings().copy(gateway = AiGatewayConfig(totalMs = 119_999)), DeployEnv.LOCAL).close()
    }

    @Test
    fun `an unknown provider name stops the server`() {
        assertFailsWith<IllegalStateException> { create(settings("gpt"), DeployEnv.LOCAL) }
    }

    // ---- config and logs ----

    @Test
    fun `application conf parses, and the test JVM never sees a real key`() {
        val settings = AiSettings.from(ApplicationConfig("application.conf"))

        assertEquals("fake", settings.provider, "the test task sets AI_PROVIDER=fake")
        assertEquals("", settings.apiKey, "the test task blanks OPENROUTER_API_KEY")
        assertEquals("https://openrouter.ai/api/v1", settings.baseUrl)
        assertEquals(AiGatewayConfig(550, 15_000, 45_000, 100_000), settings.gateway)
        assertEquals("", settings.ollamaBaseUrl, "Ollama is off unless OLLAMA_BASE_URL is set")
    }

    @Test
    fun `the start-up line says whether a key is set, never the key`() {
        val logger = LoggerFactory.getLogger(AiWiring::class.java) as Logger
        val appender = ListAppender<ILoggingEvent>().apply { start() }
        logger.addAppender(appender)
        try {
            create(settings(key = "sk-or-SECRET"), DeployEnv.PROD).close()
        } finally {
            logger.detachAppender(appender)
        }

        val lines = appender.list.map { it.formattedMessage }
        assertEquals(listOf("ai: provider=openrouter, key=set"), lines)
        assertFalse("SECRET" in settings(key = "sk-or-SECRET").toString())
    }
}
