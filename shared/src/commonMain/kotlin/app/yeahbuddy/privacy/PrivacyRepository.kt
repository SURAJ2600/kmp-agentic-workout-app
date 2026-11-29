// M17: the data-export endpoints for Privacy & data. A new idempotency key per tap: a retried request (a dropped
// connection) gets the same export back, and the server also hands back an export that is still open.
package app.yeahbuddy.privacy

import app.yeahbuddy.core.IdGenerator
import app.yeahbuddy.model.account.DataRequestDto
import app.yeahbuddy.model.account.DataRequestKind
import app.yeahbuddy.network.ApiClient
import app.yeahbuddy.network.ApiResult

class PrivacyRepository(private val api: ApiClient, private val ids: IdGenerator) {
    /** POST /v1/me/export: the new (or still open) export request. */
    suspend fun requestExport(): ApiResult<DataRequestDto> = api.requestExport(ids.newId())

    /**
     * The newest export request, or null when there is none. Older ones are superseded and never shown (a failed one
     * under a newer one isn't a ghost "Export failed").
     */
    suspend fun latestExport(): ApiResult<DataRequestDto?> = when (val result = api.getDataRequests()) {
        is ApiResult.Ok -> ApiResult.Ok(result.value.firstOrNull { it.kind == DataRequestKind.EXPORT })
        is ApiResult.Failure -> result
    }

    suspend fun download(id: String): ApiResult<ExportFile> = api.downloadExport(id)
}
