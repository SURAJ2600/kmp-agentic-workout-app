// The /v1/me* rules, between the routes (HTTP) and IdentityRepository (SQL), like a use case / interactor layer.
// Who the caller is (uid, provider, email) always comes from the verified token (VerifiedUser), never from a body.
// Account status applies to every call (AccountStatus.kt): no row -> 404, `deleting` -> 401 `account_deleting`,
// `blocked` -> 403. Deletion itself stays possible for a blocked user (GDPR right to erasure).
// Export and the request list live in [privacy] (PrivacyService, M17).
package app.yeahbuddy.server.identity

import app.yeahbuddy.model.account.AccessDto
import app.yeahbuddy.model.account.AccessSource
import app.yeahbuddy.model.account.AccessState
import app.yeahbuddy.model.account.CompanionDto
import app.yeahbuddy.model.account.ConsentDto
import app.yeahbuddy.model.account.ConsentUpdateRequest
import app.yeahbuddy.model.account.CreditsDto
import app.yeahbuddy.model.account.DataRequestDto
import app.yeahbuddy.model.account.DeviceDto
import app.yeahbuddy.model.account.DeviceRegistration
import app.yeahbuddy.model.account.MeResponse
import app.yeahbuddy.model.account.ProfileDto
import app.yeahbuddy.model.account.UpdateMeRequest
import app.yeahbuddy.model.account.UpdateProfileRequest
import app.yeahbuddy.model.account.UpsertMeRequest
import app.yeahbuddy.model.account.UserDto
import app.yeahbuddy.model.account.UserStatus
import app.yeahbuddy.profile.ProfileRules
import app.yeahbuddy.server.core.auth.AuthProviders
import app.yeahbuddy.server.core.auth.SessionRevoker
import app.yeahbuddy.server.core.auth.VerifiedUser
import app.yeahbuddy.server.core.http.ApiException
import io.ktor.http.HttpStatusCode
import org.slf4j.LoggerFactory
import java.time.Clock
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.Year
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.UUID

