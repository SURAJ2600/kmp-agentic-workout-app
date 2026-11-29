// The nightly clean-up that needs no model (M11-interfaces §4 "Sweep"):
//   expire  active memories whose expires_at has passed ("sore today") -> archived, history "expired" by system
//           (an injury WITH an end date expires too: Q7 allows that, and only that)
//   purge   archived memories older than UNDO_DAYS -> hard-deleted with their history (the Undo window is over)
// Removing data needs no consent (like a delete), but each user's rows change under their profile lock.
package app.yeahbuddy.server.memory.consolidation

import app.yeahbuddy.model.memory.MemoryLimits
import app.yeahbuddy.server.core.db.readCommitted
import app.yeahbuddy.server.memory.Actor
import app.yeahbuddy.server.memory.Memories
import app.yeahbuddy.server.memory.MemoryAction
import app.yeahbuddy.server.memory.MemoryStore
import app.yeahbuddy.server.memory.toRecord
import org.jetbrains.exposed.v1.core.Op
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.less
import org.jetbrains.exposed.v1.core.lessEq
import org.jetbrains.exposed.v1.core.or
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.select
import org.jetbrains.exposed.v1.jdbc.selectAll
import java.time.Clock
import java.time.OffsetDateTime

class Sweep(private val db: Database, private val store: MemoryStore, private val clock: Clock) {

    data class Result(val expired: Int, val purged: Int)

    /** Expires and purges for up to [maxUsers] users (the rest wait for the next night). */
    suspend fun run(maxUsers: Int): Result {
        val users = db.readCommitted {
            Memories.select(Memories.userId).withDistinct()
                .where(due(OffsetDateTime.now(clock)))
                .limit(maxUsers)
                .map { it[Memories.userId] }
        }
        return users.map { uid -> store.locked(uid) { now -> sweepUser(uid, now) } }
            .fold(Result(0, 0)) { a, b -> Result(a.expired + b.expired, a.purged + b.purged) }
    }

    private fun sweepUser(uid: String, now: OffsetDateTime): Result {
        val expired = Memories.selectAll()
            .where { (Memories.userId eq uid) and expiredBy(now) }
            .map { it.toRecord() }
        expired.forEach { archive(uid, it, MemoryAction.EXPIRED, Actor.SYSTEM, now) }
        val purged = Memories.deleteWhere { (Memories.userId eq uid) and purgeableBy(now) }
        return Result(expired.size, purged)
    }

    private fun due(now: OffsetDateTime): Op<Boolean> = expiredBy(now) or purgeableBy(now)

    private fun expiredBy(now: OffsetDateTime): Op<Boolean> =
        (Memories.status eq Memories.STATUS_ACTIVE) and (Memories.expiresAt lessEq now)

    private fun purgeableBy(now: OffsetDateTime): Op<Boolean> = (Memories.status eq Memories.STATUS_ARCHIVED) and
        (Memories.archivedAt less now.minusDays(MemoryLimits.UNDO_DAYS.toLong()))
}
