// Body of GET /healthz and GET /readyz: status, which build is running ("0.1.0+abc1234") and, on /readyz of a
// service with a database, whether Postgres answers. `db` is left out everywhere else.
package app.yeahbuddy.server.core.http

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class HealthResponse(
    val status: String,
    val version: String,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val db: String? = null,
)