class IdentityService(
    private val repository: IdentityRepository,
    private val sessions: SessionRevoker,
    private val clock: Clock = Clock.systemUTC(),
    /** The user's companion for /v1/me (the companion module, M10); null = none yet. */
    private val companionOf: suspend (uid: String) -> CompanionDto? = { null },
) {
    val healthAiConsent = repository.healthAiConsent

    /** POST /v1/me/export, GET /v1/me/data-requests and the export download (M17). */
    val privacy = PrivacyService(repository, clock)

    /** POST /v1/me. [MeResponse.created] = this call inserted the account (201). */
    suspend fun upsertMe(caller: VerifiedUser, request: UpsertMeRequest): MeResponse {
        val country = IdentityValidation.country(request.country)
        val new = NewUser(
            id = caller.uid,
            provider = caller.provider,
            email = storableEmail(caller),
            timezone = IdentityValidation.timezone(request.timezone),
            country = country,
            units = IdentityValidation.units(request.units) ?: IdentityValidation.defaultUnits(country),
        )
        return when (val outcome = repository.upsertUser(new, now())) {
            is UpsertOutcome.Created -> me(caller, outcome.user).copy(created = true)

            is UpsertOutcome.Existing -> me(caller, requireActive(outcome.user))

            UpsertOutcome.EmailTaken -> {
                log.warn("me_upsert=email_conflict uid={}", caller.uid) // never the email itself
                throw ApiException.conflict("This email already belongs to another account")
            }
        }
    }

    /**
     * The token's email only when it is proven: `email_verified`, or an address from Google/Apple (they own it).
     * Anyone can type someone else's address into a password sign-up; storing it in the UNIQUE users.email would
     * lock the real owner out (409) when they later sign up with Google.
     */
    private fun storableEmail(caller: VerifiedUser): String? =
        caller.email.takeIf { caller.emailVerified || caller.provider in IDP_PROVIDERS }

    /** GET /v1/me. */
    suspend fun getMe(caller: VerifiedUser): MeResponse = me(caller, repository.activeUser(caller.uid))

    /** PATCH /v1/me. Only the fields that are set change. */
    suspend fun updateMe(caller: VerifiedUser, request: UpdateMeRequest): UserDto {
        repository.activeUser(caller.uid)
        val name = request.displayName?.let(IdentityValidation::displayName)
        val update = UserUpdate(
            displayName = name,
            clearDisplayName = request.displayName != null && name == null,
            timezone = request.timezone?.let(IdentityValidation::timezone),
            units = IdentityValidation.units(request.units),
        )
        val user = repository.updateUser(caller.uid, update, now()) ?: throw noAccount()
        return user.toDto(caller)
    }

    /**
     * PATCH /v1/me/profile. Only the fields that are set change. Health fields (body stats, injuries) need a current
     * health_ai consent, checked inside the write transaction: without it -> 403 `consent_required`, nothing written.
     * Logs say only whether health data was involved, never a value.
     */
    suspend fun updateProfile(caller: VerifiedUser, request: UpdateProfileRequest): ProfileDto {
        val clean = validProfile(request, latestCalendarYear())
        val health = ProfileRules.touchesHealthData(clean)
        repository.activeUser(caller.uid)
        return when (val outcome = repository.updateProfile(caller.uid, clean, health, now())) {
            is ProfileUpdateOutcome.Updated -> {
                log.info("profile_update=ok uid={} health={}", caller.uid, health)
                outcome.view.profile
            }

            ProfileUpdateOutcome.ConsentRequired -> {
                log.info("profile_update=consent_required uid={} health=true", caller.uid)
                throw HealthAiConsent.consentRequired()
            }
        }
    }

    /** The newest calendar year anywhere on Earth (UTC+14): a phone past New Year isn't refused its birth year. */
    private fun latestCalendarYear(): Int = Year.now(clock.withZone(ZoneOffset.ofHours(LATEST_UTC_OFFSET_HOURS))).value

    /**
     * DELETE /v1/me: status `deleting` + a deletion request due in [DELETION_GRACE_DAYS] days, committed first; then
     * every session is revoked. A repeat call returns the open request (and revokes again, in case that failed).
     */
    suspend fun requestDeletion(caller: VerifiedUser): DataRequestDto {
        val now = now()
        val request = repository.dataRequests.requestDeletion(caller.uid, now, now.plusDays(DELETION_GRACE_DAYS))
            ?: throw noAccount()
        sessions.revokeSessions(caller.uid)
        log.info("account_deletion=requested uid={} request={}", caller.uid, request.id)
        return request
    }

    /** POST /v1/me/devices. */
    suspend fun registerDevice(caller: VerifiedUser, registration: DeviceRegistration): DeviceDto {
        val device = DeviceUpsert(
            installIdHash = IdentityValidation.installIdHash(registration.installId),
            platform = IdentityValidation.platform(registration.platform),
            model = IdentityValidation.shortText("model", registration.model),
            osVersion = IdentityValidation.shortText("osVersion", registration.osVersion),
            appVersion = IdentityValidation.shortText("appVersion", registration.appVersion),
            pushToken = IdentityValidation.shortText("pushToken", registration.pushToken),
            pushEnabled = registration.pushEnabled,
        )
        repository.activeUser(caller.uid)
        return repository.upsertDevice(caller.uid, device, now())
    }

    /** DELETE /v1/me/devices/{id}: 404 unless it is one of the caller's devices (no probing of other ids). */
    suspend fun removeDevice(caller: VerifiedUser, deviceId: String?) {
        repository.activeUser(caller.uid)
        val id = deviceId?.let { runCatching { UUID.fromString(it) }.getOrNull() }
        if (id == null || !repository.deleteDevice(caller.uid, id)) throw ApiException.notFound("No such device")
    }

    /** GET /v1/me/consents: the latest answer per kind. */
    suspend fun consents(caller: VerifiedUser): List<ConsentDto> {
        repository.activeUser(caller.uid)
        return repository.latestConsents(caller.uid)
    }

    /**
     * PUT /v1/me/consents: appends the choices ([platformHeader] = `X-Platform`, stored as the source). A health_ai
     * grant without a confirmed age (this request or stored) is 403 `consent_required` and records nothing.
     */
    suspend fun recordConsents(
        caller: VerifiedUser,
        request: ConsentUpdateRequest,
        platformHeader: String?,
    ): List<ConsentDto> {
        val choices = IdentityValidation.consentChoices(request.items)
        val source = IdentityValidation.consentSource(platformHeader)
        repository.activeUser(caller.uid)
        return when (val outcome = repository.recordConsents(caller.uid, choices, source, now())) {
            is ConsentsOutcome.Recorded -> outcome.current

            ConsentsOutcome.AgeNotConfirmed -> {
                log.info("consents=age_not_confirmed uid={} health_ai=true", caller.uid)
                throw ApiException(
                    HttpStatusCode.Forbidden,
                    "consent_required",
                    "A health_ai grant needs age_confirmed at the current version",
                )
            }
        }
    }

    // Profile and consent state are read in one transaction: body stats only while health_ai is current.
    private suspend fun me(caller: VerifiedUser, user: UserRecord): MeResponse {
        val view = repository.profileView(user.id)
        return MeResponse(
            user = user.toDto(caller),
            profile = view.profile,
            access = defaultAccess(user, consentRequired = !view.healthConsentCurrent),
            companion = companionOf(user.id),
        )
    }

    // Subscriptions and credits arrive in M08/M09; until then everyone has no plan and no AI credits.
    private fun defaultAccess(user: UserRecord, consentRequired: Boolean) = AccessDto(
        state = AccessState.NONE,
        source = AccessSource.NONE,
        showPaywall = false,
        consentRequired = consentRequired,
        credits = CreditsDto(dailyAllowance = 0, usedToday = 0, remainingToday = 0, resetsAt = nextMidnight(user)),
        isGuest = user.authProvider == AuthProviders.ANONYMOUS,
    )

    /** Credits reset at the user's local midnight; sent in UTC. */
    private fun nextMidnight(user: UserRecord) = ZoneId.of(user.timezone).let { zone ->
        LocalDate.now(clock.withZone(zone)).plusDays(1).atStartOfDay(zone).toOffsetDateTime().toKotlinInstant()
    }

    private fun now(): OffsetDateTime = OffsetDateTime.now(clock).withOffsetSameInstant(ZoneOffset.UTC)

    companion object {
        /** Days between a deletion request and the permanent delete (API Design). */
        const val DELETION_GRACE_DAYS = 30L
        private const val LATEST_UTC_OFFSET_HOURS = 14
        private val IDP_PROVIDERS = setOf(AuthProviders.GOOGLE, AuthProviders.APPLE)
        private val log = LoggerFactory.getLogger(IdentityService::class.java)
    }
}

/** emailVerified comes from the token (Firebase owns it), and only means something when there is an email. */
private fun UserRecord.toDto(caller: VerifiedUser) = UserDto(
    id = id,
    authProvider = authProvider,
    timezone = timezone,
    units = units,
    status = status,
    createdAt = createdAt.toKotlinInstant(),
    email = email,
    emailVerified = email?.let { caller.emailVerified },
    displayName = displayName,
    country = country,
)
