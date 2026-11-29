// GET /v1/config — app-start configuration. Returns the SAME ConfigResponse class the apps decode (from :shared).
// `catalogVersion` is the newest published catalog version, so an app knows whether GET /v1/catalog has news.
// `killSwitches` (true = OFF) lets the apps hide the companion / photo entry points while an admin has them off.
package app.yeahbuddy.server.routes

import app.yeahbuddy.model.ConfigResponse
import app.yeahbuddy.server.core.AppConfig
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import kotlinx.coroutines.CancellationException
import org.slf4j.LoggerFactory

private val log = LoggerFactory.getLogger("app.yeahbuddy.server.routes.ConfigRoutes")

/**
 * [catalogVersion] reads the latest published catalog version (0 before the first Publish). [killSwitches] reads
 * ai.kill_switches; if that fails the app still starts (defaults: all on) — the AI calls themselves are still
 * blocked by the gateway, which reads the switches on every call.
 */
fun Route.configRoutes(
    appConfig: AppConfig,
    catalogVersion: suspend () -> Long,
    killSwitches: suspend () -> ConfigResponse.KillSwitches = { ConfigResponse.KillSwitches() },
) {
    get("/v1/config") {
        val switches = runCatching { killSwitches() }.getOrElse { error ->
            if (error is CancellationException) throw error
            log.warn("config_kill_switches_unavailable error={}", error::class.simpleName)
            ConfigResponse.KillSwitches()
        }
        call.respond(
            ConfigResponse(
                minAppVersion = ConfigResponse.MinAppVersion(
                    ios = appConfig.minIosVersion,
                    android = appConfig.minAndroidVersion,
                ),
                killSwitches = switches,
                helpVersion = 1,
                catalogVersion = catalogVersion(),
                dailyCredits = 50,
                trialDailyCredits = 10,
                links = ConfigResponse.Links(
                    terms = appConfig.links.terms,
                    privacy = appConfig.links.privacy,
                    support = appConfig.links.support,
                ),
            ),
        )
    }
}
