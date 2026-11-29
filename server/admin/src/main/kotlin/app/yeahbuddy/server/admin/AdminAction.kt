// Every admin write goes through `adminAction { }`: the change and its audit_log row are ONE transaction, so there is
// never a change without its history (if the audit insert fails, the change is rolled back too) and never history of
// a change that didn't happen. Reads use `read { }`. JDBC blocks, so both hop onto the IO thread pool.
package app.yeahbuddy.server.admin

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.JdbcTransaction
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import java.time.Clock
import java.time.OffsetDateTime
import java.time.temporal.ChronoUnit
import java.util.UUID

/** Who did it: the signed-in admin (null when nobody is known yet, e.g. a failed sign-in) and from which IP. */
data class Actor(val adminId: UUID?, val ip: String?)

/** What the audit row will say; the action's block fills in the details it learns while running. */
class AuditEntry internal constructor(var action: String, var entityId: String?) {
    var before: JsonObject? = null
    var after: JsonObject? = null
    var reason: String? = null
}

class AdminDb(val exposed: Database, val clock: Clock = Clock.systemUTC()) {

    fun now(): OffsetDateTime = OffsetDateTime.now(clock)

    /**
     * The new `updated_at` for a row last changed at [previous]: now, but always strictly later, so the editors'
     * "did someone save meanwhile?" check (updated_at must match) can't miss a save in the same microsecond or after
     * the clock stepped back.
     */
    fun nextStamp(previous: OffsetDateTime): OffsetDateTime {
        val now = now()
        val minimum = previous.plus(1, ChronoUnit.MICROS)
        return if (now.isAfter(previous)) now else minimum
    }

    suspend fun <T> read(block: JdbcTransaction.() -> T): T = withContext(Dispatchers.IO) {
        transaction(exposed) { block() }
    }

    /**
     * Runs [block] and writes one audit row ([action] on [entityType]/[entityId]) in the same transaction.
     * An exception from [block] (or from the audit insert) rolls back both.
     */
    suspend fun <T> adminAction(
        actor: Actor,
        action: String,
        entityType: String,
        entityId: String? = null,
        block: JdbcTransaction.(AuditEntry) -> T,
    ): T = withContext(Dispatchers.IO) {
        transaction(exposed) {
            val entry = AuditEntry(action, entityId)
            val result = block(entry)
            writeAudit(actor, entityType, entry)
            result
        }
    }

    private fun writeAudit(actor: Actor, entityType: String, entry: AuditEntry) {
        AuditLog.insert {
            it[adminId] = actor.adminId
            it[action] = entry.action
            it[AuditLog.entityType] = entityType
            it[entityId] = entry.entityId
            it[before] = entry.before
            it[after] = entry.after
            it[reason] = entry.reason
            it[ip] = actor.ip
            it[createdAt] = now()
        }
    }
}
