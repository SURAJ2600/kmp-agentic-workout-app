// Typed view of the admin service's application.conf (`admin { }`, `firebase { }`, `media { }`, `ai { }`).
// The TOTP key is the one real secret here: required outside local/dev, a fixed throwaway key locally.
package app.yeahbuddy.server.admin

import app.yeahbuddy.server.core.auth.DeployEnv
import app.yeahbuddy.server.core.auth.FirebaseConfig
import app.yeahbuddy.server.core.http.PageSecurity
import io.ktor.server.config.ApplicationConfig
import java.nio.file.Path
import java.time.Duration
import java.util.Base64

data class AdminConfig(
    /** scheme://host:port the browser uses for the panel; unsafe requests must carry exactly this Origin. */
    val publicOrigin: String,
    val totpKey: ByteArray,
    /** Made a super admin at start-up when there is none yet (first run). */
    val bootstrapEmail: String?,
    val firebaseWeb: FirebaseWebConfig,
    val mediaDir: Path,
    val sessionTtl: Duration = Duration.ofHours(SESSION_HOURS),
    /** POST /session attempts per client IP per minute; each rejected one writes a permanent audit row. */
    val signInPerMinute: Int = DEFAULT_SIGN_INS_PER_MINUTE,
    /** OpenRouter's public model list ("Refresh prices" on /ai/models). */
    val openrouterModelsUrl: String = OPENROUTER_MODELS_URL,
) {
    /**
     * CSP: our own files only, no inline script or style, on every page. Only /login (no user content on it) may also
     * run Google's `gapi` loader and talk to / frame the Auth emulator (or Google), which the Firebase popup needs.
     */
    val pageSecurity: PageSecurity
        get() {
            val auth = firebaseWeb.emulatorUrl ?: "https://*.googleapis.com https://${firebaseWeb.authDomain}"
            val common = "default-src 'self'; style-src 'self'; img-src 'self'; font-src 'self'; object-src 'none'; " +
                "base-uri 'none'; form-action 'self'; frame-ancestors 'none'"
            return PageSecurity(
                contentSecurityPolicy = "$common; script-src 'self'; connect-src 'self'; frame-src 'none'",
                referrerPolicy = "same-origin",
                cspByPath = mapOf(
                    "/login" to "$common; script-src 'self' $GOOGLE_APIS; connect-src 'self' $auth; " +
                        "frame-src $auth $GOOGLE_APIS",
                ),
            )
        }

    override fun equals(other: Any?) = this === other

    override fun hashCode() = System.identityHashCode(this)

    override fun toString() = "AdminConfig(publicOrigin=$publicOrigin, totpKey=***)" // never print the key

    companion object {
        private const val SESSION_HOURS = 8L
        private const val DEFAULT_SIGN_INS_PER_MINUTE = 10
        const val OPENROUTER_MODELS_URL = "https://openrouter.ai/api/v1/models"
        private const val GOOGLE_APIS = "https://apis.google.com" // Firebase Auth's popup helper (gapi)

        // Only ever used with APP_ENV=local|dev. Real environments must set ADMIN_TOTP_KEY (Secret Manager, M19).
        private const val LOCAL_TOTP_KEY = "bG9jYWwtb25seS10b3RwLWtleS0zMi1ieXRlcy0hISE="

        fun from(config: ApplicationConfig, env: (String) -> String? = System::getenv): AdminConfig {
            val firebase = FirebaseConfig.from(config, env)
            val deploy = firebase.environment
            val key = config.propertyOrNull("admin.totpKey")?.getString()?.trim()?.ifEmpty { null }
                ?: LOCAL_TOTP_KEY.takeIf { deploy?.allowsEmulator == true }
                ?: error("ADMIN_TOTP_KEY is not set (32 random bytes, base64). Only local/dev have a default.")
            return AdminConfig(
                publicOrigin = config.property("admin.publicOrigin").getString().trimEnd('/'),
                totpKey = Base64.getDecoder().decode(key),
                bootstrapEmail = config.propertyOrNull("admin.bootstrapEmail")?.getString()?.trim()?.ifEmpty { null },
                firebaseWeb = FirebaseWebConfig(
                    apiKey = config.property("firebase.webApiKey").getString(),
                    authDomain = config.property("firebase.authDomain").getString(),
                    projectId = firebase.projectId,
                    emulatorUrl = firebase.emulatorHost?.let { "http://$it" },
                ),
                mediaDir = Path.of(config.property("media.dir").getString()),
                signInPerMinute = config.propertyOrNull("admin.signInPerMinute")?.getString()?.toInt()
                    ?: DEFAULT_SIGN_INS_PER_MINUTE,
                openrouterModelsUrl = config.propertyOrNull("ai.openrouterModelsUrl")?.getString()
                    ?: OPENROUTER_MODELS_URL,
            ).also { check(deploy != DeployEnv.PROD || it.publicOrigin.startsWith("https://")) { "https only" } }
        }
    }
}

/** What the browser's Firebase SDK needs for the Google popup (none of it is secret). */
data class FirebaseWebConfig(
    val apiKey: String,
    val authDomain: String,
    val projectId: String,
    val emulatorUrl: String?,
)
