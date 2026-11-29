// Database access for the /v1/me* routes (Exposed DSL over the V003 and V008 tables). Like a Room DAO + repository
// in one:
// every function takes the caller's uid and every query filters by it, so one user can never read or change another
// user's rows (a device id that isn't yours simply isn't found). JDBC blocks, so each call hops onto Dispatchers.IO
// and runs in its own transaction.
// Health data (body stats, injury memories) is only read or written after HealthAiConsent.isCurrent, in the same
// transaction, after HealthDataLock.lock: a consent withdrawal locks the same row, so the two can never interleave.
// memory.* belongs to the memory module: injuries and the withdrawal wipe go through [HealthDataHooks] (M11).
package app.yeahbuddy.server.identity

import app.yeahbuddy.account.PolicyVersions
import app.yeahbuddy.model.account.ConsentDto
import app.yeahbuddy.model.account.ConsentKinds
import app.yeahbuddy.model.account.DataRequestDto
import app.yeahbuddy.model.account.DataRequestKind
import app.yeahbuddy.model.account.DataRequestStatus
import app.yeahbuddy.model.account.DeviceDto
import app.yeahbuddy.model.account.ProfileDto
import app.yeahbuddy.model.account.UpdateProfileRequest
import app.yeahbuddy.model.account.UserStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.exposed.v1.core.JoinType
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.greater
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.core.neq
import org.jetbrains.exposed.v1.core.or
import org.jetbrains.exposed.v1.core.statements.UpdateBuilder
import org.jetbrains.exposed.v1.exceptions.ExposedSQLException
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.JdbcTransaction
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.insertIgnore
import org.jetbrains.exposed.v1.jdbc.select
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.exposed.v1.jdbc.update
import java.math.BigDecimal
import java.time.OffsetDateTime
import java.util.UUID
import kotlin.time.Instant
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import kotlin.uuid.toJavaUuid

/** One identity.users row. */
data class UserRecord(
    val id: String,
    val email: String?,
    val authProvider: String,
    val displayName: String?,
    val country: String?,
    val timezone: String,
    val units: String,
    val status: String,
    val createdAt: OffsetDateTime,
)

/** What POST /v1/me knows about a user: [provider] and [email] from the verified token, the rest from the phone. */
data class NewUser(
    val id: String,
    val provider: String,
    val email: String?,
    val timezone: String,
    val country: String?,
    val units: String,
)

/** PATCH /v1/me changes; null = leave as is. [clearDisplayName] removes the name. */
data class UserUpdate(
    val displayName: String? = null,
    val clearDisplayName: Boolean = false,
    val timezone: String? = null,
    val units: String? = null,
)

/** POST /v1/me/devices, with the install ID already hashed. */
data class DeviceUpsert(
    val installIdHash: String,
    val platform: String,
    val model: String?,
    val osVersion: String?,
    val appVersion: String?,
    val pushToken: String?,
    val pushEnabled: Boolean?,
)

/** The profile as the API shows it: health fields left out unless [healthConsentCurrent]. */
data class ProfileView(val profile: ProfileDto, val healthConsentCurrent: Boolean)

sealed interface ProfileUpdateOutcome {
    data class Updated(val view: ProfileView) : ProfileUpdateOutcome

    /** The request carried health data without a current health_ai consent: nothing was written. */
    data object ConsentRequired : ProfileUpdateOutcome
}

/** Result of [IdentityRepository.recordConsents]. */
sealed interface ConsentsOutcome {
    /** Every choice was appended; [current] is the latest answer per kind. */
    data class Recorded(val current: List<ConsentDto>) : ConsentsOutcome

    /** A health_ai grant without "I'm 16 or older" at the current rule: nothing was recorded. */
    data object AgeNotConfirmed : ConsentsOutcome
}

sealed interface UpsertOutcome {
    data class Created(val user: UserRecord) : UpsertOutcome

