// Dev-only fake Google/Apple source: waits for the Emulator account dialog and makes the emulator's JSON token.
package app.yeahbuddy.android.auth

import app.yeahbuddy.auth.IdpProvider
import app.yeahbuddy.auth.IdpResult
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import org.json.JSONObject
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull

// FunctionNaming: detekt's test-folder exclusion doesn't cover src/testDev; given_when_then names are the convention.
@Suppress("FunctionNaming")
@RunWith(RobolectricTestRunner::class) // org.json is Android's; Robolectric provides the real one
class FakeIdpCredentialSourceTest {

    private val source = FakeIdpCredentialSource()

    @Test
    fun given_dialogAnswered_when_credentialRequested_then_emulatorTokenForThatEmail() = runTest {
        val result = async { source.credential(IdpProvider.GOOGLE) }
        yield()
        assertEquals(IdpProvider.GOOGLE, source.pending.value?.provider)

        source.answer("  Sam@Example.test ")

        val credential = assertIs<IdpResult.Ok>(result.await()).credential
        assertEquals(IdpProvider.GOOGLE, credential.provider)
        val token = JSONObject(credential.idToken!!)
        assertEquals("sam@example.test", token.getString("email"))
        assertEquals(true, token.getBoolean("email_verified"))
        assertNull(source.pending.value)
    }

    @Test
    fun given_dialogCancelled_when_credentialRequested_then_cancelled() = runTest {
        val result = async { source.credential(IdpProvider.APPLE) }
        yield()

        source.answer(null)

        assertEquals(IdpResult.Cancelled, result.await())
        assertNull(source.pending.value)
    }

    @Test
    fun given_sameEmail_when_tokensMade_then_sameSubPerProvider() {
        fun sub(provider: IdpProvider, email: String) = JSONObject(fakeIdToken(provider, email)).getString("sub")

        assertEquals(sub(IdpProvider.GOOGLE, "a@example.test"), sub(IdpProvider.GOOGLE, "A@example.test"))
        assertNotEquals(sub(IdpProvider.GOOGLE, "a@example.test"), sub(IdpProvider.GOOGLE, "b@example.test"))
        assertNotEquals(sub(IdpProvider.GOOGLE, "a@example.test"), sub(IdpProvider.APPLE, "a@example.test"))
    }

    @Test
    fun given_email_when_tokenMade_then_subMatchesIos() {
        // The same fixed value is asserted in iosAppTests (FirebaseSetupTests): one emulator account on both phones.
        val sub = JSONObject(fakeIdToken(IdpProvider.GOOGLE, " Sam@Example.test ")).getString("sub")

        assertEquals("google-b2bfa4c94d77de96e573", sub)
    }
}
