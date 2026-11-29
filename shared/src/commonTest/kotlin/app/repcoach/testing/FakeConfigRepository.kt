// Test double for ConfigRepository: returns whatever `next` is set to, and counts calls.
package app.repcoach.testing

import app.repcoach.model.ConfigResponse
import app.repcoach.network.ApiResult
import app.repcoach.network.ServerConfig
import app.repcoach.repository.ConfigRepository

class FakeConfigRepository(var next: ApiResult<ServerConfig> = ApiResult.Ok(Fixtures.serverConfig())) :
    ConfigRepository {
    var calls = 0
        private set

    override suspend fun fetchConfig(): ApiResult<ServerConfig> {
        calls++
        return next
    }
}

object Fixtures {
    fun serverConfig(serverVersion: String = "0.1.0+abc1234") = ServerConfig(config(), serverVersion)

    fun config(dailyCredits: Int = 50) = ConfigResponse(
        minAppVersion = ConfigResponse.MinAppVersion(ios = "1.2.0", android = "1.1.0"),
        helpVersion = 1,
        catalogVersion = 1,
        dailyCredits = dailyCredits,
        links = ConfigResponse.Links(terms = "t", privacy = "p", support = "s"),
    )
}
