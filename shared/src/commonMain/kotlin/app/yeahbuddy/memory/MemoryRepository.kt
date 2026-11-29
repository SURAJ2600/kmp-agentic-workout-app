// The memory viewer's and the chat chips' trip to the server (M11, docs/plans/M11-interfaces.md §1). No phone
// cache: memory is shown only while online (no 4.sqm), so this is a thin pass-through, like a Repository over Retrofit.
package app.yeahbuddy.memory

import app.yeahbuddy.model.memory.MemoryDto
import app.yeahbuddy.model.memory.MemoryListResponse
import app.yeahbuddy.model.memory.MemoryPatchRequest
import app.yeahbuddy.model.memory.MemoryUndoRequest
import app.yeahbuddy.model.memory.MemoryUndoResponse
import app.yeahbuddy.network.ApiClient
import app.yeahbuddy.network.ApiResult
import app.yeahbuddy.network.AppError
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext

/** Error codes the memory screens act on. */
object MemoryErrorCode {
    const val NOT_FOUND = "not_found"
    const val CONFLICT = "conflict"
    const val UNDO_STALE = "undo_stale"
}

class MemoryRepository(private val api: ApiClient) {
    suspend fun list(): ApiResult<MemoryListResponse> = api.getMemories()

    suspend fun edit(id: String, r: MemoryPatchRequest): ApiResult<MemoryDto> = api.patchMemory(id, r)

    suspend fun delete(id: String): ApiResult<Unit> = api.deleteMemory(id)

    suspend fun clearAll(): ApiResult<Unit> = api.deleteAllMemories()

    /** [id] is the memory, [eventId] the chip's card id. */
    suspend fun undo(id: String, eventId: String): ApiResult<MemoryUndoResponse> =
        api.undoMemory(id, MemoryUndoRequest(eventId))
}

/**
 * Starts [call] in this (app-wide) scope at once and not cancellable (the M07 lesson): a screen closed right after the
 * tap can't lose the write. The screen awaits the answer in its own scope, so a closed one just never hears it.
 */
internal fun <T> CoroutineScope.writeNow(call: suspend () -> T): Deferred<T> =
    async(start = CoroutineStart.UNDISPATCHED) { withContext(NonCancellable) { call() } }
