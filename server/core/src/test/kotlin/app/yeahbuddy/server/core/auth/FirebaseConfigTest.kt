// The start-up guard: the emulator (which accepts unsigned tokens) only ever runs with a demo- project, and only in
// an environment that says it is local or dev (APP_ENV). Anything else, including no APP_ENV at all, refuses.
package app.yeahbuddy.server.core.auth

import io.ktor.server.config.MapApplicationConfig
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FirebaseConfigTest {

    @Test
    fun emulatorWithRealProject_refusesToStart() {
        val error = assertFailsWith<IllegalStateException> {
            FirebaseConfig(projectId = "yeahbuddy-prod", emulatorHost = "localhost:9099", DeployEnv.LOCAL).requireSafe()
        }
        assertTrue("unsigned" in error.message.orEmpty())
    }

    @Test
    fun demoProjectWithoutEmulator_refusesToStart() {
        assertFailsWith<IllegalStateException> {
            FirebaseConfig("demo-yeahbuddy", emulatorHost = null, DeployEnv.LOCAL).requireSafe()
        }
    }

    @Test
    fun blankProject_refusesToStart() {
        assertFailsWith<IllegalStateException> {
            FirebaseConfig(" ", emulatorHost = null, DeployEnv.LOCAL).requireSafe()
        }
    }

    @Test
    fun safeCombinations_start() {
        FirebaseConfig("demo-yeahbuddy", emulatorHost = "localhost:9099", DeployEnv.LOCAL).requireSafe()
        FirebaseConfig("demo-yeahbuddy", emulatorHost = "localhost:9099", DeployEnv.DEV).requireSafe()
        FirebaseConfig("yeahbuddy-prod", emulatorHost = null, DeployEnv.PROD).requireSafe()
        FirebaseConfig("yeahbuddy-prod", emulatorHost = null, environment = null).requireSafe()
    }

    @Test
    fun emulatorOutsideLocalOrDev_refusesToStart_evenWithADemoProject() {
        for (environment in listOf(DeployEnv.STAGING, DeployEnv.PROD, null)) {
            val error = assertFailsWith<IllegalStateException>("for $environment") {
                FirebaseConfig("demo-yeahbuddy", emulatorHost = "localhost:9099", environment).requireSafe()
            }
            assertTrue("APP_ENV" in error.message.orEmpty())
        }
    }

    @Test
    fun deployEnv_parse_strict_blankMeansUnset() {
        assertEquals(DeployEnv.LOCAL, DeployEnv.parse(" Local "))
        assertEquals(DeployEnv.PROD, DeployEnv.parse("prod"))
        assertNull(DeployEnv.parse(null))
        assertNull(DeployEnv.parse(" "))
        assertFailsWith<IllegalStateException> { DeployEnv.parse("production") } // a typo must not start the server
    }

    @Test
    fun from_readsProjectAndEnvironmentFromConfig_andEmulatorFromEnv_blankMeansUnset() {
        val config = MapApplicationConfig("firebase.projectId" to "demo-yeahbuddy", "app.env" to "local")

        val withEmulator = FirebaseConfig.from(config) {
            if (it ==
                "FIREBASE_AUTH_EMULATOR_HOST"
            ) {
                "localhost:9099"
            } else {
                null
            }
        }
        val blank = FirebaseConfig.from(config) { " " }

        assertEquals(FirebaseConfig("demo-yeahbuddy", "localhost:9099", DeployEnv.LOCAL), withEmulator)
        assertNull(blank.emulatorHost)
        assertNull(FirebaseConfig.from(MapApplicationConfig("firebase.projectId" to "p")) { null }.environment)
    }

    @Test
    fun apiAuth_refusesUnsafeConfigBeforeTouchingFirebase() {
        val config = MapApplicationConfig(
            "firebase.projectId" to "yeahbuddy-prod",
            "app.env" to "local",
            "appCheck.mode" to "monitor",
            "rateLimit.perMinute" to "60",
        )
        assertFailsWith<IllegalStateException> { FirebaseAdmin.apiAuth(config) { "localhost:9099" } }
        // prod + demo project + emulator: the environment alone refuses it.
        val prodDemo = MapApplicationConfig(
            "firebase.projectId" to "demo-yeahbuddy",
            "app.env" to "prod",
            "appCheck.mode" to "monitor",
            "rateLimit.perMinute" to "60",
        )
        assertFailsWith<IllegalStateException> { FirebaseAdmin.apiAuth(prodDemo) { "localhost:9099" } }
    }

    @Test
    fun appCheckMode_parse() {
        assertEquals(AppCheckMode.ENFORCE, AppCheckMode.parse(" Enforce "))
        assertFailsWith<IllegalStateException> { AppCheckMode.parse("strict") }
    }
}
