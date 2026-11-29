// HTTP safety settings shared by every service, from the `cors { }` and `http { }` blocks of application.conf.
// Missing values fall back to safe defaults: no browser origins allowed, 1 MB request bodies.
package app.yeahbuddy.server.core

import io.ktor.server.config.ApplicationConfig

data class HttpConfig(
    /** Browser origins allowed to call the API (exact match, e.g. "http://localhost:4173"). Apps don't need CORS. */
    val corsAllowedOrigins: List<String> = emptyList(),
    /** Largest request body accepted; bigger ones get 413 `payload_too_large`. */
    val maxBodyBytes: Long = DEFAULT_MAX_BODY_BYTES,
) {
    companion object {
        const val DEFAULT_MAX_BODY_BYTES = 1_048_576L // 1 MB (API Design)

        fun from(config: ApplicationConfig) = HttpConfig(
            // A comma-separated string, so one env var (CORS_ALLOWED_ORIGINS) can set the whole list.
            corsAllowedOrigins = config.propertyOrNull("cors.allowedOrigins")?.getString().orEmpty()
                .split(',')
                .map { it.trim() }
                .filter { it.isNotEmpty() },
            maxBodyBytes = config.propertyOrNull("http.maxBodyBytes")?.getString()?.toLong() ?: DEFAULT_MAX_BODY_BYTES,
        )
    }
}
