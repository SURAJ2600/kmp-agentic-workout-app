// App Check: a second token (header X-Firebase-AppCheck) proving the request comes from OUR app on a real device
// (App Attest on iOS, Play Integrity on Android). Checked before the ID token, on every authenticated route.
//   off      skip the check
//   monitor  check and log `app_check=missing|invalid`, but let the request through (rollout: see who'd fail)
//   enforce  missing or invalid -> 401 `app_check_failed`
// Real App Check needs real Firebase projects (M19), so locally it stays on monitor: every request logs "missing".
package app.yeahbuddy.server.core.auth

import app.yeahbuddy.server.core.http.respondError
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.appcheck.FirebaseAppCheckException
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.createRouteScopedPlugin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.slf4j.LoggerFactory

const val APP_CHECK_HEADER = "X-Firebase-AppCheck"

/** Logger of the `app_check=...` lines, so monitor-mode results can be counted in Cloud Logging. */
const val APP_CHECK_LOGGER_NAME = "app.yeahbuddy.server.appcheck"

enum class AppCheckMode {
    OFF,
    MONITOR,
    ENFORCE,
    ;

    companion object {
        fun parse(value: String): AppCheckMode = entries.firstOrNull { it.name.equals(value.trim(), ignoreCase = true) }
            ?: error("appCheck.mode must be off, monitor or enforce, not '$value'")
    }
}

fun interface AppCheckVerifier {
    /** True if [token] is a valid App Check token for our apps. Never throws for a bad token. */
    suspend fun isValid(token: String): Boolean
}

class FirebaseAppCheckVerifier(private val appCheck: FirebaseAppCheck) : AppCheckVerifier {
    override suspend fun isValid(token: String): Boolean = withContext(Dispatchers.IO) {
        try {
            appCheck.verifyToken(token)
            true
        } catch (_: FirebaseAppCheckException) {
            false
        } catch (_: IllegalArgumentException) {
            false
        }
    }
}

class AppCheckPluginConfig {
    var mode: AppCheckMode = AppCheckMode.MONITOR
    var verifier: AppCheckVerifier = AppCheckVerifier { false }
}

private val log = LoggerFactory.getLogger(APP_CHECK_LOGGER_NAME)

/** Route plugin; installed by [authenticatedUser] in front of authentication. */
val AppCheck = createRouteScopedPlugin("AppCheck", ::AppCheckPluginConfig) {
    val mode = pluginConfig.mode
    val verifier = pluginConfig.verifier
    onCall { call ->
        if (mode == AppCheckMode.OFF) return@onCall
        val token = call.request.headers[APP_CHECK_HEADER]
        val failure = when {
            token.isNullOrBlank() -> "missing"
            !verifier.isValid(token) -> "invalid"
            else -> return@onCall
        }
        log.info("app_check={} mode={}", failure, mode.name.lowercase())
        if (mode == AppCheckMode.ENFORCE) {
            call.respondError(HttpStatusCode.Unauthorized, "app_check_failed", "App Check token is $failure")
        }
    }
}
