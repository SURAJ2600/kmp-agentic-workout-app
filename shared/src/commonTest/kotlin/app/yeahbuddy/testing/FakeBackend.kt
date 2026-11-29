// A fake YeahBuddy API on Ktor's MockEngine: answers the account endpoints with valid bodies, records every
// request as "METHOD /path <bearer token>" into [events] (shared with FakeAuthGateway), and lets a test queue
// a different status for the next call to a route.
// M04: it also keeps a profile like the real server: PATCH /v1/me/profile refuses health data (403) without a current
// health_ai consent, GET/POST /v1/me hide health fields then, and a health_ai "no" wipes them.
// M17: data requests like the server: POST /v1/me/export queues one (an open one comes back again), the list is newest
// first, the file is there only for a done export, and DELETE /v1/me answers 202 due in 30 days.
package app.yeahbuddy.testing

import app.yeahbuddy.account.AccountDeletingSignal
import app.yeahbuddy.account.PolicyVersions
import app.yeahbuddy.auth.TokenProvider
import app.yeahbuddy.model.account.AccessDto
import app.yeahbuddy.model.account.AccessSource
import app.yeahbuddy.model.account.AccessState
import app.yeahbuddy.model.account.AuthProvider
import app.yeahbuddy.model.account.ConsentDto
import app.yeahbuddy.model.account.ConsentKinds
import app.yeahbuddy.model.account.ConsentListResponse
import app.yeahbuddy.model.account.ConsentUpdateRequest
import app.yeahbuddy.model.account.CreditsDto
import app.yeahbuddy.model.account.DataRequestDto
import app.yeahbuddy.model.account.DataRequestKind
import app.yeahbuddy.model.account.DataRequestListResponse
import app.yeahbuddy.model.account.DataRequestStatus
import app.yeahbuddy.model.account.DeviceDto
import app.yeahbuddy.model.account.HealthAiPolicy
import app.yeahbuddy.model.account.InjuryDto
import app.yeahbuddy.model.account.MeResponse
import app.yeahbuddy.model.account.Platform
import app.yeahbuddy.model.account.ProfileDto
import app.yeahbuddy.model.account.Units
import app.yeahbuddy.model.account.UpdateMeRequest
import app.yeahbuddy.model.account.UpdateProfileRequest
import app.yeahbuddy.model.account.UserDto
import app.yeahbuddy.model.account.UserStatus
import app.yeahbuddy.model.memory.MemoryListResponse
import app.yeahbuddy.network.ApiClient
import app.yeahbuddy.network.AppError
import app.yeahbuddy.network.ClientHeaders
import app.yeahbuddy.profile.ProfileRules
import app.yeahbuddy.profile.with
import app.yeahbuddy.profile.withoutHealthData
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockEngineConfig
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.io.IOException
import kotlinx.serialization.json.Json
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** [unconfined]: answer on the caller's thread (M17 store tests poll in virtual time); default: MockEngine's own. */
class FakeBackend(val events: RequestLog<String> = RequestLog(), unconfined: Boolean = false) {

    /** What GET /v1/me/consents answers; a PUT adds its items, like the server's insert-only history. */
    val consents = RequestLog<ConsentDto>()

    /** What GET/POST /v1/me answer (health fields hidden while health_ai isn't current); PATCHes change it. */
    var me: MeResponse = json.decodeFromString(ME_JSON)

    /** The onboarding injuries stored by PATCH /v1/me/profile (server: memory.memories). */
    var injuries: List<InjuryDto> = emptyList()

    /** M11: the `count` GET /v1/memories answers (403 without a current health consent). */
    var memoryCount: Int = 0

    /** M17: what GET /v1/me/data-requests lists, newest first. */
    val dataRequests = RequestLog<DataRequestDto>()