    /** The row already existed. Only updated when it is `active` (a blocked or deleting row is left alone). */
    data class Existing(val user: UserRecord) : UpsertOutcome

    /** The token's email already belongs to another account (Firebase and our DB disagree). */
    data object EmailTaken : UpsertOutcome
}

/** [healthData] = the memory module's hooks for onboarding injuries and the withdrawal wipe (server/api wires them). */
class IdentityRepository(private val db: Database, private val healthData: HealthDataHooks) {

    /** The health_ai consent check, on the same database. */
    val healthAiConsent = HealthAiConsent(db)

    /** Export and deletion requests (and export files), on the same database. */
    val dataRequests = DataRequestRepository(db)

    /**
     * Creates the user (and their empty profile) or refreshes provider/email from the token.
     * INSERT ... ON CONFLICT DO NOTHING decides "created" atomically: of two racing first calls exactly one inserts,
     * the other waits for it and then updates (so exactly one 201).
     */
    suspend fun upsertUser(new: NewUser, now: OffsetDateTime): UpsertOutcome = try {
        inTransaction { upsertUserInTransaction(new, now) }
    } catch (e: ExposedSQLException) {
        // Only the email UNIQUE constraint can clash on the update (the id is the primary key we matched on).
        if (e.sqlState == UNIQUE_VIOLATION) UpsertOutcome.EmailTaken else throw e
    }

    private fun upsertUserInTransaction(new: NewUser, now: OffsetDateTime): UpsertOutcome {
        val inserted = Users.insertIgnore {
            it[id] = new.id
            it[email] = new.email
            it[authProvider] = new.provider
            it[timezone] = new.timezone
            it[country] = new.country
            it[units] = new.units
            it[status] = UserStatus.ACTIVE
            it[lastActiveAt] = now
            it[createdAt] = now
            it[updatedAt] = now
        }.insertedCount
        val existing = if (inserted == 1) null else findUserNow(new.id)
        return when {
            inserted == 1 -> {
                ensureProfile(new.id, now)
                UpsertOutcome.Created(findUserNow(new.id)!!)
            }

            // Nothing inserted and no row for this uid: the conflict was on the email (another account has it).
            existing == null -> UpsertOutcome.EmailTaken

            existing.status != UserStatus.ACTIVE -> UpsertOutcome.Existing(existing)

            else -> {
                Users.update({ Users.id eq new.id }) {
                    it[authProvider] = new.provider
                    if (new.email != null) it[email] = new.email // a linked account never loses its email
                    it[lastActiveAt] = now
                    it[updatedAt] = now
                }
                ensureProfile(new.id, now)
                UpsertOutcome.Existing(findUserNow(new.id)!!)
            }
        }
    }

    suspend fun findUser(uid: String): UserRecord? = inTransaction { findUserNow(uid) }

    private fun findUserNow(uid: String): UserRecord? =
        Users.selectAll().where { Users.id eq uid }.singleOrNull()?.toUser()

    /** [uid]'s profile and consent state, read together; body stats only while the health_ai consent is current. */
    suspend fun profileView(uid: String): ProfileView = inTransaction {
        profileViewNow(uid, healthConsentCurrent = HealthAiConsent.isCurrent(this, uid))
    }

    private fun profileViewNow(uid: String, healthConsentCurrent: Boolean): ProfileView {
        val row = UserProfiles.selectAll().where { UserProfiles.userId eq uid }.singleOrNull()
        return ProfileView(row?.toProfile(withHealth = healthConsentCurrent) ?: ProfileDto(), healthConsentCurrent)
    }

