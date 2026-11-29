// Talks to the account endpoints (/v1/me, /v1/me/devices, /v1/me/consents) on behalf of the session and auth
// stores. Stores depend on the interface, so their tests can use a fake or the real one over a MockEngine.
package app.yeahbuddy.account

import app.yeahbuddy.auth.TokenProvider
import app.yeahbuddy.config.AppEnvironment
import app.yeahbuddy.core.IdGenerator
import app.yeahbuddy.core.UuidV7IdGenerator
import app.yeahbuddy.model.account.ConsentDto
import app.yeahbuddy.model.account.ConsentKinds
import app.yeahbuddy.model.account.ConsentUpdateItem
import app.yeahbuddy.model.account.ConsentUpdateRequest
import app.yeahbuddy.model.account.DataRequestDto
import app.yeahbuddy.model.account.DeviceDto
import app.yeahbuddy.model.account.DeviceRegistration
import app.yeahbuddy.model.account.HealthAiPolicy
import app.yeahbuddy.model.account.MeResponse
import app.yeahbuddy.model.account.UpsertMeRequest
import app.yeahbuddy.network.ApiClient
import app.yeahbuddy.network.ApiResult
import app.yeahbuddy.network.AppError
import app.yeahbuddy.platform.DeviceInfo
import app.yeahbuddy.security.InstallIdProvider
import app.yeahbuddy.settings.AppSettings
import kotlinx.coroutines.CancellationException
import kotlinx.io.IOException

/** Versions of the texts the user accepts; bump one when its text changes (stored with each consent row). */
object PolicyVersions {
    const val TERMS = "terms-2026-11"
    const val PRIVACY = "privacy-2026-11"
    const val MARKETING_EMAIL = "marketing-2026-11"
    const val ANALYTICS = "analytics-2026-11"
    const val AD_TRACKING = "ad-tracking-2026-11"
    const val HEALTH_AI = HealthAiPolicy.VERSION

    /** "I'm 16 or older": the age is part of the version, so a different age rule asks again. */
    const val AGE = "age-16-2026-11"
}

interface AccountRepository {
    /**
     * POST /v1/me with this phone's time zone, locale and country. Pass [forceRefreshToken] right after a link or
     * sign-in: the cached ID token still says "anonymous" until it is refreshed, and the server reads the provider
     * from the token.
     */
    suspend fun upsertMe(forceRefreshToken: Boolean = false): ApiResult<MeResponse>

    /** POST /v1/me/devices for [uid], remembering the device id so sign-out can remove it. */
    suspend fun registerDevice(uid: String): ApiResult<DeviceDto>

    /** DELETE /v1/me/devices/{id} for [uid]'s device on this phone; Ok if it was never registered. */
    suspend fun removeDevice(uid: String): ApiResult<Unit>

    /**
     * Keeps [items] on this phone for [uid] until the server has them: a consent must never be lost because the
     * network dropped. Survives app restarts; cleared on sign-out. A newer choice for a kind replaces a queued one.
     */
    fun queueConsents(uid: String, items: List<ConsentUpdateItem>)

    /** What waits in [uid]'s queue right now. */
    fun queuedConsents(uid: String): List<ConsentUpdateItem>

    /**
     * PUT /v1/me/consents with everything queued for [uid]. Items leave the queue when the server confirmed them, or
     * when it refused them for good (M17, else one bad item jams the queue forever): a 403 drops the `health_ai`
     * grants (the rest is sent again once), a 400 drops the whole batch. Then the caller re-reads the history.
     * Ok(empty) without a request when nothing is queued. The caller must be signed in as [uid].
     */
    suspend fun sendPendingConsents(uid: String): ApiResult<List<ConsentDto>>

    /** DELETE /v1/me (M17): 202 with the deletion request; its `dueAt` is when the data is gone for good. */
    suspend fun deleteAccount(): ApiResult<DataRequestDto>

    /** GET /v1/me/consents: the latest choice per kind. */
    suspend fun consents(): ApiResult<List<ConsentDto>>
}

/**
 * The consent step every account passes once (guests don't): 16 or older, Terms and Privacy at the current
 * versions, plus marketing email only when ticked. Bumping a version in [PolicyVersions] asks everyone again.
 */
object SignUpConsents {
    private val required = listOf(
        ConsentKinds.AGE_CONFIRMED to PolicyVersions.AGE,
        ConsentKinds.TERMS to PolicyVersions.TERMS,
        ConsentKinds.PRIVACY to PolicyVersions.PRIVACY,
    )

    /** The current required versions in one string; remembered per user once they are known to be given. */
    val versionKey: String = required.joinToString(",") { (kind, version) -> "$kind=$version" }

