// The /v1/sync rules, between the routes (HTTP) and SyncRepository (SQL). The uid always comes from the verified
// token (VerifiedUser), never from a body. Account status applies like /v1/me: no users row -> 404 (call POST /v1/me
// first), `deleting` -> 401, `blocked` -> 403. Logs carry counts, codes and entity names only, never record contents
// (workout notes are personal data).
package app.yeahbuddy.server.training

import app.yeahbuddy.model.account.UserStatus
import app.yeahbuddy.model.sync.PullResult
import app.yeahbuddy.model.sync.PushRequest
import app.yeahbuddy.model.sync.PushResult
import app.yeahbuddy.server.core.auth.VerifiedUser
import app.yeahbuddy.server.core.http.ApiException
import org.slf4j.LoggerFactory

class SyncService(private val repository: SyncRepository) {

    /** POST /v1/sync/push. Whole-request problems throw (400 / 413); per-change problems land in `rejected`. */
    suspend fun push(caller: VerifiedUser, request: PushRequest): PushResult {
        SyncValidation.request(request)
        requireActive(caller.uid)
        val prepared = request.changes.map { change ->
            try {
                PreparedChange(change.changeId, change.entity, SyncValidation.record(change), rejection = null)
            } catch (rejection: ChangeRejected) {
                PreparedChange(change.changeId, change.entity, record = null, rejection = rejection)
            }
        }
        val result = repository.push(caller.uid, prepared)
        log.info(
            "sync_push uid={} changes={} applied={} skipped={} rejected={} entities={}",
            caller.uid,
            request.changes.size,
            result.applied.size,
            result.skipped.size,
            result.rejected.groupingBy { it.code }.eachCount(),
            request.changes.groupingBy { it.entity.wireName }.eachCount(),
        )
        return result
    }

    /** GET /v1/sync/pull; [since] and [limit] are the raw query parameters. */
    suspend fun pull(caller: VerifiedUser, since: String?, limit: String?): PullResult {
        val from = SyncValidation.since(since)
        val perTable = SyncValidation.limit(limit)
        requireActive(caller.uid)
        val result = repository.pull(caller.uid, from, perTable)
        log.info(
            "sync_pull uid={} since={} cursor={} hasMore={} fullResync={} rows={}",
            caller.uid,
            from,
            result.cursor,
            result.hasMore,
            result.fullResyncRequired,
            result.workouts.size + result.workoutExercises.size + result.sets.size + result.personalRecords.size +
                result.userExerciseSettings.size,
        )
        return result
    }

    private suspend fun requireActive(uid: String): Unit = throw when (repository.userStatus(uid)) {
        UserStatus.ACTIVE -> return
        null -> ApiException.notFound("No account yet; call POST /v1/me first")
        UserStatus.DELETING -> ApiException.unauthenticated("This account is being deleted")
        else -> ApiException.forbidden("This account is blocked")
    }

    companion object {
        private val log = LoggerFactory.getLogger(SyncService::class.java)
    }
}