    /** The newest export moves to [status] (the worker built it, or failed); done ones get a `downloadUntil`. */
    fun finishExport(status: String = DataRequestStatus.DONE) {
        val all = dataRequests.toList()
        val index = all.indexOfFirst { it.kind == DataRequestKind.EXPORT }
        val done = status == DataRequestStatus.DONE
        val updated = all[index].copy(status = status, downloadUntil = if (done) EXPORT_UNTIL else null)
        dataRequests.clear()
        dataRequests += all.toMutableList().also { it[index] = updated }
    }

    /** True when the latest health_ai row is a grant of the current text. */
    fun healthCurrent(): Boolean = consents.filter { it.kind == ConsentKinds.HEALTH_AI }.maxByOrNull { it.createdAt }
        ?.let { it.granted && it.policyVersion == HealthAiPolicy.VERSION } == true

    /** Every request, with its body as text. */
    val requests = RequestLog<Pair<HttpRequestData, String>>()

    private val queued = mutableMapOf<String, ArrayDeque<Reply>>()

    /** The next call to [route] (e.g. "POST /v1/me", "DELETE /v1/me/devices") answers [status] with [body]. */
    fun failNext(route: String, status: HttpStatusCode, body: String = errorJson("internal")) {
        queued.getOrPut(route) { ArrayDeque() }.addLast(Reply.Status(status, body))
    }

    /**
     * The next call to [route] hangs (a slow network) until the returned signal completes, then answers as usual.
     * Answers on MockEngine's own thread, so the test keeps running meanwhile.
     */
    fun holdNext(route: String): CompletableDeferred<Unit> = CompletableDeferred<Unit>().also { release ->
        queued.getOrPut(route) { ArrayDeque() }.addLast(Reply.Hold(release))
    }

    /** The next call to [route] fails like a dropped connection. */
    fun offlineNext(route: String) {
        queued.getOrPut(route) { ArrayDeque() }.addLast(Reply.Offline)
    }

    /** The routes requested so far, e.g. "POST /v1/me". */
    fun routes(): List<String> = requests.map { (request, _) -> routeOf(request) }

    /** Waits (on real time: MockEngine answers on its own thread) until [count] requests were made. */
    suspend fun awaitRequests(count: Int) = awaitUntil { requests.size >= count }

    fun bodiesOf(route: String): List<String> =
        requests.filter { (request, _) -> routeOf(request).startsWith(route) }.map { it.second }

    val engine = MockEngine(
        MockEngineConfig().apply {
            if (unconfined) dispatcher = Dispatchers.Unconfined
            addHandler { request -> answer(request) }
        },
    )

    private suspend fun io.ktor.client.engine.mock.MockRequestHandleScope.answer(
        request: HttpRequestData,
    ): HttpResponseData {
        val route = routeOf(request)
        val token = request.headers[HttpHeaders.Authorization]?.removePrefix("Bearer ")
        events += "$route $token"
        val body = request.body.toByteArray().decodeToString()
        requests += request to body
        return when (val reply = queued.entries.firstOrNull { route.startsWith(it.key) }?.value?.removeFirstOrNull()) {
            Reply.Offline -> throw IOException("connection refused")
            is Reply.Status -> respond(reply.body, reply.status, JSON_HEADERS)
            is Reply.Hold -> reply.release.await().let { defaultReply(route, body) }
            null -> defaultReply(route, body)
        }
    }

    fun api(tokens: TokenProvider) = api(tokens, deleting = null)

    /** M17: a client that reports every 401 `account_deleting` to [deleting]. */
    fun api(tokens: TokenProvider, deleting: AccountDeletingSignal?) = ApiClient(
        engine,
        baseUrl = { BASE_URL },
        tokens = tokens,
        clientHeaders = ClientHeaders("android", "0.1.0"),
        accountDeleting = deleting,
    )

