// The app-start configuration (GET /v1/config). Stores depend on this interface, so tests use a fake.
package app.yeahbuddy.repository

import app.yeahbuddy.network.ApiClient
import app.yeahbuddy.network.ApiResult
import app.yeahbuddy.network.ServerConfig

interface ConfigRepository {
    suspend fun fetchConfig(): ApiResult<ServerConfig>
}

class ApiConfigRepository(private val api: ApiClient) : ConfigRepository {
    override suspend fun fetchConfig(): ApiResult<ServerConfig> = api.getConfig()
}