    /**
     * PATCH /v1/me/profile with an already validated [request]; [health] = it carries health data. One transaction:
     * lock the profile row -> check the health_ai consent -> write. Without a current consent a health request
     * writes nothing. [UpdateProfileRequest.injuries] replaces the active onboarding injuries (`[]` clears them).
     * `onboarding_completed_at` takes the server's [now], the first time only.
     */
    suspend fun updateProfile(
        uid: String,
        request: UpdateProfileRequest,
        health: Boolean,
        now: OffsetDateTime,
    ): ProfileUpdateOutcome = inTransaction {
        val locked = HealthDataLock.lock(this, uid, now)
        val consentCurrent = HealthAiConsent.isCurrent(this, uid)
        if (health && !consentCurrent) return@inTransaction ProfileUpdateOutcome.ConsentRequired

        UserProfiles.update({ UserProfiles.userId eq uid }) {
            it.writeAnswers(request)
            it.writeBodyStats(request)
            if (request.onboardingCompletedAt != null && locked[UserProfiles.onboardingCompletedAt] == null) {
                it[onboardingCompletedAt] = now
            }
            it[updatedAt] = now
        }
        request.injuries?.let { healthData.replaceOnboardingInjuries(this, uid, it, now) }
        ProfileUpdateOutcome.Updated(profileViewNow(uid, consentCurrent))
    }

    /**
     * health_ai withdrawn: body stats nulled and everything the coach remembers deleted (hard delete, GDPR; Q1: all
     * memories, their history and the "deleted" markers), in the caller's transaction after HealthDataLock.lock.
     */
    private fun JdbcTransaction.wipeHealthData(uid: String, now: OffsetDateTime) {
        healthData.erase(this, uid, now)
        UserProfiles.update({ UserProfiles.userId eq uid }) {
            it[heightCm] = null
            it[weightKg] = null
            it[birthYear] = null
            it[sex] = null
            it[updatedAt] = now
        }
    }

    /** Applies [update]; `timezone_changed_at` is set only when the zone really changes. Null = no such user. */
    suspend fun updateUser(uid: String, update: UserUpdate, now: OffsetDateTime): UserRecord? = inTransaction {
        val current = findUserNow(uid) ?: return@inTransaction null
        Users.update({ Users.id eq uid }) {
            if (update.clearDisplayName) it[displayName] = null
            update.displayName?.let { name -> it[displayName] = name }
            if (update.timezone != null && update.timezone != current.timezone) {
                it[timezone] = update.timezone
                it[timezoneChangedAt] = now
            }
            update.units?.let { units -> it[Users.units] = units }
            it[updatedAt] = now
        }
        findUserNow(uid)
    }

    /**
     * Registers (or refreshes) this install for [uid]. A push token moves to this row if another row had it (the
     * token belongs to the phone, and only one account is signed in there). Keeps the [MAX_DEVICES] most recently
     * seen devices per user and removes older ones.
     */
    suspend fun upsertDevice(uid: String, device: DeviceUpsert, now: OffsetDateTime): DeviceDto = inTransaction {
        if (device.pushToken != null) {
            Devices.update({
                (Devices.pushToken eq device.pushToken) and
                    ((Devices.userId neq uid) or (Devices.installIdHash neq device.installIdHash))
            }) { it[pushToken] = null }
        }
        val inserted = Devices.insertIgnore {
            it[id] = newId()
            it[userId] = uid
            it[installIdHash] = device.installIdHash
            it[platform] = device.platform
            it[model] = device.model
            it[osVersion] = device.osVersion
            it[appVersion] = device.appVersion
            it[pushToken] = device.pushToken
            it[pushEnabled] = device.pushEnabled ?: false
            it[lastSeenAt] = now
            it[createdAt] = now
        }.insertedCount
        val thisDevice = (Devices.userId eq uid) and (Devices.installIdHash eq device.installIdHash)
        if (inserted == 1) {
            removeOldDevices(uid)
        } else {
            Devices.update({ thisDevice }) {
                it[platform] = device.platform
                it[model] = device.model
                it[osVersion] = device.osVersion
                it[appVersion] = device.appVersion
                device.pushToken?.let { token -> it[pushToken] = token }
                device.pushEnabled?.let { enabled -> it[pushEnabled] = enabled }
                it[lastSeenAt] = now
            }
        }
        Devices.selectAll().where { thisDevice }.single().toDevice()
    }

