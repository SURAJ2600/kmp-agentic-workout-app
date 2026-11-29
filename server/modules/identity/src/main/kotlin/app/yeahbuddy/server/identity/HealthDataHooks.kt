// Where identity hands health data to the memory module (M11). Identity owns the consent and the profile lock; the
// memory module owns memory.* (its MemoryStore is the only code that touches those tables). The memory module depends
// on identity, not the other way round, so identity calls this interface and server/api plugs the memory
// implementation in (like an Android interface in a core module with the implementation bound in the app module).
//
// Both hooks run INSIDE identity's transaction, after HealthDataLock.lock, so a withdrawal and a health write are one
// locked unit (HealthAiConsent's file comment).
package app.yeahbuddy.server.identity

import app.yeahbuddy.model.account.InjuryDto
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.JdbcTransaction
import org.jetbrains.exposed.v1.jdbc.insertIgnore
import org.jetbrains.exposed.v1.jdbc.selectAll
import java.time.OffsetDateTime

/** The memory module's side (server/api plugs it in). Both run in identity's transaction, after HealthDataLock.lock. */
interface HealthDataHooks {
    /** health_ai withdrawn: delete everything the coach remembers about [uid] (Q1). */
    fun erase(tx: JdbcTransaction, uid: String, now: OffsetDateTime)

    /** PATCH /v1/me/profile `injuries`: replace [uid]'s active onboarding injury memories with [injuries]. */
    fun replaceOnboardingInjuries(tx: JdbcTransaction, uid: String, injuries: List<InjuryDto>, now: OffsetDateTime)
}

/**
 * The per-user lock every health write and every health_ai withdrawal takes first: [uid]'s profile row FOR UPDATE
 * (created if missing) until the transaction ends. Lock order: this row, then memory.* rows.
 */
object HealthDataLock {
    @Suppress("UnusedParameter") // tx proves at compile time that the caller is inside a transaction
    fun lock(tx: JdbcTransaction, uid: String, now: OffsetDateTime): ResultRow {
        ensureProfile(uid, now)
        return UserProfiles.selectAll().where { UserProfiles.userId eq uid }.forUpdate().single()
    }
}

/** Creates [uid]'s empty profile row if it is missing (inside the caller's transaction). */
internal fun ensureProfile(uid: String, now: OffsetDateTime) {
    UserProfiles.insertIgnore {
        it[userId] = uid
        it[updatedAt] = now
    }
}
