// Starts Firebase in code, without google-services.json: dev builds use the local Auth emulator under the fake
// project "demo-yeahbuddy" (a demo- project can never reach real Firebase, so these values are safe to commit).
// Staging/prod have no Firebase project yet (M19): their build values are blank and sign-in is unavailable.
package app.yeahbuddy.android.auth

import android.content.Context
import app.yeahbuddy.auth.AuthGateway
import app.yeahbuddy.auth.UnavailableAuthGateway
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.auth.FirebaseAuth

/** Where Firebase Auth runs: the emulator at [host]:[port] for the demo project [projectId]. */
internal data class FirebaseSetup(val projectId: String, val host: String, val port: Int)

/**
 * Reads the BuildConfig values. Both blank = no Firebase (null). Fails loudly on a half-set or unsafe pair: the
 * emulator only with a `demo-` project (like the server's start-up guard), and a demo project only on the emulator.
 */
internal fun firebaseSetup(projectId: String, emulatorHost: String): FirebaseSetup? {
    if (projectId.isBlank() && emulatorHost.isBlank()) return null
    require(projectId.startsWith(DEMO_PREFIX)) { "The Auth emulator needs a '$DEMO_PREFIX' project, got '$projectId'" }
    val host = emulatorHost.substringBeforeLast(':')
    val port = emulatorHost.substringAfterLast(':').toIntOrNull()
    require(host.isNotBlank() && port != null) { "AUTH_EMULATOR_HOST must be host:port, got '$emulatorHost'" }
    return FirebaseSetup(projectId, host, port)
}

/** The app's [AuthGateway] for these build values: Firebase on the emulator, or "unavailable" when there is none. */
internal fun authGateway(context: Context, projectId: String, emulatorHost: String): AuthGateway {
    val emulator = firebaseSetup(projectId, emulatorHost) ?: return UnavailableAuthGateway
    return FirebaseAuthGateway(firebaseAuth(context, emulator))
}

private fun firebaseAuth(context: Context, emulator: FirebaseSetup): FirebaseAuth {
    val options = FirebaseOptions.Builder()
        .setProjectId(emulator.projectId)
        .setApplicationId(FAKE_APP_ID)
        .setApiKey(FAKE_API_KEY)
        .build()
    val app = FirebaseApp.getApps(context).firstOrNull { it.name == FirebaseApp.DEFAULT_APP_NAME }
        ?: FirebaseApp.initializeApp(context, options)
    // Must run before the first Auth call; the emulator accepts unsigned tokens and fake Google/Apple ones.
    return FirebaseAuth.getInstance(app).apply { useEmulator(emulator.host, emulator.port) }
}

private const val DEMO_PREFIX = "demo-"

// Right shape, fake values: the emulator checks neither. Deliberately not "AIza…", so no secret scanner flags it.
private const val FAKE_APP_ID = "1:000000000000:android:0000000000000000"
private const val FAKE_API_KEY = "demo-local-emulator-key"
