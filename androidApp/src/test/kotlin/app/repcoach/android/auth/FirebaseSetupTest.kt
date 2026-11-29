// The build values that decide where sign-in goes: dev → the local Auth emulator with a demo- project;
// staging/prod → nothing (sign-in unavailable). Unsafe or half-set values fail at start-up, not silently.
package app.repcoach.android.auth

import app.repcoach.android.BuildConfig
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class FirebaseSetupTest {

    @Test
    fun given_demoProjectAndEmulator_when_read_then_hostAndPortSplit() {
        assertEquals(
            FirebaseSetup("demo-repcoach", "10.0.2.2", 9099),
            firebaseSetup("demo-repcoach", "10.0.2.2:9099"),
        )
    }

    @Test
    fun given_bothBlank_when_read_then_noFirebase() {
        assertNull(firebaseSetup(projectId = "", emulatorHost = ""))
    }

    @Test
    fun given_realProjectOnEmulator_when_read_then_refused() {
        assertFailsWith<IllegalArgumentException> { firebaseSetup("repcoach-prod", "10.0.2.2:9099") }
    }

    @Test
    fun given_demoProjectWithoutEmulator_when_read_then_refused() {
        assertFailsWith<IllegalArgumentException> { firebaseSetup("demo-repcoach", "") }
        assertFailsWith<IllegalArgumentException> { firebaseSetup("demo-repcoach", "10.0.2.2") }
    }

    @Test
    fun given_thisBuild_when_read_then_onlyDevUsesTheEmulator() {
        val firebase = firebaseSetup(BuildConfig.FIREBASE_PROJECT_ID, BuildConfig.AUTH_EMULATOR_HOST)

        if (BuildConfig.FLAVOR == "dev") assertNotNull(firebase) else assertNull(firebase)
    }

    @Test
    fun given_thisBuild_when_lookingForTheFakeGoogleAppleSource_then_onlyDevHasIt() {
        val present = runCatching { Class.forName("app.repcoach.android.auth.FakeIdpCredentialSource") }.isSuccess

        assertEquals(BuildConfig.FLAVOR == "dev", present)
    }
}
