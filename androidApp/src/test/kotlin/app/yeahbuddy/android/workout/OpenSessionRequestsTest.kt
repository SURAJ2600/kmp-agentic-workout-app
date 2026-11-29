// Tapping the rest notification opens the session: the notification's intent carries EXTRA_OPEN_SESSION, and
// MainActivity turns it into one pending request (taken out of the intent so it doesn't fire again).
package app.yeahbuddy.android.workout

import android.app.Application
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class OpenSessionRequestsTest {

    private val app = ApplicationProvider.getApplicationContext<Application>()

    @Test
    fun given_restNotification_when_tapped_then_itsIntentAsksForTheSession_onTheRunningActivity() {
        val intent = shadowOf(RestNotifications.openApp(app)).savedIntent

        assertTrue(intent.getBooleanExtra(OpenSessionRequests.EXTRA_OPEN_SESSION, false))
        val flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NEW_TASK
        assertEquals(flags, intent.flags and flags)
    }

    @Test
    fun given_intentWithTheExtra_when_handled_then_onePendingRequest_andExtraRemoved() {
        val requests = OpenSessionRequests()
        val intent = Intent().putExtra(OpenSessionRequests.EXTRA_OPEN_SESSION, true)

        requests.handle(intent)

        assertTrue(requests.pending.value)
        assertFalse(intent.hasExtra(OpenSessionRequests.EXTRA_OPEN_SESSION))
        requests.consume()
        assertFalse(requests.pending.value)
    }

    @Test
    fun given_launcherIntent_when_handled_then_noRequest() {
        val requests = OpenSessionRequests()

        requests.handle(Intent(Intent.ACTION_MAIN))
        requests.handle(null)

        assertFalse(requests.pending.value)
    }
}
