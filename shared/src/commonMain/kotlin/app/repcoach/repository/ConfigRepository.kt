// The app-start configuration (GET /v1/config). Stores depend on this interface, so tests use a fake.
package app.repcoach.repository

import app.repcoach.network.ApiClient
import app.repcoach.network.ApiResult
import app.repcoach.network.ServerConfig

interface ConfigRepository {
    suspend fun fetchConfig(): ApiResult<ServerConfig>
}

class ApiConfigRepository(private val api: ApiClient) : ConfigRepository {
    override suspend fun fetchConfig(): ApiResult<ServerConfig> = api.getConfig()
}
