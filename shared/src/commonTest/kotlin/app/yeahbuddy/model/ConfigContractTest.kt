// Contract test: the hand-written ConfigResponse (used by the server and the apps) must match the OpenAPI
// `Config` schema. We go through JSON both ways with strict settings, so a renamed, missing or extra field fails.
package app.yeahbuddy.model

import app.yeahbuddy.model.api.Config
import app.yeahbuddy.model.api.ConfigKillSwitches
import app.yeahbuddy.model.api.ConfigLinks
import app.yeahbuddy.model.api.ConfigMinAppVersion
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals

class ConfigContractTest {

    // Strict: unknown keys fail decoding, and default values are still written out.
    private val json = Json { encodeDefaults = true }

    @Test
    fun given_contractConfig_when_decodedAsConfigResponse_then_everyFieldArrives() {
        val contract = Config(
            minAppVersion = ConfigMinAppVersion(ios = "1.2.0", android = "1.1.0"),
            killSwitches = ConfigKillSwitches(`companion` = true, photo = false),
            flags = mapOf("newOnboarding" to true),
            helpVersion = 3,
            catalogVersion = 9_000_000_000L,
            dailyCredits = 50,
            links = ConfigLinks(terms = "https://t.example.test", privacy = "https://p.example.test", support = "s"),
            updateRequired = true,
            trialDailyCredits = 10,
        )

        val decoded = json.decodeFromString<ConfigResponse>(json.encodeToString(contract))

        assertEquals(
            ConfigResponse(
                minAppVersion = ConfigResponse.MinAppVersion(ios = "1.2.0", android = "1.1.0"),
                updateRequired = true,
                killSwitches = ConfigResponse.KillSwitches(companion = true, photo = false),
                flags = mapOf("newOnboarding" to true),
                helpVersion = 3,
                catalogVersion = 9_000_000_000L,
                dailyCredits = 50,
                trialDailyCredits = 10,
                links = ConfigResponse.Links(
                    terms = "https://t.example.test",
                    privacy = "https://p.example.test",
                    support = "s",
                ),
            ),
            decoded,
        )
    }

    @Test
    fun given_configResponse_when_decodedAsContractConfig_then_everyFieldArrives() {
        val handWritten = ConfigResponse(
            minAppVersion = ConfigResponse.MinAppVersion(ios = "1.0.0", android = "1.0.1"),
            killSwitches = ConfigResponse.KillSwitches(companion = false, photo = true),
            helpVersion = 1,
            catalogVersion = 2,
            dailyCredits = 50,
            trialDailyCredits = 5,
            links = ConfigResponse.Links(terms = "t", privacy = "p", support = "s"),
        )

        val decoded = json.decodeFromString<Config>(json.encodeToString(handWritten))

        assertEquals(ConfigMinAppVersion(ios = "1.0.0", android = "1.0.1"), decoded.minAppVersion)
        assertEquals(ConfigKillSwitches(`companion` = false, photo = true), decoded.killSwitches)
        assertEquals(emptyMap(), decoded.flags)
        assertEquals(false, decoded.updateRequired)
        assertEquals(1, decoded.helpVersion)
        assertEquals(2L, decoded.catalogVersion)
        assertEquals(50, decoded.dailyCredits)
        assertEquals(5, decoded.trialDailyCredits)
        assertEquals(ConfigLinks(terms = "t", privacy = "p", support = "s"), decoded.links)
    }
}
