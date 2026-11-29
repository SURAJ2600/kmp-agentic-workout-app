// Thin wrapper around a Ktor HttpClient for the YeahBuddy API. One method per endpoint, each returning
// ApiResult (never throwing for HTTP or network problems). The HTTP engine (OkHttp / Darwin / CIO) is
// injected per platform by Koin (see di/); the base URL is asked for on every call (see BaseUrlResolver).
// Authenticated calls carry `Authorization: Bearer <Firebase ID token>`; on a 401 `unauthenticated` the token is
// refreshed once and the call retried once (like an OkHttp Authenticator). Every call sends X-Platform and
// X-Client-Version so the server can log and gate by app version.
package app.yeahbuddy.network

import app.yeahbuddy.account.AccountDeletingSignal
import app.yeahbuddy.auth.TokenProvider
import app.yeahbuddy.config.BaseUrlProvider
import app.yeahbuddy.model.account.CompanionDto
import app.yeahbuddy.model.account.ConsentDto
import app.yeahbuddy.model.account.ConsentListResponse
import app.yeahbuddy.model.account.ConsentUpdateRequest
import app.yeahbuddy.model.account.DataRequestDto
import app.yeahbuddy.model.account.DataRequestListResponse
import app.yeahbuddy.model.account.DeviceDto
import app.yeahbuddy.model.account.DeviceRegistration
import app.yeahbuddy.model.account.MeResponse
import app.yeahbuddy.model.account.ProfileDto
import app.yeahbuddy.model.account.UpdateMeRequest
import app.yeahbuddy.model.account.UpdateProfileRequest
import app.yeahbuddy.model.account.UpsertMeRequest
import app.yeahbuddy.model.account.UserDto
import app.yeahbuddy.model.catalog.CatalogDeltaDto
import app.yeahbuddy.model.companion.CardConfirmRequest
import app.yeahbuddy.model.companion.CompanionStreamEvent
import app.yeahbuddy.model.companion.MessagePage
import app.yeahbuddy.model.companion.MessageWithReply
import app.yeahbuddy.model.companion.PersonaListResponse
import app.yeahbuddy.model.companion.PersonaPresetDto
import app.yeahbuddy.model.companion.ReportRequest
import app.yeahbuddy.model.companion.ResetCompanionRequest
import app.yeahbuddy.model.companion.SendMessageRequest
import app.yeahbuddy.model.companion.SseEventCodec
import app.yeahbuddy.model.memory.MemoryDto
import app.yeahbuddy.model.memory.MemoryListResponse
import app.yeahbuddy.model.memory.MemoryPatchRequest
import app.yeahbuddy.model.memory.MemoryUndoRequest
import app.yeahbuddy.model.memory.MemoryUndoResponse
import app.yeahbuddy.model.sync.PullResult
import app.yeahbuddy.model.sync.PushRequest
import app.yeahbuddy.model.sync.PushResult
import app.yeahbuddy.privacy.ExportFile
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.HttpTimeoutConfig
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.timeout
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.prepareRequest
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.request.url
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsBytes
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.http.encodeURLPathPart
import io.ktor.http.isSuccess
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.CancellationException
import kotlinx.io.IOException
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/** GET /v1/catalog: the changes since a version, or "nothing new" (304). */
sealed interface CatalogFetch {
    /** [etag] goes back as `If-None-Match` next time. */
    data class Updated(val delta: CatalogDeltaDto, val etag: String?) : CatalogFetch

    data object NotModified : CatalogFetch
}

/** Sent on every request: `X-Platform` (ios/android) and `X-Client-Version` (the app's version name). */
data class ClientHeaders(val platform: String, val appVersion: String)

