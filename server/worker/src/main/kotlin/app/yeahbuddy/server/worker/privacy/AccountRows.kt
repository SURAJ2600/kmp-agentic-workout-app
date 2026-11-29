// The ONE database step that removes an account from our database (hard delete, and from M17 S3c the guest purge),
// inside the caller's transaction, logged in as app_privacy. Every statement binds the user's id:
//   1. SET LOCAL app.privacy_job = 'on'        (this transaction only: the ai_calls trigger allows the user_id change)
//   2. the API's per-user advisory locks       (a sync push or a chat claim of this user finishes first, or waits)
//   3. DELETE the identity.users row, only if [condition] still holds -> ON DELETE CASCADE removes every user table
//   4. anonymise the rows we keep (Anonymiser), delete the rows with no foreign key (DELETED_BY_UID)
//   5. one admin.audit_log row (admin_id NULL = the system) naming the anonymous id, never the uid
// If the users row is gone or [condition] no longer holds, nothing else happens (false).
package app.yeahbuddy.server.worker.privacy

import java.sql.Connection

/** A SQL condition on identity.users (no alias), with its bound [args]. */
class UserCondition(val sql: String, val args: List<Any?> = emptyList())

class AccountRows(private val anonymiser: Anonymiser) {

    /** True = [uid]'s account was removed, with one audit row of [action]. */
    fun erase(connection: Connection, uid: String, condition: UserCondition, action: String): Boolean {
        connection.update("SET LOCAL app.privacy_job = 'on'")
        LOCKS.forEach { connection.lockUser(it, uid) }
        val deleted = connection.update(
            "DELETE FROM identity.users WHERE id = ? AND (${condition.sql})",
            listOf(uid) + condition.args,
        )
        if (deleted == 0) return false
        val anonId = anonymiser.anonId(uid)
        anonymiser.anonymise(connection, uid, anonId)
        connection.update("DELETE FROM ops.idempotency_keys WHERE user_id = ?", uid)
        connection.update(
            "INSERT INTO admin.audit_log (admin_id, action, entity_type, entity_id) VALUES (NULL, ?, 'user', ?)",
            action,
            anonId,
        )
        return true
    }

    companion object {
        /** Tables without a foreign key to identity.users whose rows [erase] deletes by user_id. */
        val DELETED_BY_UID = setOf("ops.idempotency_keys")

        /** admin.audit_log actions. */
        const val USER_DELETED = "user.deleted"
        const val USER_PURGED = "user.purged" // an inactive guest (GuestPurgeJob)

        // pg_advisory_xact_lock namespaces the API uses per user: SyncRepository (push) and MessageClaim (chat).
        private const val SYNC_PUSH_LOCK = 1
        private const val CHAT_CLAIM_LOCK = 10_010
        private val LOCKS = listOf(SYNC_PUSH_LOCK, CHAT_CLAIM_LOCK)
    }
}