    private fun io.ktor.client.engine.mock.MockRequestHandleScope.defaultReply(route: String, body: String) = when {
        route == "POST /v1/me" || route == "GET /v1/me" -> respond(meJson(), HttpStatusCode.OK, JSON_HEADERS)

        route.startsWith("PATCH /v1/me") -> patchReply(route, body)

        route == "POST /v1/me/devices" -> respond(DEVICE_JSON, HttpStatusCode.OK, JSON_HEADERS)

        route.startsWith("DELETE /v1/me/devices/") -> respond("", HttpStatusCode.NoContent)

        route == "PUT /v1/me/consents" -> putConsents(json.decodeFromString(body))

        route == "GET /v1/memories" -> if (healthCurrent()) {
            respond(json.encodeToString(MemoryListResponse(emptyList(), memoryCount)), HttpStatusCode.OK, JSON_HEADERS)
        } else {
            respond(errorJson(AppError.Api.CONSENT_REQUIRED), HttpStatusCode.Forbidden, JSON_HEADERS)
        }

        route == "GET /v1/me/consents" ->
            respond(json.encodeToString(ConsentListResponse(consents.toList())), HttpStatusCode.OK, JSON_HEADERS)

        route.startsWith("POST /v1/me/export") || route.startsWith("GET /v1/me/data-requests") ||
            route == "DELETE /v1/me" -> privacyReply(route)

        else -> respond(errorJson("not_found"), HttpStatusCode.NotFound, JSON_HEADERS)
    }

    // M17: export, the request list, the file and the account deletion.
    private fun io.ktor.client.engine.mock.MockRequestHandleScope.privacyReply(route: String) = when {
        route == "POST /v1/me/export" -> respond(
            json.encodeToString(openOrNewExport()),
            HttpStatusCode.Accepted,
            JSON_HEADERS,
        )

        route == "GET /v1/me/data-requests" ->
            respond(
                json.encodeToString(DataRequestListResponse(dataRequests.toList())),
                HttpStatusCode.OK,
                JSON_HEADERS,
            )

        route.startsWith("GET /v1/me/data-requests/") -> exportFile(route.split("/")[4])

        else -> respond(json.encodeToString(DELETION), HttpStatusCode.Accepted, JSON_HEADERS) // DELETE /v1/me
    }

    private fun openOrNewExport(): DataRequestDto {
        val open = setOf(DataRequestStatus.QUEUED, DataRequestStatus.RUNNING)
        dataRequests.firstOrNull { it.kind == DataRequestKind.EXPORT && it.status in open }?.let { return it }
        val export = DataRequestDto("export-${dataRequests.size + 1}", DataRequestKind.EXPORT, "queued", created)
        val older = dataRequests.toList()
        dataRequests.clear()
        dataRequests += listOf(export) + older
        return export
    }

    private fun io.ktor.client.engine.mock.MockRequestHandleScope.exportFile(id: String) =
        if (dataRequests.any { it.id == id && it.status == DataRequestStatus.DONE }) {
            respond(
                EXPORT_BODY,
                HttpStatusCode.OK,
                headersOf(
                    HttpHeaders.ContentType to listOf("application/json"),
                    HttpHeaders.ContentDisposition to listOf("attachment; filename=\"$EXPORT_FILE_NAME\""),
                ),
            )
        } else {
            respond(errorJson("not_found"), HttpStatusCode.NotFound, JSON_HEADERS)
        }

    // Like the server: a health_ai grant needs age_confirmed (this request, or the latest stored row) at today's rule.
    private fun io.ktor.client.engine.mock.MockRequestHandleScope.putConsents(request: ConsentUpdateRequest) =
        if (request.items.any { it.kind == ConsentKinds.HEALTH_AI && it.granted } && !ageConfirmed(request)) {
            respond(errorJson("consent_required"), HttpStatusCode.Forbidden, JSON_HEADERS)
        } else {
            request.items.forEach { item ->
                consents += ConsentDto(item.kind, item.granted, item.policyVersion, created + consents.size.seconds)
            }
            if (!healthCurrent() && consents.any { it.kind == ConsentKinds.HEALTH_AI && !it.granted }) {
                me = me.copy(profile = me.profile.withoutHealthData()) // withdrawal wipes (as server step 3b)
                injuries = emptyList()
            }
            respond(json.encodeToString(ConsentListResponse(consents.toList())), HttpStatusCode.OK, JSON_HEADERS)
        }

