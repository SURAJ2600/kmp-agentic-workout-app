// Contract test: every error the server sends must decode as the OpenAPI `Error` schema (generated model from
// :shared), so the server can't invent a field or an error code the contract (and the apps) don't know.
package app.yeahbuddy.server

import app.yeahbuddy.model.api.Error
import app.yeahbuddy.model.api.ErrorCode
import app.yeahbuddy.server.core.http.ErrorResponse
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals

class ErrorContractTest {

    @Test
    fun given_serverErrorResponse_when_decodedAsContract_then_codeIsKnownAndFieldsMatch() {
        val sent = ErrorResponse(ErrorResponse.Body(code = "payload_too_large", message = "Too big", requestId = "r1"))

        val decoded = Json.decodeFromString<Error>(Json.encodeToString(sent)).error

        assertEquals(ErrorCode.payload_too_large, decoded.code)
        assertEquals("Too big", decoded.message)
        assertEquals("r1", decoded.requestId)
    }
}
