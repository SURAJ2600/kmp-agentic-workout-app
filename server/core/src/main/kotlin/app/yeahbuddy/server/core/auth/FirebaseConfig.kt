// Which Firebase project the server trusts, plus the start-up guard against the emulator bypass.
// The Admin SDK reads FIREBASE_AUTH_EMULATOR_HOST from the process environment by itself, and when it is set
// it accepts UNSIGNED ID tokens: anyone could then claim to be anyone. So the server refuses to start when
//   - the emulator host is set but the environment (APP_ENV) isn't local or dev (unset counts as "not local"), or
//   - the emulator host is set but the project is a real one (not "demo-..."), or
//   - the project is a "demo-..." one (only exists in the emulator) but no emulator host is set.
// Two independent locks: a real deploy would need BOTH a wrong APP_ENV and a demo- project to open the bypass.
package app.yeahbuddy.server.core.auth

import io.ktor.server.config.ApplicationConfig

/** Where this server runs (`app.env` / APP_ENV). Only [LOCAL] and [DEV] may use the Auth emulator. */
enum class DeployEnv {
    LOCAL,
    DEV,
    STAGING,
    PROD,
    ;

    val allowsEmulator: Boolean get() = this == LOCAL || this == DEV

    companion object {
        /** Blank or missing = unknown (null), which never allows the emulator. An unknown word stops the server. */
        fun parse(value: String?): DeployEnv? {
            val name = value?.trim()?.ifEmpty { null } ?: return null
            return entries.firstOrNull { it.name.equals(name, ignoreCase = true) }
                ?: error("app.env (APP_ENV) '$name' is not one of ${entries.joinToString { it.name.lowercase() }}")
        }
    }
}

data class FirebaseConfig(val projectId: String, val emulatorHost: String?, val environment: DeployEnv?) {

    val usesEmulator: Boolean get() = emulatorHost != null

    /** Throws [IllegalStateException] (stops the server) on an unsafe or impossible combination. */
    fun requireSafe() {
        check(projectId.isNotBlank()) { "firebase.projectId is blank: set FIREBASE_PROJECT_ID" }
        check(!usesEmulator || environment?.allowsEmulator == true) {
            "$EMULATOR_HOST_ENV is set but APP_ENV is ${environment?.name?.lowercase() ?: "not set"}. The emulator " +
                "accepts unsigned tokens, so it is only allowed with APP_ENV=local or dev. Unset $EMULATOR_HOST_ENV."
        }
        val demo = projectId.startsWith(DEMO_PREFIX)
        check(!usesEmulator || demo) {
            "$EMULATOR_HOST_ENV is set but project '$projectId' is not a $DEMO_PREFIX project. The emulator accepts " +
                "unsigned tokens, so this would let anyone sign in as anyone. Unset $EMULATOR_HOST_ENV."
        }
        check(usesEmulator || !demo) {
            "Project '$projectId' is a $DEMO_PREFIX project, which only exists in the Auth emulator, " +
                "but $EMULATOR_HOST_ENV is not set."
        }
    }

    companion object {
        const val EMULATOR_HOST_ENV = "FIREBASE_AUTH_EMULATOR_HOST"
        private const val DEMO_PREFIX = "demo-"

        /** [env] is the process environment (the same place the Admin SDK reads the emulator host from). */
        fun from(config: ApplicationConfig, env: (String) -> String? = System::getenv) = FirebaseConfig(
            projectId = config.property("firebase.projectId").getString().trim(),
            emulatorHost = env(EMULATOR_HOST_ENV)?.trim()?.ifEmpty { null },
            environment = DeployEnv.parse(config.propertyOrNull("app.env")?.getString()),
        )
    }
}
