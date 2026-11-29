// What the /v1/memories routes do (docs/plans/M11-interfaces.md §1), as calls on MemoryStore (which checks the consent)
// turned into DTOs or the standard error. Ids that don't parse are treated like ids that don't exist, so a probe can't
// tell "malformed" from "someone else's". Never logs or echoes memory text.
package app.yeahbuddy.server.memory

import app.yeahbuddy.model.memory.MemoryDto
import app.yeahbuddy.model.memory.MemoryLimits
import app.yeahbuddy.model.memory.MemoryListResponse
import app.yeahbuddy.model.memory.MemoryPatchRequest
import app.yeahbuddy.model.memory.MemoryUndoRequest
import app.yeahbuddy.model.memory.MemoryUndoResponse
import app.yeahbuddy.server.core.http.ApiException
import app.yeahbuddy.server.identity.HealthAiConsent
import io.ktor.http.HttpStatusCode
import java.util.UUID

class MemoryService(private val store: MemoryStore) {

    /** Active memories, newest first. 403 consent_required without a current health_ai consent. */
    suspend fun list(uid: String): MemoryListResponse = when (val read = store.active(uid)) {
        is MemoryRead.Ok -> MemoryListResponse(read.memories.map { it.toDto() }, read.memories.size)
        MemoryRead.ConsentRequired -> throw HealthAiConsent.consentRequired()
    }

    /** The user's own edit (re-computes entities, marks it user-edited). 409 on a stale revision. */
    suspend fun edit(uid: String, id: String, request: MemoryPatchRequest): MemoryDto {
        if ((request.text?.length ?: 0) > MemoryLimits.TEXT_MAX) throw invalid("text")
        val change = MemoryChange(text = request.text, category = request.category)
        return when (val outcome = store.update(uid, memoryId(id), change, Actor.USER, request.revision)) {
            is UpdateOutcome.Updated -> outcome.memory.toDto()
            is UpdateOutcome.Unchanged -> outcome.memory.toDto()
            else -> throw failure(outcome)
        }
    }

    /** Deletes [id] if it is the user's (no consent needed). Unknown or someone else's id: nothing, same answer. */
    suspend fun delete(uid: String, id: String) {
        parse(id)?.let { store.delete(uid, it) }
    }

    suspend fun deleteAll(uid: String) = store.deleteAll(uid)

    /** Undo of a chat card's change ([MemoryUndoRequest.eventId]). 409 undo_stale when it isn't the latest change. */
    suspend fun undo(uid: String, id: String, request: MemoryUndoRequest): MemoryUndoResponse {
        val eventId = parse(request.eventId) ?: throw invalid("eventId")
        return when (val outcome = store.undo(uid, memoryId(id), eventId)) {
            is UndoOutcome.Undone -> MemoryUndoResponse(undone = true, memory = outcome.memory?.toDto())
            else -> throw failure(outcome)
        }
    }

    private fun failure(outcome: UpdateOutcome): ApiException = when (outcome) {
        is UpdateOutcome.Conflict -> ApiException.conflict("This memory changed since you opened it")
        UpdateOutcome.ConsentRequired -> HealthAiConsent.consentRequired()
        is UpdateOutcome.Invalid -> invalid(outcome.field)
        else -> notFound()
    }

    private fun failure(outcome: UndoOutcome): ApiException = when (outcome) {
        UndoOutcome.Stale -> ApiException(HttpStatusCode.Conflict, "undo_stale", "This memory changed since")
        UndoOutcome.ConsentRequired -> HealthAiConsent.consentRequired()
        else -> notFound()
    }

    private fun memoryId(id: String): UUID = parse(id) ?: throw notFound()

    private fun parse(id: String): UUID? = runCatching { UUID.fromString(id) }.getOrNull()

    private fun notFound() = ApiException.notFound("No such memory")

    private fun invalid(field: String) = ApiException.badRequest("$field is not allowed")
}
