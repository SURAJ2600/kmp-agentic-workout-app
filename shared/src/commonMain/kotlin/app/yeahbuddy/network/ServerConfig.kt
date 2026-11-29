// GET /v1/config's body plus the server's version, which travels in the X-Server-Version response header
// (kept out of the JSON so the OpenAPI contract stays unchanged).
package app.yeahbuddy.network

import app.yeahbuddy.model.ConfigResponse

data class ServerConfig(val config: ConfigResponse, val serverVersion: String) {
    companion object {
        /** Older servers don't send the header. */
        const val UNKNOWN_VERSION = "unknown"
    }
}
