// Contract test: the error body the client parses (ApiErrorEnvelope) must match the OpenAPI `Error` schema, both
// ways. The client keeps `code` as a String on purpose, so a code added to the API later never breaks decoding.
package app.yeahbuddy.network

import app.yeahbuddy.model.api.Error
import app.yeahbuddy.model.api.ErrorCode
import app.yeahbuddy.model.api.ErrorError
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlin.test.Test
import kotlin.test.assertEquals

class ErrorContractTest {

    private val json = Json // strict: unknown keys fail

    @Test
    fun given_contractError_when_decodedByClient_then_codeMessageRequestIdAndDetailsArrive() {
        val contract = Error(
            ErrorError(
                code = ErrorCode.credits_exhausted,
                message = "Daily credits used",
                requestId = "req-1",
                details = mapOf("resetsAt" to JsonPrimitive("2026-11-18T00:00:00Z")),
            ),
        )

        val decoded = json.decodeFromString<ApiErrorEnvelope>(json.encodeToString(contract)).error

        assertEquals("credits_exhausted", decoded.code)
        assertEquals("Daily credits used", decoded.message)
        assertEquals("req-1", decoded.requestId)
        assertEquals(buildJsonObject { put("resetsAt", JsonPrimitive("2026-11-18T00:00:00Z")) }, decoded.details)
    }

    @Test
    fun given_clientErrorBody_when_decodedAsContract_then_matches() {
        val body = ApiErrorEnvelope(ApiErrorBody(code = "not_found", message = "No such workout", requestId = "req-2"))

        val decoded = json.decodeFromString<Error>(json.encodeToString(body)).error

        assertEquals(ErrorCode.not_found, decoded.code)
        assertEquals("No such workout", decoded.message)
        assertEquals("req-2", decoded.requestId)
    }
}