    private fun removeOldDevices(uid: String) {
        val stale = Devices.selectAll().where { Devices.userId eq uid }
            .orderBy(Devices.lastSeenAt to SortOrder.DESC, Devices.id to SortOrder.DESC)
            .drop(MAX_DEVICES)
            .map { it[Devices.id] }
        if (stale.isNotEmpty()) Devices.deleteWhere { (Devices.userId eq uid) and (Devices.id inList stale) }
    }

    /** True if [deviceId] was one of [uid]'s devices (and is now gone). */
    suspend fun deleteDevice(uid: String, deviceId: UUID): Boolean = inTransaction {
        Devices.deleteWhere { (Devices.id eq deviceId) and (Devices.userId eq uid) } == 1
    }

    /** The newest row per kind (the current state), newest first. */
    suspend fun latestConsents(uid: String): List<ConsentDto> = inTransaction { latestConsentsNow(uid) }

    private fun latestConsentsNow(uid: String): List<ConsentDto> = Consents.selectAll()
        .where { Consents.userId eq uid }
        .orderBy(Consents.createdAt to SortOrder.DESC, Consents.id to SortOrder.DESC)
        .map { it.toConsent() }
        .distinctBy { it.kind }

    /**
     * Appends one row per choice (history is never updated, GDPR) and returns the new current state. A health_ai
     * withdrawal also wipes the health data in the same transaction, under the profile lock. A grant of an older
     * policy version is recorded too (the phone's queue must not jam on a 400); it just isn't current.
     * A health_ai grant needs "I'm 16 or older" at [PolicyVersions.AGE], in this request or as the latest stored
     * age_confirmed row, read in this transaction (the apps send both together); otherwise nothing is recorded.
     */
    suspend fun recordConsents(
        uid: String,
        choices: List<ConsentChoice>,
        source: String,
        now: OffsetDateTime,
    ): ConsentsOutcome = inTransaction {
        val withdrawsHealth = choices.any { it.kind == ConsentKinds.HEALTH_AI && !it.granted }
        val grantsHealth = choices.any { it.kind == ConsentKinds.HEALTH_AI && it.granted }
        if (withdrawsHealth) HealthDataLock.lock(this, uid, now)
        if (grantsHealth && !ageConfirmed(uid, choices)) return@inTransaction ConsentsOutcome.AgeNotConfirmed
        choices.forEach { choice ->
            Consents.insert {
                it[id] = newId()
                it[userId] = uid
                it[kind] = choice.kind
                it[granted] = choice.granted
                it[policyVersion] = choice.policyVersion
                it[consentSource] = source
                it[createdAt] = now
            }
        }
        if (withdrawsHealth) wipeHealthData(uid, now)
        ConsentsOutcome.Recorded(latestConsentsNow(uid))
    }

    /** "I'm 16 or older" at today's rule: this request's age choice if it has one, else the latest stored row. */
    private fun ageConfirmed(uid: String, choices: List<ConsentChoice>): Boolean {
        val latest =
            choices.firstOrNull { it.kind == ConsentKinds.AGE_CONFIRMED }?.let { it.granted to it.policyVersion }
                ?: Consents.selectAll()
                    .where { (Consents.userId eq uid) and (Consents.kind eq ConsentKinds.AGE_CONFIRMED) }
                    .orderBy(Consents.createdAt to SortOrder.DESC, Consents.id to SortOrder.DESC)
                    .limit(1)
                    .singleOrNull()
                    ?.let { it[Consents.granted] to it[Consents.policyVersion] }
        return latest == (true to PolicyVersions.AGE)
    }

    private suspend fun <T> inTransaction(block: JdbcTransaction.() -> T): T = withContext(Dispatchers.IO) {
        transaction(db) { block() }
    }

