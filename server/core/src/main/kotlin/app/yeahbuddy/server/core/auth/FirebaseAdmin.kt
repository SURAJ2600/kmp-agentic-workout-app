// Starts the Firebase Admin SDK for one project and builds the API's auth setup from application.conf.
// Locally (Auth emulator) no Google credentials exist, so a dummy access token stands in; the emulator ignores it.
// In real environments the SDK uses Application Default Credentials (the Cloud Run service account, M19).
package app.yeahbuddy.server.core.auth

import com.google.auth.oauth2.AccessToken
import com.google.auth.oauth2.GoogleCredentials
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.auth.FirebaseAuth
import io.ktor.server.config.ApplicationConfig

object FirebaseAdmin {

    /** The SDK keeps apps in a global registry by name, so starting twice (tests, reloads) reuses the first. */
    fun app(config: FirebaseConfig): FirebaseApp {
        config.requireSafe()
        val name = "yeahbuddy-${config.projectId}"
        FirebaseApp.getApps().firstOrNull { it.name == name }?.let { return it }
        val credentials = if (config.usesEmulator) {
            GoogleCredentials.create(AccessToken("owner", null))
        } else {
            GoogleCredentials.getApplicationDefault()
        }
        val options = FirebaseOptions.builder()
            .setProjectId(config.projectId)
            .setCredentials(credentials)
            .build()
        return FirebaseApp.initializeApp(options, name)
    }

    /** Everything the API's auth needs, from the `firebase`, `appCheck` and `rateLimit` blocks of the config. */
    fun apiAuth(config: ApplicationConfig, env: (String) -> String? = System::getenv): ApiAuth {
        val app = app(FirebaseConfig.from(config, env))
        return ApiAuth(
            idTokens = FirebaseIdTokenVerifier(FirebaseAuth.getInstance(app)),
            appCheckMode = AppCheckMode.parse(config.property("appCheck.mode").getString()),
            appCheckTokens = FirebaseAppCheckVerifier(FirebaseAppCheck.getInstance(app)),
            requestsPerMinute = config.property("rateLimit.perMinute").getString().toInt(),
        )
    }

    /** Revokes a user's sessions through the same Firebase app (the emulator locally). */
    fun sessionRevoker(config: ApplicationConfig, env: (String) -> String? = System::getenv): SessionRevoker =
        FirebaseSessionRevoker(FirebaseAuth.getInstance(app(FirebaseConfig.from(config, env))))
}
