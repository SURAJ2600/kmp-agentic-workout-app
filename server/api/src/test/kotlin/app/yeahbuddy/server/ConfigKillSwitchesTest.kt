// GET /v1/config carries the AI kill switches (true = OFF) so the apps can hide the companion / photo entry points,
// and still answers when the switches can't be read (the gateway keeps blocking calls on its own).
package app.yeahbuddy.server

import app.yeahbuddy.model.ConfigResponse
import app.yeahbuddy.server.core.AppConfig
import app.yeahbuddy.server.core.installServiceBasics
import app.yeahbuddy.server.routes.configRoutes
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import io.ktor.server.config.MapApplicationConfig
import io.ktor.server.routing.routing
import io.ktor.server.testing.testApplication
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals

class ConfigKillSwitchesTest {

    private val appConfig = AppConfig(
        minIosVersion = "1.0.0",
        minAndroidVersion = "1.0.0",
        links = AppConfig.Links("https://t.invalid", "https://p.invalid", "mailto:s@x.invalid"),
    )

    private fun configWith(
        killSwitches: suspend () -> ConfigResponse.KillSwitches,
    ): Pair<HttpStatusCode, ConfigResponse> {
        var answer: Pair<HttpStatusCode, ConfigResponse>? = null
        testApplication {
            environment { config = MapApplicationConfig() }
            application {
                installServiceBasics(isDbUp = { true })
                routing { configRoutes(appConfig, catalogVersion = { 7 }, killSwitches = killSwitches) }
            }
            val response = client.get("/v1/config")
            answer = response.status to Json.decodeFromString<ConfigResponse>(response.bodyAsText())
        }
        return checkNotNull(answer)
    }

    @Test
    fun `reports the switches that are off`() {
        val (status, config) = configWith { ConfigResponse.KillSwitches(companion = true, photo = false) }

        assertEquals(HttpStatusCode.OK, status)
        assertEquals(ConfigResponse.KillSwitches(companion = true, photo = false), config.killSwitches)
        assertEquals(7, config.catalogVersion)
    }

    @Test
    fun `a failing read still answers, with everything on`() {
        val (status, config) = configWith { error("database down") }

        assertEquals(HttpStatusCode.OK, status)
        assertEquals(ConfigResponse.KillSwitches(companion = false, photo = false), config.killSwitches)
    }
}