    companion object {
        /** Devices kept per user; registering one more removes the least recently seen. */
        const val MAX_DEVICES = 20
        private const val UNIQUE_VIOLATION = "23505"

        // UUIDv7: time-ordered, so new rows land at the end of the index (DB design: ids are generated in Kotlin).
        @OptIn(ExperimentalUuidApi::class)
        private fun newId(): UUID = Uuid.generateV7().toJavaUuid()
    }
}

/** One validated consent choice (kind, granted, policy version). */
data class ConsentChoice(val kind: String, val granted: Boolean, val policyVersion: String)

internal fun OffsetDateTime.toKotlinInstant(): Instant = Instant.fromEpochSeconds(toEpochSecond(), nano)

private fun ResultRow.toUser() = UserRecord(
    id = this[Users.id],
    email = this[Users.email],
    authProvider = this[Users.authProvider],
    displayName = this[Users.displayName],
    country = this[Users.country],
    timezone = this[Users.timezone],
    units = this[Users.units],
    status = this[Users.status],
    createdAt = this[Users.createdAt],
)

/** The onboarding answers [request] sets (absent = unchanged). */
private fun UpdateBuilder<*>.writeAnswers(request: UpdateProfileRequest) {
    request.goal?.let { this[UserProfiles.goal] = it }
    request.experience?.let { this[UserProfiles.experience] = it }
    request.daysPerWeek?.let { this[UserProfiles.daysPerWeek] = it.toShort() }
    request.sessionMinutes?.let { this[UserProfiles.sessionMinutes] = it.toShort() }
    request.locationType?.let { this[UserProfiles.locationType] = it }
    // [] clears the weekdays: stored as NULL ("not chosen"), never as an empty array.
    request.trainingDays?.let { days -> this[UserProfiles.trainingDays] = days.ifEmpty { null }?.map(Int::toShort) }
}

/** The body stats [request] sets (health data: only after the consent check). */
private fun UpdateBuilder<*>.writeBodyStats(request: UpdateProfileRequest) {
    request.heightCm?.let { this[UserProfiles.heightCm] = BigDecimal.valueOf(it) }
    request.weightKg?.let { this[UserProfiles.weightKg] = BigDecimal.valueOf(it) }
    request.birthYear?.let { this[UserProfiles.birthYear] = it.toShort() }
    request.sex?.let { this[UserProfiles.sex] = it }
}

/** The profile row; the health fields (body stats) only when [withHealth] (a current health_ai consent). */
private fun ResultRow.toProfile(withHealth: Boolean) = ProfileDto(
    goal = this[UserProfiles.goal],
    experience = this[UserProfiles.experience],
    daysPerWeek = this[UserProfiles.daysPerWeek]?.toInt(),
    sessionMinutes = this[UserProfiles.sessionMinutes]?.toInt(),
    locationType = this[UserProfiles.locationType],
    trainingDays = this[UserProfiles.trainingDays]?.map(Short::toInt),
    heightCm = if (withHealth) this[UserProfiles.heightCm]?.toDouble() else null,
    weightKg = if (withHealth) this[UserProfiles.weightKg]?.toDouble() else null,
    birthYear = if (withHealth) this[UserProfiles.birthYear]?.toInt() else null,
    sex = if (withHealth) this[UserProfiles.sex] else null,
    onboardingCompletedAt = this[UserProfiles.onboardingCompletedAt]?.toKotlinInstant(),
)

private fun ResultRow.toDevice() = DeviceDto(
    id = this[Devices.id].toString(),
    platform = this[Devices.platform],
    pushEnabled = this[Devices.pushEnabled],
    lastSeenAt = this[Devices.lastSeenAt].toKotlinInstant(),
    model = this[Devices.model],
    osVersion = this[Devices.osVersion],
    appVersion = this[Devices.appVersion],
)

private fun ResultRow.toConsent() = ConsentDto(
    kind = this[Consents.kind],
    granted = this[Consents.granted],
    policyVersion = this[Consents.policyVersion],
    createdAt = this[Consents.createdAt].toKotlinInstant(),
)
