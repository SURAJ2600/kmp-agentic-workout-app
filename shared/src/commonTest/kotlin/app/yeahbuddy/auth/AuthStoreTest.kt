// AuthStore with the real SessionStore and account repository over fakes: what each sign-in path does, in which
// order it talks to Firebase and the server, and what the screen is told.
package app.yeahbuddy.auth

import app.yeahbuddy.account.SignUpConsents
import app.yeahbuddy.model.account.AuthProvider
import app.yeahbuddy.model.account.ConsentDto
import app.yeahbuddy.session.LocalTrainingData
import app.yeahbuddy.session.NoLocalTrainingData
import app.yeahbuddy.session.SessionState
import app.yeahbuddy.session.SessionStore
import app.yeahbuddy.testing.AuthTestGraph
import app.yeahbuddy.testing.FakeBackend
import app.yeahbuddy.testing.awaitUntil
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AuthStoreTest {

    private val guest = AuthUser("guest-1", AuthProvider.ANONYMOUS)
    private val graph = AuthTestGraph(user = guest)

    private class Stores(val session: SessionStore, val auth: AuthStore)

    /** Records when sync is paused and resumed into the same events list as Firebase and the server. */
    private val localData = object : LocalTrainingData by NoLocalTrainingData {
        override suspend fun <T> whileSyncPaused(block: suspend () -> T): T {
            graph.events += "sync paused"
            return block().also { graph.events += "sync resumed" }
        }
    }

    /** A guest whose start-up sync is done, so the events list only holds what the test triggers. */
    private suspend fun TestScope.stores(scope: CoroutineScope = backgroundScope): Stores {
        val session = graph.session(scope, localData = localData)
        if (graph.auth.user != null) graph.backend.awaitRequests(2)
        graph.events.clear()
        graph.backend.requests.clear()
        return Stores(session, graph.authStore(session, scope))
    }

    private suspend fun AuthStore.awaitIdle(): AuthUiState = state.first { !it.busy }.also { awaitUntil { true } }

    private suspend fun AuthStore.awaitNavigation(): AuthNavigation = state.first { it.navigation != null }.navigation!!

    private fun AuthStore.fillCreateAccount(email: String = "sam@example.test", password: String = "longenough") {
        onEmailChange(email)
        onPasswordChange(password)
    }

    /** The account signing in already passed the consent step (on another phone): the server has its consents. */
    private fun givenServerHasConsents() {
        graph.backend.consents += SignUpConsents.items(marketingEmail = false)
            .map { ConsentDto(it.kind, it.granted, it.policyVersion, FakeBackend.created) }
    }

    @Test
    fun given_guest_when_continueWithGoogle_then_linked_tokenRefreshedBeforePost_sameUid_thenConsentStep() = runTest {
        val stores = stores()

        stores.auth.continueWith(IdpProvider.GOOGLE)

        assertEquals(AuthNavigation.Done, stores.auth.awaitNavigation())
        assertEquals(
            listOf(
                "linkWithIdp(GOOGLE)",
                "idToken(force=true)", // the cached token still says anonymous: refresh it first
                "POST /v1/me token:guest-1:google", // same UID, and the server sees google
                "POST /v1/me/devices token:guest-1:google",
                "GET /v1/me/consents token:guest-1:google", // a new account has none: no consent is written here
            ),
            graph.events.filterNot { it == "idToken(force=false)" },
        )
        assertEquals(
            SessionState.NeedsConsent("guest-1", email = "idp@example.test", provider = AuthProvider.GOOGLE),
            stores.session.state.value,
        )
    }

    @Test
    fun given_guest_when_continueWithApple_then_linkedAsApple() = runTest {
        val stores = stores()

        stores.auth.continueWith(IdpProvider.APPLE)

        stores.auth.awaitNavigation()
        assertEquals(listOf(IdpProvider.APPLE), graph.idp.asked)
        assertEquals(AuthProvider.APPLE, (stores.session.state.value as SessionState.NeedsConsent).provider)
    }

    @Test
    fun given_filledForm_when_createAccount_then_emailLinkedToSameUid_thenConsentStep_noConsentWritten() = runTest {
        val stores = stores()
        stores.auth.fillCreateAccount(email = "  sam@example.test ")

        stores.auth.createAccount()

        assertEquals(AuthNavigation.Done, stores.auth.awaitNavigation())
        assertEquals("linkWithEmail(sam@example.test)", graph.events.first())
        assertEquals("guest-1", (stores.session.state.value as SessionState.NeedsConsent).uid)
        assertEquals(emptyList(), graph.backend.bodiesOf("PUT /v1/me/consents"))
        assertEquals(emptyList(), graph.settings.pendingConsents("guest-1"))
        assertEquals("", stores.auth.state.value.password) // not kept in memory after use
    }

    @Test
    fun given_googleAccountAlreadyUsed_when_continueWithGoogle_then_switchPrompt_andConfirmSignsInWithIt() = runTest {
        val updated = IdpCredential(IdpProvider.GOOGLE, idToken = "updated-credential")
        graph.auth.linkIdpOutcome = AuthOutcome.CredentialInUse(updated)
        val stores = stores()
        givenServerHasConsents()

        stores.auth.continueWith(IdpProvider.GOOGLE)
        val prompt = stores.auth.state.first { it.switchAccountPrompt != null }

        assertEquals(IdpProvider.GOOGLE, prompt.switchAccountPrompt)
        assertNull(prompt.navigation)
        stores.auth.awaitIdle()

        stores.auth.confirmSwitch()

        assertEquals(AuthNavigation.Done, stores.auth.awaitNavigation())
        assertTrue("signInWithIdp(GOOGLE, updated-credential)" in graph.events)
        assertEquals("idp-user", (stores.session.state.value as SessionState.Ready).uid)
        assertEquals(emptyList(), graph.backend.bodiesOf("PUT /v1/me/consents")) // an existing account
        assertNull(stores.auth.state.value.switchAccountPrompt)
    }

    @Test
    fun given_switchPrompt_when_cancelled_then_promptGone_andStillTheGuest() = runTest {
        graph.auth.linkIdpOutcome = AuthOutcome.CredentialInUse(IdpCredential(IdpProvider.GOOGLE, "x"))
        val stores = stores()
        stores.auth.continueWith(IdpProvider.GOOGLE)
        stores.auth.state.first { it.switchAccountPrompt != null }

        stores.auth.cancelSwitch()
        stores.auth.confirmSwitch() // nothing pending any more

        assertNull(stores.auth.state.value.switchAccountPrompt)
        assertFalse(graph.events.any { it.startsWith("signInWithIdp") })
        assertEquals(guest, graph.auth.user)
    }

    @Test
    fun given_emailAlreadyHasAnAccount_when_createAccount_then_goToSignInWithTheEmail() = runTest {
        graph.auth.linkEmailOutcome = AuthOutcome.EmailInUse
        val stores = stores()
        stores.auth.fillCreateAccount(email = "sam@example.test ")

        stores.auth.createAccount()

        assertEquals(AuthNavigation.GoToSignIn("sam@example.test"), stores.auth.awaitNavigation())
        stores.auth.navigationHandled()
        assertNull(stores.auth.state.value.navigation)
    }

    @Test
    fun given_wrongPassword_when_signInWithEmail_then_genericHint() = runTest {
        graph.auth.signInEmailOutcome = AuthOutcome.InvalidCredentials
        val stores = stores()
        stores.auth.onEmailChange("sam@example.test")
        stores.auth.onPasswordChange("wrong")

        stores.auth.signInWithEmail()

        assertEquals(AuthMessage.WRONG_EMAIL_OR_PASSWORD, stores.auth.awaitIdle().message)
        stores.auth.messageShown()
        assertNull(stores.auth.state.value.message)
    }

    @Test
    fun given_eachFailure_when_signIn_then_matchingMessage() = runTest {
        val cases = mapOf(
            AuthOutcome.AccountExistsWithDifferentCredential to AuthMessage.USE_OTHER_SIGN_IN_METHOD,
            AuthOutcome.WeakPassword to AuthMessage.WEAK_PASSWORD,
            AuthOutcome.Offline to AuthMessage.NO_CONNECTION,
            AuthOutcome.Unavailable to AuthMessage.SIGN_IN_UNAVAILABLE,
            AuthOutcome.Failed("boom") to AuthMessage.SOMETHING_WENT_WRONG,
            AuthOutcome.Cancelled to null,
        )
        val stores = stores()
        for ((outcome, message) in cases) {
            graph.auth.signInIdpOutcome = outcome

            stores.auth.signInWith(IdpProvider.GOOGLE)

            assertEquals(message, stores.auth.awaitIdle().message, "for $outcome")
        }
    }

    @Test
    fun given_signInScreen_when_signInWithEmail_then_signedIn_withoutConsents() = runTest {
        val stores = stores()
        givenServerHasConsents()
        stores.auth.onEmailChange("sam@example.test")
        stores.auth.onPasswordChange("secret")

        stores.auth.signInWithEmail()

        assertEquals(AuthNavigation.Done, stores.auth.awaitNavigation())
        assertEquals("email-user", (stores.session.state.value as SessionState.Ready).uid)
        assertEquals(emptyList(), graph.backend.bodiesOf("PUT /v1/me/consents"))
    }

    @Test
    fun given_eachSignInThatCanSwitchAccounts_when_tapped_then_syncPausedAroundTheFirebaseCallOnly() = runTest {
        val updated = IdpCredential(IdpProvider.GOOGLE, idToken = "updated-credential")
        graph.auth.linkIdpOutcome = AuthOutcome.CredentialInUse(updated)
        val stores = stores()
        val signIns = listOf<Pair<String, () -> Unit>>(
            "signInWithEmail(sam@example.test)" to {
                stores.auth.onEmailChange("sam@example.test")
                stores.auth.onPasswordChange("secret")
                stores.auth.signInWithEmail()
            },
            "signInWithIdp(GOOGLE, fake-google)" to { stores.auth.signInWith(IdpProvider.GOOGLE) },
            "signInWithIdp(GOOGLE, updated-credential)" to stores.auth::confirmSwitch,
        )
        stores.auth.continueWith(IdpProvider.GOOGLE) // the link keeps the uid: no pause
        stores.auth.state.first { it.switchAccountPrompt != null }
        stores.auth.awaitIdle()
        assertFalse("sync paused" in graph.events)

        for ((call, tap) in signIns) {
            graph.events.clear()
            tap()
            stores.auth.awaitNavigation()
            stores.auth.navigationHandled()
            stores.auth.awaitIdle()

            val events = graph.events.toList()
            assertEquals(listOf("sync paused", call, "sync resumed"), events.take(3), "for $call")
            assertTrue(events.indexOf("sync resumed") < events.indexOfFirst { it.startsWith("POST /v1/me") })
        }
    }

    @Test
    fun given_fields_when_filled_then_createAccountIsEnabledOnlyWithBoth_noTicksNeeded() = runTest {
        val stores = stores()
        val auth = stores.auth

        assertFalse(auth.state.value.canCreateAccount)
        auth.onEmailChange("sam@example.test")
        assertFalse(auth.state.value.canCreateAccount)
        auth.onPasswordChange("x")
        assertTrue(auth.state.value.canCreateAccount) // the rules are checked on tap, so the errors can show
        auth.onEmailChange("  ")
        assertFalse(auth.state.value.canCreateAccount)
    }

    @Test
    fun given_emptyField_when_createAccount_then_nothingHappens() = runTest {
        val stores = stores()
        stores.auth.fillCreateAccount(password = "")

        stores.auth.createAccount()

        assertEquals(emptyList(), graph.events)
    }

    @Test
    fun given_badEmailOrShortPassword_when_createAccount_then_fieldErrors_andNoFirebaseCall() = runTest {
        val stores = stores()
        val auth = stores.auth
        for ((email, password, expected) in listOf(
            Triple("not-an-email", "longenough", FieldError.INVALID_EMAIL to null),
            Triple("a@b", "longenough", FieldError.INVALID_EMAIL to null),
            Triple("sam@example.test", "1234567", null to FieldError.PASSWORD_TOO_SHORT),
            Triple("sam", "short", FieldError.INVALID_EMAIL to FieldError.PASSWORD_TOO_SHORT),
        )) {
            auth.fillCreateAccount(email, password)

            auth.createAccount()

            assertEquals(expected, auth.state.value.emailError to auth.state.value.passwordError, "for $email")
        }
        assertEquals(emptyList(), graph.events)

        auth.onEmailChange("sam@example.test") // typing clears the field's error
        assertNull(auth.state.value.emailError)
    }

    @Test
    fun given_emptyFields_when_signInWithEmail_then_requiredErrors() = runTest {
        val stores = stores()

        stores.auth.signInWithEmail()

        assertEquals(FieldError.REQUIRED, stores.auth.state.value.emailError)
        assertEquals(FieldError.REQUIRED, stores.auth.state.value.passwordError)
        assertEquals(emptyList(), graph.events)
    }

    @Test
    fun given_linkRunning_when_tappedAgain_then_secondTapIgnored() = runTest {
        val gate = CompletableDeferred<Unit>()
        graph.auth.linkGate = gate
        val stores = stores()
        stores.auth.fillCreateAccount()

        stores.auth.createAccount()
        stores.auth.state.first { it.busy }
        stores.auth.createAccount()
        stores.auth.continueWith(IdpProvider.GOOGLE)
        gate.complete(Unit)

        stores.auth.awaitNavigation()
        assertEquals(1, graph.events.count { it.startsWith("link") })
    }

    @Test
    fun given_idpSheetClosed_when_continueWith_then_nothingHappens() = runTest {
        graph.idp.next = IdpResult.Cancelled
        val stores = stores()

        stores.auth.continueWith(IdpProvider.GOOGLE)

        val state = stores.auth.awaitIdle()
        assertNull(state.message)
        assertNull(state.navigation)
        assertEquals(emptyList(), graph.events)
    }

    @Test
    fun given_idpUnavailableOrFailing_when_continueWith_then_message() = runTest {
        val stores = stores()
        graph.idp.next = IdpResult.Unavailable
        stores.auth.continueWith(IdpProvider.APPLE)
        assertEquals(AuthMessage.SIGN_IN_UNAVAILABLE, stores.auth.awaitIdle().message)

        graph.idp.next = IdpResult.Failed("sdk error")
        stores.auth.continueWith(IdpProvider.APPLE)
        assertEquals(AuthMessage.SOMETHING_WENT_WRONG, stores.auth.awaitIdle().message)
    }

    @Test
    fun given_localGuestWithoutFirebaseUser_when_createAccount_then_guestIsCreatedFirst_thenLinked() = runTest {
        graph.auth.user = null
        graph.settings.welcomeSeen = true
        graph.auth.anonymousOutcome = AuthOutcome.Offline // the start-up attempt fails: local guest
        val session = graph.session(backgroundScope)
        graph.auth.awaitEvent("signInAnonymously")
        graph.auth.anonymousOutcome = null // online again
        graph.events.clear()
        val auth = graph.authStore(session, backgroundScope)
        auth.fillCreateAccount()

        auth.createAccount()

        auth.awaitNavigation()
        assertEquals(listOf("signInAnonymously", "linkWithEmail(sam@example.test)"), graph.events.take(2))
        assertEquals("guest-1", (session.state.value as SessionState.NeedsConsent).uid)
    }

    @Test
    fun given_stillOffline_when_createAccount_then_noConnection_andNoLink() = runTest {
        graph.auth.user = null
        graph.auth.anonymousOutcome = AuthOutcome.Offline
        val stores = stores()
        stores.auth.fillCreateAccount()

        stores.auth.createAccount()

        assertEquals(AuthMessage.NO_CONNECTION, stores.auth.awaitIdle().message)
        assertFalse(graph.events.any { it.startsWith("link") })
    }

    @Test
    fun given_gatewayThrows_when_continueWith_then_genericMessage_notBusy_andTheStoreStillWorks() = runTest {
        val stores = stores()
        graph.auth.linkError = IllegalStateException("unmapped SDK error")

        stores.auth.continueWith(IdpProvider.GOOGLE)

        assertEquals(AuthMessage.SOMETHING_WENT_WRONG, stores.auth.awaitIdle().message)
        stores.auth.continueWith(IdpProvider.GOOGLE) // the scope wasn't killed by the exception
        assertEquals(AuthNavigation.Done, stores.auth.awaitNavigation())
    }

    @Test
    fun given_tokenRefreshThrowsAfterLink_when_continueWith_then_linkStands_andNoCrash() = runTest {
        val stores = stores()
        graph.auth.refreshError = IllegalStateException("FirebaseAuthInvalidUserException")

        stores.auth.continueWith(IdpProvider.GOOGLE)

        assertEquals(AuthNavigation.Done, stores.auth.awaitNavigation())
        assertFalse(stores.auth.awaitIdle().busy)
    }

    @Test
    fun given_linkedButServerUnreachable_when_finished_then_doneAnyway_andConsentStepFailSafe() = runTest {
        val stores = stores()
        graph.backend.offlineNext("POST /v1/me")

        stores.auth.continueWith(IdpProvider.GOOGLE)

        assertEquals(AuthNavigation.Done, stores.auth.awaitNavigation())
        assertEquals(listOf("POST /v1/me"), graph.backend.routes())
        // Can't ask the server: show the step (its answer is queued, so offline still works).
        assertEquals(AuthProvider.GOOGLE, (stores.session.state.value as SessionState.NeedsConsent).provider)
    }
}