    fun items(marketingEmail: Boolean): List<ConsentUpdateItem> = buildList {
        required.forEach { (kind, version) -> add(ConsentUpdateItem(kind, granted = true, policyVersion = version)) }
        if (marketingEmail) {
            add(ConsentUpdateItem(ConsentKinds.MARKETING_EMAIL, true, PolicyVersions.MARKETING_EMAIL))
        }
    }

    /** True when the latest choice of every required kind is "granted" at the current version. */
    fun areGiven(consents: List<ConsentDto>): Boolean {
        val latest = consents.groupBy { it.kind }.mapValues { (_, rows) -> rows.maxBy { it.createdAt } }
        return required.all { (kind, version) ->
            latest[kind]?.let { it.granted && it.policyVersion == version } == true
        }
    }
}

class ApiAccountRepository(
    private val api: ApiClient,
    private val tokens: TokenProvider,
    private val device: DeviceInfo,
    private val installIds: InstallIdProvider,
    private val settings: AppSettings,
    private val env: AppEnvironment,
    private val ids: IdGenerator = UuidV7IdGenerator,
) : AccountRepository {

    override suspend fun upsertMe(forceRefreshToken: Boolean): ApiResult<MeResponse> {
        val refreshFailure = if (forceRefreshToken) refreshToken() else null
        return refreshFailure?.let { ApiResult.Failure(it) } ?: api.upsertMe(
            UpsertMeRequest(timezone = device.timezoneId(), locale = device.locale(), country = device.country()),
        )
    }

    // The SDK caches the fresh token, so the next request (which asks without forcing) carries it.
    // Any SDK error becomes a result: a token problem must never crash the app or the store that asked.
    @Suppress("TooGenericExceptionCaught") // boundary to the platform SDKs, like ApiClient.call
    private suspend fun refreshToken(): AppError? = try {
        if (tokens.idToken(forceRefresh = true) == null) AppError.Api.notSignedIn() else null
    } catch (e: CancellationException) {
        throw e
    } catch (ignored: IOException) {
        AppError.Offline
    } catch (e: Exception) {
        AppError.Unexpected(e)
    }

    override suspend fun registerDevice(uid: String): ApiResult<DeviceDto> {
        val result = api.registerDevice(
            DeviceRegistration(
                installId = installIds.installId(),
                platform = device.platform,
                model = device.model,
                osVersion = device.osVersion,
                appVersion = env.appVersion,
                pushEnabled = false, // push tokens arrive in M14
            ),
        )
        if (result is ApiResult.Ok) settings.saveDeviceId(uid, result.value.id)
        return result
    }

    override suspend fun removeDevice(uid: String): ApiResult<Unit> {
        val deviceId = settings.deviceId(uid) ?: return ApiResult.Ok(Unit)
        return api.removeDevice(deviceId)
    }

    override fun queueConsents(uid: String, items: List<ConsentUpdateItem>) {
        val kinds = items.map { it.kind }.toSet()
        settings.savePendingConsents(uid, settings.pendingConsents(uid).filterNot { it.kind in kinds } + items)
    }

    override suspend fun consents(): ApiResult<List<ConsentDto>> = api.getConsents()

    override fun queuedConsents(uid: String): List<ConsentUpdateItem> = settings.pendingConsents(uid)

    override suspend fun sendPendingConsents(uid: String): ApiResult<List<ConsentDto>> = send(uid, retryRest = true)

    private suspend fun send(uid: String, retryRest: Boolean): ApiResult<List<ConsentDto>> {
        val sent = settings.pendingConsents(uid)
        if (sent.isEmpty()) return ApiResult.Ok(emptyList())
        val result = api.updateConsents(ConsentUpdateRequest(sent))
        val status = ((result as? ApiResult.Failure)?.error as? AppError.Api)?.httpStatus
        // Only what was sent leaves the queue; a choice queued meanwhile waits for the next send.
        val done = when {
            result is ApiResult.Ok || status == AppError.Api.HTTP_BAD_REQUEST -> sent
            status == AppError.Api.HTTP_FORBIDDEN -> sent.filter { it.kind == ConsentKinds.HEALTH_AI && it.granted }
            else -> emptyList() // offline, server error: kept for the next send
        }
        if (done.isNotEmpty()) settings.savePendingConsents(uid, settings.pendingConsents(uid) - done.toSet())
        // The refused grant is out: the rest goes once more now. The caller still gets the 403 and re-reads history.
        val restWaits = status == AppError.Api.HTTP_FORBIDDEN && done.isNotEmpty() && done.size < sent.size
        if (restWaits && retryRest) send(uid, retryRest = false)
        return result
    }

    override suspend fun deleteAccount(): ApiResult<DataRequestDto> = api.deleteMe(ids.newId())
}
