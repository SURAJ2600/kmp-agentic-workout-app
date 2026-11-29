// Deleting the account (M17 S5) through the real session and account repository over the fake API: the order
// (DELETE /v1/me → finish the open workout → forget the user → wipe this phone's workouts), the one-time Welcome
// notice with the date from the 202, offline leaving everything as it was (the workout in progress too), and a 401
// `account_deleting` (signing in during the 30 days, or any later call) ending the session to Welcome too: dated on
// the phone that deleted, dateless elsewhere.
package app.yeahbuddy.session

import app.yeahbuddy.auth.AuthUser
import app.yeahbuddy.model.account.AuthProvider
import app.yeahbuddy.network.ApiResult
import app.yeahbuddy.network.AppError
import app.yeahbuddy.security.SecureKeys
import app.yeahbuddy.testing.AuthTestGraph
import app.yeahbuddy.testing.FakeBackend
import app.yeahbuddy.testing.RequestLog
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.days

class SessionDeleteTest {
    private val sam = AuthUser("u1", AuthProvider.GOOGLE, "sam@example.test")
    private val graph = AuthTestGraph(sam, unconfined = true).apply { consentGiven("u1") }

    /** What the session did to the workouts on this phone, in [graph]'s event order. */
    private val localData = object : LocalTrainingData by NoLocalTrainingData {
        val cleared = RequestLog<String>()

        override suspend fun clear() {
            graph.events += "clear"
        }

        override suspend fun clearIfOwnedBy(uid: String) {
            cleared += uid
        }
    }
    private val workout = object : OpenWorkout {
        override suspend fun isOpen() = true

        override suspend fun finishForSignOut() {
            graph.events += "finishWorkout"
        }
    }

    private fun TestScope.session(): SessionStore =
        graph.session(backgroundScope, localData = localData, openWorkout = workout).also { runCurrent() }

    private val deleting = FakeBackend.errorJson(AppError.Api.ACCOUNT_DELETING)

    @Test
    fun given_aSignedInAccount_when_deleted_then_deleteSent_workoutFinished_userForgotten_phoneWiped_andNotice() =
        runTest {
            val session = session()
            graph.secureStore.write(SecureKeys.user("profile"), "{}")
            graph.events.clear()

            val result = session.deleteAccount()

            assertIs<ApiResult.Ok<*>>(result)
            assertEquals(
                listOf("DELETE /v1/me token:u1:google", "finishWorkout", "signOut", "clear"),
                graph.events.filterNot { it.startsWith("idToken") },
            )
            assertEquals(SessionState.Welcome, session.state.value)
            // The 202's dueAt (created + 30 days), in the user's zone (UTC here).
            assertEquals("This account is being deleted. It'll be gone by 18 Dec 2026.", session.welcomeNotice.value)
            assertNull(graph.secureStore.read(SecureKeys.user("profile")))
            assertEquals(
                (FakeBackend.created + 30.days).toEpochMilliseconds(),
                graph.settings.deletionDueAt("u1", FakeBackend.created),
            )

            session.dismissWelcomeNotice()
            assertNull(session.welcomeNotice.value) // shown once
        }

    @Test
    fun given_offline_when_deleting_then_offline_andStillSignedIn_withTheWorkoutStillOpen() = runTest {
        val session = session()
        graph.backend.offlineNext("DELETE /v1/me")
        graph.events.clear()

        val result = session.deleteAccount()

        assertEquals(AppError.Offline, (result as ApiResult.Failure).error)
        assertIs<SessionState.Ready>(session.state.value)
        assertEquals(sam, graph.auth.user)
        assertEquals(listOf(), graph.events.filter { it == "clear" || it == "signOut" || it == "finishWorkout" })
        assertNull(session.welcomeNotice.value)
    }

    @Test
    fun given_anAccountBeingDeleted_when_signedInOnAnotherPhone_then_welcome_withTheDatelessNotice() = runTest {
        graph.backend.failNext("POST /v1/me", HttpStatusCode.Unauthorized, deleting)

        val session = session()

        assertEquals(SessionState.Welcome, session.state.value)
        assertEquals("This account is being deleted.", session.welcomeNotice.value)
        assertNull(graph.auth.user) // signed out of Firebase
        assertEquals(listOf("u1"), localData.cleared.toList()) // its workouts go; a guest's would stay
        assertEquals(listOf(), graph.events.filter { it == "clear" })
    }

    @Test
    fun given_thisPhoneDeletedIt_when_signedInAgainDuringThe30Days_then_theNoticeHasTheDate() = runTest {
        graph.settings.saveDeletionDueAt("u1", (FakeBackend.created + 30.days).toEpochMilliseconds())
        graph.backend.failNext("POST /v1/me", HttpStatusCode.Unauthorized, deleting)

        val session = session()

        assertEquals(SessionState.Welcome, session.state.value)
        assertEquals("This account is being deleted. It'll be gone by 18 Dec 2026.", session.welcomeNotice.value)
    }

    @Test
    fun given_aReadySession_when_anyLaterCallGetsAccountDeleting_then_welcome_withTheNotice() = runTest {
        val session = session()
        assertIs<SessionState.Ready>(session.state.value)
        graph.backend.failNext("GET /v1/me/consents", HttpStatusCode.Unauthorized, deleting)

        graph.account.consents() // e.g. the Privacy screen reading the history
        runCurrent()

        assertEquals(SessionState.Welcome, session.state.value)
        assertEquals("This account is being deleted.", session.welcomeNotice.value)
        assertEquals(listOf("u1"), localData.cleared.toList())
    }

    @Test
    fun given_aPlain401_when_synced_then_stillSignInAgain_notTheDeletingNotice() = runTest {
        graph.auth.revoked = true

        val session = session()

        assertIs<SessionState.NeedsSignIn>(session.state.value)
        assertNull(session.welcomeNotice.value)
    }
}
