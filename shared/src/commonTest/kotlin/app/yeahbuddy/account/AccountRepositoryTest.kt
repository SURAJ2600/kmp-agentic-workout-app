// ApiAccountRepository over FakeBackend + FakeAuthGateway: token refresh order, request bodies, device id
// bookkeeping and the consent items.
package app.yeahbuddy.account

import app.yeahbuddy.auth.AuthUser
import app.yeahbuddy.model.account.AuthProvider
import app.yeahbuddy.model.account.ConsentKinds
import app.yeahbuddy.model.account.ConsentUpdateItem
import app.yeahbuddy.network.ApiResult
import app.yeahbuddy.network.AppError
import app.yeahbuddy.testing.AuthTestGraph
import app.yeahbuddy.testing.FakeBackend
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AccountRepositoryTest {

    private val graph = AuthTestGraph(user = AuthUser("u1", AuthProvider.ANONYMOUS))

    @Test
    fun given_forceRefresh_when_upsertMe_then_tokenIsRefreshedBeforeThePost_andThePostCarriesIt() = runTest {
        graph.auth.idToken(forceRefresh = false) // the SDK has a cached "anonymous" token
        graph.auth.user = AuthUser("u1", AuthProvider.GOOGLE) // linked since
        graph.events.clear()

        graph.account.upsertMe(forceRefreshToken = true)

        assertEquals(
            listOf("idToken(force=true)", "idToken(force=false)", "POST /v1/me token:u1:google"),
            graph.events,
        )
    }

    @Test
    fun given_upsertMe_when_sent_then_bodyHasThePhonesTimezoneLocaleAndCountry() = runTest {
        graph.account.upsertMe()

        assertEquals(
            listOf("""{"timezone":"Europe/Berlin","locale":"de-DE","country":"DE"}"""),
            graph.backend.bodiesOf("POST /v1/me"),
        )
    }

    @Test
    fun given_nobodySignedIn_when_upsertMeWithRefresh_then_notSignedIn_andNoRequest() = runTest {
        graph.auth.user = null

        val result = graph.account.upsertMe(forceRefreshToken = true)

        assertTrue(assertIs<AppError.Api>(assertIs<ApiResult.Failure>(result).error).isUnauthenticated)
        assertEquals(emptyList(), graph.backend.requests)
    }

    @Test
    fun given_offlineTokenRefresh_when_upsertMe_then_offline() = runTest {
        val repository = ApiAccountRepository(
            api = graph.backend.api(graph.auth),
            tokens = { throw kotlinx.io.IOException("offline") },
            device = app.yeahbuddy.testing.FakeDeviceInfo,
            installIds = app.yeahbuddy.security.InstallIdProvider(graph.secureStore),
            settings = graph.settings,
            env = graph.env,
        )

        assertEquals(AppError.Offline, assertIs<ApiResult.Failure>(repository.upsertMe(true)).error)
    }

    @Test
    fun given_tokenRefreshFailsWithAnSdkError_when_upsertMe_then_unexpectedFailure_notACrash() = runTest {
        val repository = ApiAccountRepository(
            api = graph.backend.api(graph.auth),
            tokens = { throw IllegalStateException("FirebaseAuthInvalidUserException") },
            device = app.yeahbuddy.testing.FakeDeviceInfo,
            installIds = app.yeahbuddy.security.InstallIdProvider(graph.secureStore),
            settings = graph.settings,
            env = graph.env,
        )

        val error = assertIs<ApiResult.Failure>(repository.upsertMe(true)).error

        assertIs<IllegalStateException>(assertIs<AppError.Unexpected>(error).cause)
        assertEquals(emptyList(), graph.backend.requests)
    }

    @Test
    fun given_registerDevice_when_ok_then_bodyIsThisInstall_andDeviceIdIsKeptForTheUser() = runTest {
        graph.account.registerDevice("u1")

        assertEquals(FakeBackend.DEVICE_ID, graph.settings.deviceId("u1"))
        assertEquals(
            listOf(
                """{"installId":"install-1","platform":"android","model":"Pixel 8","osVersion":"14",""" +
                    """"appVersion":"0.1.0","pushEnabled":false}""",
            ),
            graph.backend.bodiesOf("POST /v1/me/devices"),
        )
    }

    @Test
    fun given_registerDeviceFails_when_called_then_noDeviceIdIsKept() = runTest {
        graph.backend.failNext("POST /v1/me/devices", HttpStatusCode.InternalServerError)

        graph.account.registerDevice("u1")

        assertNull(graph.settings.deviceId("u1"))
    }

    @Test
    fun given_noDeviceRegistered_when_removeDevice_then_okWithoutARequest() = runTest {
        assertEquals(ApiResult.Ok(Unit), graph.account.removeDevice("u1"))
        assertEquals(emptyList(), graph.backend.requests)
    }

    @Test
    fun given_registeredDevice_when_removeDevice_then_deletesThatId() = runTest {
        graph.settings.saveDeviceId("u1", "d-1")

        graph.account.removeDevice("u1")

        assertEquals(listOf("DELETE /v1/me/devices/d-1 token:u1:anonymous"), graph.events.filter { "DELETE" in it })
    }

    @Test
    fun given_noMarketingTick_when_signUpConsentsQueuedAndSent_then_ageTermsAndPrivacyOnly_andQueueEmpties() = runTest {
        graph.account.queueConsents("u1", SignUpConsents.items(marketingEmail = false))

        assertIs<ApiResult.Ok<*>>(graph.account.sendPendingConsents("u1"))

        assertEquals(
            listOf(
                """{"items":[{"kind":"age_confirmed","granted":true,"policyVersion":"age-16-2026-11"},""" +
                    """{"kind":"terms","granted":true,"policyVersion":"terms-2026-11"},""" +
                    """{"kind":"privacy","granted":true,"policyVersion":"privacy-2026-11"}]}""",
            ),
            graph.backend.bodiesOf("PUT /v1/me/consents"),
        )
        assertEquals(emptyList(), graph.settings.pendingConsents("u1"))
    }

    @Test
    fun given_marketingTick_when_signUpConsents_then_marketingIsAddedWithItsVersion() = runTest {
        graph.account.queueConsents("u1", SignUpConsents.items(marketingEmail = true))
        graph.account.sendPendingConsents("u1")

        val body = graph.backend.bodiesOf("PUT /v1/me/consents").single()
        assertTrue(""""kind":"marketing_email","granted":true,"policyVersion":"marketing-2026-11"""" in body)
    }

    @Test
    fun given_putFails_when_sendPendingConsents_then_keptForLater_andTheNextSendDeliversThem() = runTest {
        val items = SignUpConsents.items(marketingEmail = false)
        graph.account.queueConsents("u1", items)
        graph.backend.offlineNext("PUT /v1/me/consents")
        graph.backend.failNext("PUT /v1/me/consents", HttpStatusCode.InternalServerError)

        assertIs<ApiResult.Failure>(graph.account.sendPendingConsents("u1"))
        assertIs<ApiResult.Failure>(graph.account.sendPendingConsents("u1"))
        assertEquals(items, graph.settings.pendingConsents("u1"))

        assertIs<ApiResult.Ok<*>>(graph.account.sendPendingConsents("u1"))
        assertEquals(emptyList(), graph.settings.pendingConsents("u1"))
        assertEquals(3, graph.backend.bodiesOf("PUT /v1/me/consents").size)
    }

    @Test
    fun given_nothingQueued_when_sendPendingConsents_then_okWithoutARequest() = runTest {
        graph.account.queueConsents("someone-else", SignUpConsents.items(marketingEmail = false))

        assertEquals(ApiResult.Ok(emptyList()), graph.account.sendPendingConsents("u1"))
        assertEquals(emptyList(), graph.backend.requests)
    }

    @Test
    fun given_aNewerChoiceForAKind_when_queued_then_itReplacesTheQueuedOne() = runTest {
        graph.account.queueConsents("u1", SignUpConsents.items(marketingEmail = true))
        val optOut = ConsentUpdateItem(ConsentKinds.MARKETING_EMAIL, granted = false, PolicyVersions.MARKETING_EMAIL)

        graph.account.queueConsents("u1", listOf(optOut))

        assertEquals(SignUpConsents.items(marketingEmail = false) + optOut, graph.settings.pendingConsents("u1"))
    }
}
