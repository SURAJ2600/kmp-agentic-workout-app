// PATCH /v1/me/profile over Ktor's MockEngine: the request (method, path, token, only the set fields) and how the
// answers the profile upload branches on (200, 403 consent_required, 400 validation_failed, offline) are mapped.
package app.yeahbuddy.network

import app.yeahbuddy.auth.TokenProvider
import app.yeahbuddy.model.account.InjuryDto
import app.yeahbuddy.model.account.ProfileDto
import app.yeahbuddy.model.account.UpdateProfileRequest
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlinx.io.IOException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class ApiClientProfileTest {

    private val jsonHeaders = headersOf(HttpHeaders.ContentType, "application/json")
    private val tokens = object : TokenProvider {
        override suspend fun idToken(forceRefresh: Boolean) = "token-1"
    }

    private fun client(engine: MockEngine) = ApiClient(engine, baseUrl = { "http://localhost:8080/" }, tokens = tokens)

    private fun error(code: String) = """{"error":{"code":"$code","message":"m","requestId":"req-9"}}"""

    @Test
    fun given_somePatchFields_when_updateProfile_then_patchesV1MeProfile_withOnlyTheSetFields() = runTest {
        var method: HttpMethod? = null
        var path = ""
        var auth: String? = null
        var body: JsonObject? = null
        val engine = MockEngine { request ->
            method = request.method
            path = request.url.encodedPath
            auth = request.headers[HttpHeaders.Authorization]
            body = Json.parseToJsonElement(request.body.toByteArray().decodeToString()).jsonObject
            respond("""{"goal":"build_muscle","daysPerWeek":4,"trainingDays":[1,3,5,6]}""", headers = jsonHeaders)
        }

        val result = client(engine).updateProfile(
            UpdateProfileRequest(
                goal = "build_muscle",
                daysPerWeek = 4,
                trainingDays = listOf(1, 3, 5, 6),
                injuries = listOf(InjuryDto("knee", "left")),
            ),
        )

        assertEquals(HttpMethod.Patch, method)
        assertEquals("/v1/me/profile", path)
        assertEquals("Bearer token-1", auth)
        // Absent means "unchanged" on the server, so unset fields must not be sent as null.
        assertEquals(setOf("goal", "daysPerWeek", "trainingDays", "injuries"), body?.keys)
        assertEquals(
            ProfileDto(goal = "build_muscle", daysPerWeek = 4, trainingDays = listOf(1, 3, 5, 6)),
            assertIs<ApiResult.Ok<ProfileDto>>(result).value,
        )
    }

    @Test
    fun given_403ConsentRequired_when_updateProfile_then_apiErrorWithThatCode() = runTest {
        val engine = MockEngine { respond(error("consent_required"), HttpStatusCode.Forbidden, jsonHeaders) }

        val result = client(engine).updateProfile(UpdateProfileRequest(weightKg = 78.0))

        val failure = assertIs<AppError.Api>(assertIs<ApiResult.Failure>(result).error)
        assertEquals(AppError.Api.CONSENT_REQUIRED, failure.code)
        assertEquals(403, failure.httpStatus)
    }

    @Test
    fun given_400ValidationFailed_when_updateProfile_then_apiErrorWithRequestId() = runTest {
        val engine = MockEngine { respond(error("validation_failed"), HttpStatusCode.BadRequest, jsonHeaders) }

        val result = client(engine).updateProfile(UpdateProfileRequest(daysPerWeek = 9))

        val failure = assertIs<AppError.Api>(assertIs<ApiResult.Failure>(result).error)
        assertEquals(AppError.Api.VALIDATION_FAILED, failure.code)
        assertEquals("req-9", failure.requestId)
    }

    @Test
    fun given_noNetwork_when_updateProfile_then_offline() = runTest {
        val engine = MockEngine { throw IOException("no route") }

        val result = client(engine).updateProfile(UpdateProfileRequest(goal = "lose_fat"))

        assertEquals(AppError.Offline, assertIs<ApiResult.Failure>(result).error)
    }
}