    private fun ageConfirmed(request: ConsentUpdateRequest): Boolean {
        val latest =
            request.items.firstOrNull { it.kind == ConsentKinds.AGE_CONFIRMED }?.let { it.granted to it.policyVersion }
                ?: consents.filter { it.kind == ConsentKinds.AGE_CONFIRMED }.maxByOrNull { it.createdAt }
                    ?.let { it.granted to it.policyVersion }
        return latest == (true to PolicyVersions.AGE)
    }

    private fun io.ktor.client.engine.mock.MockRequestHandleScope.patchReply(route: String, body: String) =
        if (route == "PATCH /v1/me/profile") {
            patchProfile(json.decodeFromString(body))
        } else {
            json.decodeFromString<UpdateMeRequest>(body).units?.let { me = me.copy(user = me.user.copy(units = it)) }
            respond(json.encodeToString(me.user), HttpStatusCode.OK, JSON_HEADERS)
        }

    private fun io.ktor.client.engine.mock.MockRequestHandleScope.patchProfile(request: UpdateProfileRequest) =
        if (ProfileRules.touchesHealthData(request) && !healthCurrent()) {
            respond(errorJson("consent_required"), HttpStatusCode.Forbidden, JSON_HEADERS)
        } else {
            val done = me.profile.onboardingCompletedAt ?: request.onboardingCompletedAt?.let { created }
            me = me.copy(profile = me.profile.with(request).copy(onboardingCompletedAt = done))
            request.injuries?.let { injuries = it }
            respond(json.encodeToString(me.profile), HttpStatusCode.OK, JSON_HEADERS)
        }

    private fun meJson(): String {
        val current = healthCurrent()
        val profile = if (current) me.profile else me.profile.withoutHealthData()
        return json.encodeToString(me.copy(profile = profile, access = me.access.copy(consentRequired = !current)))
    }

    private sealed interface Reply {
        data class Status(val status: HttpStatusCode, val body: String) : Reply

        data object Offline : Reply

        data class Hold(val release: CompletableDeferred<Unit>) : Reply
    }

    companion object {
        const val BASE_URL = "http://localhost:8080/"
        const val DEVICE_ID = "0193a4f0-0000-7000-8000-00000000d001"
        val JSON_HEADERS = headersOf(HttpHeaders.ContentType, "application/json")
        private val json = Json { encodeDefaults = true }
        val created: Instant = Instant.parse("2026-11-18T09:30:00Z")

        fun errorJson(code: String) = """{"error":{"code":"$code","message":"$code","requestId":"req-1"}}"""

        val ME_JSON: String = json.encodeToString(
            MeResponse(
                user = UserDto("u", AuthProvider.ANONYMOUS, "UTC", Units.KG, UserStatus.ACTIVE, created),
                profile = ProfileDto(),
                access = AccessDto(
                    state = AccessState.NONE,
                    source = AccessSource.NONE,
                    showPaywall = false,
                    consentRequired = true,
                    credits = CreditsDto(0, 0, 0, created),
                    isGuest = true,
                ),
            ),
        )

        const val EXPORT_FILE_NAME = "yeahbuddy-export-2026-11-27.json"
        const val EXPORT_BODY = """{"schemaVersion":1}"""
        val EXPORT_UNTIL: Instant = Instant.parse("2026-12-04T09:30:00Z")

        /** DELETE /v1/me's 202: permanently deleted 30 days later. */
        val DELETION = DataRequestDto(
            "deletion-1",
            DataRequestKind.DELETION,
            "queued",
            created,
            dueAt =
            created + 30.days,
        )

        val DEVICE_JSON: String = json.encodeToString(DeviceDto(DEVICE_ID, Platform.ANDROID, false, created))

        private fun routeOf(request: HttpRequestData) = "${request.method.value} ${request.url.encodedPath}"
    }
}
