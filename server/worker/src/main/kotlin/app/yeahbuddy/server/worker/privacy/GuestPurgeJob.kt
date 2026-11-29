// Inactive guests (plan M17 §3c, M06): an anonymous account with no sign-in for [inactiveDays] days is removed from
// OUR database, everything with it (training, applied_changes, chat, memory: AccountRows, as app_privacy, audit
// `user.purged`). The Firebase anonymous user is KEPT: a guest who comes back gets `created: true` from POST /v1/me and
// the phone uploads everything again (S5), instead of landing on "start over".
// Two steps per run: pick the candidates, then one conditional DELETE each that checks the same rule again, so a guest
// who became active in between (POST /v1/me bumps last_active_at) is skipped: 0 rows, nothing else touched.
package app.yeahbuddy.server.worker.privacy

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.exposed.v1.jdbc.Database
import org.slf4j.LoggerFactory
import java.time.Clock
import java.time.OffsetDateTime

class GuestPurgeJob(
    private val db: Database,
    private val accounts: AccountRows,
    private val clock: Clock,
    private val inactiveDays: Long,
    private val batch: Int,
) {
    private val log = LoggerFactory.getLogger(GuestPurgeJob::class.java)

    /** Purges up to [batch] inactive guests; [JobRunResponse.failed] counts purges that hit an error. */
    suspend fun run(): JobRunResponse = withContext(Dispatchers.IO) {
        val cutoff = cutoff()
        var purged = 0
        var failed = 0
        candidates(cutoff).forEach { uid ->
            try {
                if (purge(uid, cutoff)) purged++
            } catch (e: CancellationException) {
                throw e
            } catch (
                @Suppress("TooGenericExceptionCaught") e: Exception, // one guest's failure must not stop the others
            ) {
                failed++
                log.error("privacy_guest_purge user={} outcome=failed error={}", uid, e::class.simpleName)
            }
        }
        JobRunResponse(purged, failed)
    }

    /** Guests inactive since before [cutoff], least recently active first. */
    internal fun candidates(cutoff: OffsetDateTime = cutoff()): List<String> = db.once {
        jdbc.query(
            "SELECT id FROM identity.users WHERE $INACTIVE_GUEST " +
                "ORDER BY coalesce(last_active_at, created_at), id LIMIT ?",
            cutoff,
            batch,
        ) { it.getString("id") }
    }

    /** Removes [uid] if it is STILL an inactive guest (re-checked in the DELETE itself). */
    internal fun purge(uid: String, cutoff: OffsetDateTime = cutoff()): Boolean = db.once {
        accounts.erase(jdbc, uid, UserCondition(INACTIVE_GUEST, listOf(cutoff)), AccountRows.USER_PURGED)
    }.also { if (it) log.info("privacy_guest_purge user={} outcome=purged", uid) }

    private fun cutoff(): OffsetDateTime = OffsetDateTime.now(clock).minusDays(inactiveDays)

    private companion object {
        /** On identity.users (V016's ix_users_guest_activity); `?` = the cutoff. */
        const val INACTIVE_GUEST =
            "auth_provider = 'anonymous' AND status = 'active' AND coalesce(last_active_at, created_at) < ?"
    }
}