@Suppress("TooManyFunctions") // one method per endpoint by design; the request plumbing is shared in call()
class ApiClient(
    engine: HttpClientEngine,
    private val baseUrl: BaseUrlProvider,
    private val tokens: TokenProvider = TokenProvider.None,
    private val clientHeaders: ClientHeaders? = null,
    /** M17: told about every 401 `account_deleting`, whichever call got it. */
    private val accountDeleting: AccountDeletingSignal? = null,
) {

    private val json = Json { ignoreUnknownKeys = true }

    private val http = HttpClient(engine) {
        expectSuccess = false // we look at the status ourselves and turn errors into AppError.Api
        install(ContentNegotiation) { json(json) }
        install(HttpTimeout) { requestTimeoutMillis = 10_000 }
    }

    suspend fun getConfig(): ApiResult<ServerConfig> =
        call(authenticated = false, build = { base -> url(base + "v1/config") }) {
            ServerConfig(
                config = it.body(),
                serverVersion =
                it.headers[SERVER_VERSION_HEADER] ?: ServerConfig.UNKNOWN_VERSION,
            )
        }

    /** POST /v1/me: create or update the user after every sign-in or link (200 existing, 201 created). */
    suspend fun upsertMe(request: UpsertMeRequest): ApiResult<MeResponse> =
        call(build = { base -> jsonBody(HttpMethod.Post, base + "v1/me", request) }) { it.body() }

    /** GET /v1/me: 404 `not_found` until the first POST. */
    suspend fun getMe(): ApiResult<MeResponse> = call(build = { base -> url(base + "v1/me") }) { it.body() }

    suspend fun updateMe(request: UpdateMeRequest): ApiResult<UserDto> =
        call(build = { base -> jsonBody(HttpMethod.Patch, base + "v1/me", request) }) { it.body() }

    /**
     * PATCH /v1/me/profile: only the fields that are set change. 403 `consent_required` when it carries health data
     * without a current health_ai consent (nothing is stored then); 400 `validation_failed`; 404 before POST /v1/me.
     */
    suspend fun updateProfile(request: UpdateProfileRequest): ApiResult<ProfileDto> =
        call(build = { base -> jsonBody(HttpMethod.Patch, base + "v1/me/profile", request) }) { it.body() }

    /** DELETE /v1/me: schedules deletion. [idempotencyKey] (a UUID) makes a retry return the same request. */
    suspend fun deleteMe(idempotencyKey: String): ApiResult<DataRequestDto> = call(
        build = { base ->
            method = HttpMethod.Delete
            url(base + "v1/me")
            header(IDEMPOTENCY_KEY_HEADER, idempotencyKey)
        },
    ) { it.body() }

    /** POST /v1/me/export (M17): 202 with the export request; an open one comes back again; 429 after 3 a day. */
    suspend fun requestExport(idempotencyKey: String): ApiResult<DataRequestDto> = call(
        build = { base ->
            method = HttpMethod.Post
            url(base + "v1/me/export")
            header(IDEMPOTENCY_KEY_HEADER, idempotencyKey)
        },
    ) { it.body() }

    /** GET /v1/me/data-requests (M17): the last 10 exports and deletions, newest first. */
    suspend fun getDataRequests(): ApiResult<List<DataRequestDto>> =
        call(build = { base -> url(base + "v1/me/data-requests") }) { it.body<DataRequestListResponse>().items }

    /** GET /v1/me/data-requests/{id}/file (M17): the export's JSON; 404 when it isn't ready, expired or not ours. */
    suspend fun downloadExport(id: String): ApiResult<ExportFile> = call(
        build = { base ->
            url(base + "v1/me/data-requests/" + id.encodeURLPathPart() + "/file")
            timeout { requestTimeoutMillis = SYNC_TIMEOUT_MS }
        },
    ) { ExportFile(ExportFile.safeName(it.headers[HttpHeaders.ContentDisposition]), it.bodyAsBytes()) }

    suspend fun registerDevice(request: DeviceRegistration): ApiResult<DeviceDto> =
        call(build = { base -> jsonBody(HttpMethod.Post, base + "v1/me/devices", request) }) { it.body() }

    /** DELETE /v1/me/devices/{id}: 204, or 404 if it isn't this user's device. */
    suspend fun removeDevice(deviceId: String): ApiResult<Unit> = call(
        build = { base ->
            method = HttpMethod.Delete
            url(base + "v1/me/devices/" + deviceId.encodeURLPathPart())
        },
    ) { }

    suspend fun getConsents(): ApiResult<List<ConsentDto>> =
        call(build = { base -> url(base + "v1/me/consents") }) { it.body<ConsentListResponse>().items }

    suspend fun updateConsents(request: ConsentUpdateRequest): ApiResult<List<ConsentDto>> =
        call(build = { base -> jsonBody(HttpMethod.Put, base + "v1/me/consents", request) }) {
            it.body<ConsentListResponse>().items
        }

    /**
     * GET /v1/catalog?since=N: exercises and programs published or hidden after version [since] (everything when
     * [since] is 0, or larger than the server's latest). [etag] from the last 200 lets the server answer 304.
     */
    suspend fun getCatalog(since: Long, etag: String?): ApiResult<CatalogFetch> = call(
        build = { base ->
            url(base + "v1/catalog")
            parameter("since", since)
            etag?.let { header(HttpHeaders.IfNoneMatch, it) }
        },
        notModified = { CatalogFetch.NotModified },
    ) { CatalogFetch.Updated(delta = it.body(), etag = it.headers[HttpHeaders.ETag]) }

    /**
     * POST /v1/sync/push: 1–500 outbox changes, parent-first. Every changeId comes back in exactly one of applied /
     * skipped / rejected. 413 = the batch is too big (halve it); 429 carries Retry-After; 404 until POST /v1/me.
     */
    suspend fun syncPush(request: PushRequest): ApiResult<PushResult> = call(
        build = { base ->
            jsonBody(HttpMethod.Post, base + "v1/sync/push", request)
            timeout { requestTimeoutMillis = SYNC_TIMEOUT_MS }
        },
    ) { it.body() }

    /** GET /v1/sync/pull?since=N&limit=M: rows changed after version [since], at most [limit] per table. */
    suspend fun syncPull(since: Long, limit: Int): ApiResult<PullResult> = call(
        build = { base ->
            url(base + "v1/sync/pull")
            parameter("since", since)
            parameter("limit", limit)
            timeout { requestTimeoutMillis = SYNC_TIMEOUT_MS }
        },
    ) { it.body() }

    // ---- M10 companion (docs/plans/M10-interfaces.md §1) ----

    /** GET /v1/companion/personas: the persona presets (no consent needed). */
    suspend fun getPersonas(): ApiResult<List<PersonaPresetDto>> =
        call(build = { base -> url(base + "v1/companion/personas") }) { it.body<PersonaListResponse>().items }

    /** GET /v1/companion: 404 `not_found` before the user created one; 403 `consent_required` without health_ai. */
    suspend fun getCompanion(): ApiResult<CompanionDto> =
        call(build = { base -> url(base + "v1/companion") }) { it.body() }

    /** PUT /v1/companion: create or change it. 400 `validation_failed` for a bad name, face, persona or tone. */
    suspend fun putCompanion(companion: CompanionDto): ApiResult<CompanionDto> =
        call(build = { base -> jsonBody(HttpMethod.Put, base + "v1/companion", companion) }) { it.body() }

    /**
     * POST /v1/companion/reset (M17): 204. Name, style, chat and cards go; memory too when asked. Nothing to reset is
     * also 204, so [idempotencyKey] (a UUID per tap) only spares the server repeated work on a retry.
     */
    suspend fun resetCompanion(request: ResetCompanionRequest, idempotencyKey: String): ApiResult<Unit> = call(
        build = { base ->
            jsonBody(HttpMethod.Post, base + "v1/companion/reset", request)
            header(IDEMPOTENCY_KEY_HEADER, idempotencyKey)
        },
    ) { }

    /** GET /v1/companion/messages: newest first; [cursor] from the last page's `nextCursor` (null = newest). */
    suspend fun getCompanionMessages(cursor: String?, limit: Int): ApiResult<MessagePage> = call(
        build = { base ->
            url(base + "v1/companion/messages")
            cursor?.let { parameter("cursor", it) }
            parameter("limit", limit)
        },
    ) { it.body() }

    /** GET /v1/companion/messages/{id}: the message and its reply (partial while it is still streaming). */
    suspend fun getCompanionMessage(id: String): ApiResult<MessageWithReply> =
        call(build = { base -> url(base + "v1/companion/messages/" + id.encodeURLPathPart()) }) { it.body() }

    /** POST /v1/companion/messages/{id}/report: 204, also when repeated; 404 unless it is the user's own reply. */
    suspend fun reportCompanionMessage(id: String, request: ReportRequest): ApiResult<Unit> = call(
        build = { base ->
            jsonBody(HttpMethod.Post, base + "v1/companion/messages/" + id.encodeURLPathPart() + "/report", request)
        },
    ) { }

    /** POST /v1/companion/cards/{cardId}/confirm: the card was started as workout [request]; 409 for another one. */
    suspend fun confirmCompanionCard(cardId: String, request: CardConfirmRequest): ApiResult<Unit> = call(
        build = { base ->
            jsonBody(HttpMethod.Post, base + "v1/companion/cards/" + cardId.encodeURLPathPart() + "/confirm", request)
        },
    ) { }

    /** POST /v1/companion/cards/{cardId}/dismiss: 204; 409 `conflict` once it was started. */
    suspend fun dismissCompanionCard(cardId: String): ApiResult<Unit> = call(
        build = { base ->
            method = HttpMethod.Post
            url(base + "v1/companion/cards/" + cardId.encodeURLPathPart() + "/dismiss")
        },
    ) { }

    // ---- M11 memory (docs/plans/M11-interfaces.md §1) ----

    /** GET /v1/memories: the active memories, newest first; 403 `consent_required` without a current consent. */
    suspend fun getMemories(): ApiResult<MemoryListResponse> =
        call(build = { base -> url(base + "v1/memories") }) { it.body() }

    /** PATCH /v1/memories/{id}: 404 when it is gone, 409 `conflict` for a stale revision. */
    suspend fun patchMemory(id: String, request: MemoryPatchRequest): ApiResult<MemoryDto> = call(
        build = { base -> jsonBody(HttpMethod.Patch, base + "v1/memories/" + id.encodeURLPathPart(), request) },
    ) { it.body() }

    /** DELETE /v1/memories/{id}: 204, also for an unknown id; no consent needed. */
    suspend fun deleteMemory(id: String): ApiResult<Unit> = call(
        build = { base ->
            method = HttpMethod.Delete
            url(base + "v1/memories/" + id.encodeURLPathPart())
        },
    ) { }

    /** DELETE /v1/memories: every memory of the user; no consent needed. */
    suspend fun deleteAllMemories(): ApiResult<Unit> = call(
        build = { base ->
            method = HttpMethod.Delete
            url(base + "v1/memories")
        },
    ) { }

    /** POST /v1/memories/{id}/undo: 404 when the memory is gone, 409 `undo_stale` once it changed since. */
    suspend fun undoMemory(id: String, request: MemoryUndoRequest): ApiResult<MemoryUndoResponse> = call(
        build = { base ->
            jsonBody(HttpMethod.Post, base + "v1/memories/" + id.encodeURLPathPart() + "/undo", request)
        },
    ) { it.body() }

    /**
     * POST /v1/companion/messages: the reply as a stream of events, each handed to [onEvent] as it arrives (unknown
     * events are skipped); [onOpen] runs once the server accepted it (200), before the first event. An error status
     * before the stream is a Failure like any call; a connection that drops at any point is [AppError.Offline]. No
     * overall time limit (a turn can take 150 s); only 60 s of silence counts as a drop (the server pings every 15 s).
     */
    suspend fun streamCompanionMessage(
        request: SendMessageRequest,
        onOpen: () -> Unit = {},
        onEvent: suspend (CompanionStreamEvent) -> Unit,
    ): ApiResult<Unit> = guarded {
        val base = baseUrl.baseUrl()
        val configure: HttpRequestBuilder.() -> Unit = {
            jsonBody(HttpMethod.Post, base + "v1/companion/messages", request)
            header(HttpHeaders.Accept, EVENT_STREAM)
            timeout {
                requestTimeoutMillis = HttpTimeoutConfig.INFINITE_TIMEOUT_MS
                socketTimeoutMillis = STREAM_SILENCE_TIMEOUT_MS
            }
        }
        val stream = Stream(configure, onOpen, onEvent)
        var error = streamOnce(forceRefresh = false, stream)
        if (error is AppError.Api && error.httpStatus == UNAUTHORIZED && error.code == AppError.Api.UNAUTHENTICATED) {
            error = streamOnce(forceRefresh = true, stream)
        }
        error?.let { ApiResult.Failure(it) } ?: ApiResult.Ok(Unit)
    }

    /** One streamed attempt: null when the body was read to its end, else the error status's AppError. */
    private suspend fun streamOnce(forceRefresh: Boolean, stream: Stream): AppError? {
        val token = tokens.idToken(forceRefresh) ?: return AppError.Api.notSignedIn()
        return http.prepareRequest {
            stream.configure(this)
            standardHeaders(token)
        }.execute { response ->
            if (response.status.isSuccess()) {
                stream.onOpen()
                response.bodyAsChannel().readSseFrames { frame ->
                    SseEventCodec.decode(frame.event, frame.data)?.let { stream.onEvent(it) }
                }
                null
            } else {
                apiError(response)
            }
        }
    }

    private class Stream(
        val configure: HttpRequestBuilder.() -> Unit,
        val onOpen: () -> Unit,
        val onEvent: suspend (CompanionStreamEvent) -> Unit,
    )

    private inline fun <reified B : Any> HttpRequestBuilder.jsonBody(method: HttpMethod, url: String, body: B) {
        this.method = method
        url(url)
        contentType(ContentType.Application.Json)
        setBody(body)
    }

    // The one place that maps failures: network → Offline, error status → Api, anything unreadable → Unexpected.
    // [notModified]: the value for a 304 on a conditional GET; without it a 304 is an error like any non-2xx.
    private suspend fun <T> call(
        authenticated: Boolean = true,
        build: HttpRequestBuilder.(baseUrl: String) -> Unit,
        notModified: (() -> T)? = null,
        read: suspend (HttpResponse) -> T,
    ): ApiResult<T> = guarded {
        val base = baseUrl.baseUrl()
        var response = send(authenticated, forceRefresh = false) { build(base) }
        if (response != null && authenticated && response.status == HttpStatusCode.Unauthorized) {
            val error = apiError(response)
            // Only an expired/revoked token is worth one refresh; e.g. a failed App Check is not.
            response = if (error.code == AppError.Api.UNAUTHENTICATED) {
                send(authenticated, forceRefresh = true) { build(base) }
            } else {
                return@guarded ApiResult.Failure(error)
            }
        }
        when {
            response == null -> ApiResult.Failure(AppError.Api.notSignedIn())
            response.status.isSuccess() -> ApiResult.Ok(read(response))
            response.status == HttpStatusCode.NotModified && notModified != null -> ApiResult.Ok(notModified())
            else -> ApiResult.Failure(apiError(response))
        }
    }

    @Suppress("TooGenericExceptionCaught") // boundary: every other failure must become Unexpected, not a crash
    private inline fun <T> guarded(block: () -> ApiResult<T>): ApiResult<T> = try {
        block()
    } catch (e: CancellationException) {
        throw e // never swallow coroutine cancellation
    } catch (ignored: IOException) {
        ApiResult.Failure(AppError.Offline) // includes timeouts (HttpRequestTimeoutException is an IOException)
    } catch (e: Exception) {
        ApiResult.Failure(AppError.Unexpected(e))
    }

    /** Sends one request; null when it needs a user and nobody is signed in (nothing is sent then). */
    private suspend fun send(
        authenticated: Boolean,
        forceRefresh: Boolean,
        configure: HttpRequestBuilder.() -> Unit, // not "build": that's HttpRequestBuilder's own member function
    ): HttpResponse? {
        val token = if (authenticated) tokens.idToken(forceRefresh) ?: return null else null
        return http.request {
            configure()
            standardHeaders(token)
        }
    }

    private fun HttpRequestBuilder.standardHeaders(token: String?) {
        clientHeaders?.let {
            header(PLATFORM_HEADER, it.platform)
            header(CLIENT_VERSION_HEADER, it.appVersion)
        }
        token?.let { bearerAuth(it) } // never logged anywhere
    }

    private suspend fun apiError(response: HttpResponse): AppError.Api {
        val status = response.status.value
        val headerRequestId = response.headers[REQUEST_ID_HEADER]
        val retryAfter = response.headers[HttpHeaders.RetryAfter]?.trim()?.toLongOrNull()
        val body = try {
            json.decodeFromString<ApiErrorEnvelope>(response.bodyAsText()).error
        } catch (ignored: SerializationException) {
            null // not our JSON error shape (e.g. a proxy's HTML page)
        }
        val error = if (body != null) {
            AppError.Api(body.code, body.message, body.requestId ?: headerRequestId, status, retryAfter)
        } else {
            AppError.Api(AppError.Api.UNKNOWN_CODE, "HTTP $status", headerRequestId, status, retryAfter)
        }
        if (error.isAccountDeleting) accountDeleting?.report()
        return error
    }

    private companion object {
        const val REQUEST_ID_HEADER = "X-Request-Id"
        const val SERVER_VERSION_HEADER = "X-Server-Version"
        const val PLATFORM_HEADER = "X-Platform"
        const val CLIENT_VERSION_HEADER = "X-Client-Version"
        const val IDEMPOTENCY_KEY_HEADER = "Idempotency-Key"

        /** Sync moves up to a few hundred KB each way; every other call keeps the 10 s default. */
        const val SYNC_TIMEOUT_MS = 30_000L

        /** A chat reply stream with no byte for this long is dropped (the server pings every 15 s). */
        const val STREAM_SILENCE_TIMEOUT_MS = 60_000L
        const val EVENT_STREAM = "text/event-stream"
        const val UNAUTHORIZED = 401
    }
}
