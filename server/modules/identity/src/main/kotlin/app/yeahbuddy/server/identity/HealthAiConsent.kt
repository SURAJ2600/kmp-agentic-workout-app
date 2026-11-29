// GDPR rule (CLAUDE.md > Privacy & consent): health data (injuries, conditions, body stats, health memories) is
// stored, shown or sent to AI only with a CURRENT `health_ai` consent, checked HERE on the server, not just in the app.
// "Current" = the user's newest health_ai row (consents are append-only, so a later withdrawal wins) is a grant of
// today's text, HealthAiPolicy.VERSION. A grant of an older text is kept as history but doesn't count: the data
// stays stored, unused and hidden, until the user agrees to the new text (the owner, 2026-11-24).
// Only an `active` account counts (M17 C2): a `deleting` user's data is hidden from every read at once, so this ONE
// check also stops their chat turns, memory routes and the nightly consolidation (403 `consent_required`).
//
// EVERY reader or writer of health data calls isCurrent first — M09/M10 (AI context, companion) and M11 (memories)
// included. Writers call the transaction form AFTER locking the user's profile row (HealthDataLock.lock),
// in the same transaction as the write, so a withdrawal can't slip in between the check and the write:
//
//   transaction { HealthDataLock.lock(this, uid, now); if (!isCurrent(this, uid)) return 403; write(...) }
package app.yeahbuddy.server.identity

import app.yeahbuddy.model.account.ConsentDto
import app.yeahbuddy.model.account.ConsentKinds
import app.yeahbuddy.model.account.HealthAiPolicy
import app.yeahbuddy.model.account.UserStatus
import app.yeahbuddy.server.core.auth.user
import app.yeahbuddy.server.core.db.readCommitted
import app.yeahbuddy.server.core.http.ApiException
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import org.jetbrains.exposed.v1.core.JoinType
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.JdbcTransaction
import org.jetbrains.exposed.v1.jdbc.select

class HealthAiConsent(private val db: Database) {

    /** True only if [uid]'s latest `health_ai` answer grants the current policy version (own transaction). */
    suspend fun isCurrent(uid: String): Boolean = db.readCommitted { isCurrent(this, uid) }

    /**
     * Throws 403 `consent_required` (OpenAPI response ConsentRequired) unless [uid]'s consent is current. For reads
     * (e.g. an AI route) only: a write checks inside its own transaction, see the file comment.
     */
    suspend fun require(uid: String) {
        if (!isCurrent(uid)) throw consentRequired()
    }

    companion object {
        /**
         * The same check inside [tx] (the caller's transaction); writers lock the profile row before calling it.
         * The join on users makes a non-`active` account (e.g. `deleting`) never current.
         */
        @Suppress("UnusedParameter") // tx proves at compile time that the caller is inside a transaction
        fun isCurrent(tx: JdbcTransaction, uid: String): Boolean {
            val latest = Consents.join(Users, JoinType.INNER, Consents.userId, Users.id)
                .select(Consents.kind, Consents.granted, Consents.policyVersion, Consents.createdAt)
                .where {
                    (Consents.userId eq uid) and (Consents.kind eq ConsentKinds.HEALTH_AI) and
                        (Users.status eq UserStatus.ACTIVE)
                }
                .orderBy(Consents.createdAt to SortOrder.DESC, Consents.id to SortOrder.DESC)
                .limit(1)
                .singleOrNull()
            return isCurrent(
                latest?.let {
                    ConsentDto(
                        kind = it[Consents.kind],
                        granted = it[Consents.granted],
                        policyVersion = it[Consents.policyVersion],
                        createdAt = it[Consents.createdAt].toKotlinInstant(),
                    )
                },
            )
        }

        /** The rule itself: [latest] (the newest health_ai answer, null = never asked) grants today's text. */
        fun isCurrent(latest: ConsentDto?): Boolean =
            latest != null && latest.granted && latest.policyVersion == HealthAiPolicy.VERSION

        fun consentRequired() = ApiException(
            HttpStatusCode.Forbidden,
            "consent_required",
            "Health data needs the current health_ai consent",
        )
    }
}

/** Route guard for reading health data: 403 `consent_required` unless the caller's `health_ai` consent is current. */
suspend fun ApplicationCall.requireHealthAiConsent(consent: HealthAiConsent) = consent.require(user.uid)
