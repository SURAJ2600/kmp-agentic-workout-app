// Errors Ktor sends by itself (wrong method, wrong content type, CORS refusal, ...) have no body by default.
// installPlugins() must turn each into the standard {"error":{code,message,requestId}} shape, and must never
// overwrite an error body a route already sent.
package app.yeahbuddy.server.core.http

import app.yeahbuddy.server.core.HttpConfig
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.options
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.config.MapApplicationConfig
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals

class FrameworkErrorsTest {

    private val allowedOrigin = "http://localhost:4173"

    private fun app(block: suspend ApplicationTestBuilder.() -> Unit) = testApplication {
        environment { config = MapApplicationConfig() }
        application {
            installPlugins(HttpConfig(corsAllowedOrigins = listOf(allowedOrigin)))
            routing {
                get("/hello") { call.respondText("hi") }
                post("/echo-json") { call.respond(call.receive<JsonObject>()) }
                get("/object") { call.respond(JsonObject(emptyMap())) }
                get("/teapot") { call.respond(HttpStatusCode.Conflict) }
                get("/own-404") { call.respondError(HttpStatusCode.NotFound, "not_found", "Workout not found") }
                get("/thrown") { throw ApiException.forbidden("Account is blocked") }
            }
        }
        block()
    }

    /** The parsed `error` object; fails if the body is not the standard error shape. */
    private suspend fun HttpResponse.error(): Map<String, String> {
        val text = bodyAsText()
        val error = Json.parseToJsonElement(text).jsonObject["error"]?.jsonObject
            ?: throw AssertionError("not the error shape: '$text'")
        return error.mapValues { it.value.jsonPrimitive.content }
    }

    @Test
    fun wrongMethod_returns405_withErrorShapeAndRequestId() = app {
        val response = client.post("/hello") { header(HttpHeaders.XRequestId, "req-405") }

        assertEquals(HttpStatusCode.MethodNotAllowed, response.status)
        val error = response.error()
        assertEquals("validation_failed", error["code"])
        assertEquals("req-405", error["requestId"])
        assertEquals("req-405", response.headers[HttpHeaders.XRequestId])
    }

    @Test
    fun wrongContentType_returns415_withErrorShape() = app {
        val response = client.post("/echo-json") {
            header(HttpHeaders.XRequestId, "req-415")
            contentType(ContentType.Text.Plain)
            setBody("not json")
        }

        assertEquals(HttpStatusCode.UnsupportedMediaType, response.status)
        assertEquals("validation_failed", response.error()["code"])
        assertEquals("req-415", response.error()["requestId"])
    }

    @Test
    fun unacceptableAccept_returns406_withErrorShape() = app {
        val response = client.get("/object") { header(HttpHeaders.Accept, "text/html") }

        assertEquals(HttpStatusCode.NotAcceptable, response.status)
        assertEquals("validation_failed", response.error()["code"])
    }

    @Test
    fun corsRefusal_returns403_withForbiddenCode() = app {
        val response = client.options("/echo-json") {
            header(HttpHeaders.Origin, "https://evil.example")
            header(HttpHeaders.AccessControlRequestMethod, "POST")
        }

        assertEquals(HttpStatusCode.Forbidden, response.status)
        assertEquals("forbidden", response.error()["code"])
    }

    @Test
    fun anyBodilessErrorStatus_getsErrorShape() = app {
        val response = client.get("/teapot")

        assertEquals(HttpStatusCode.Conflict, response.status)
        assertEquals("conflict", response.error()["code"])
    }

    @Test
    fun routeErrorWithBody_isNotOverwritten() = app {
        val error = client.get("/own-404").error()

        assertEquals("not_found", error["code"])
        assertEquals("Workout not found", error["message"])
    }

    @Test
    fun thrownApiException_becomesItsStatusAndCode() = app {
        val response = client.get("/thrown") { header(HttpHeaders.XRequestId, "req-403") }

        assertEquals(HttpStatusCode.Forbidden, response.status)
        val error = response.error()
        assertEquals("forbidden", error["code"])
        assertEquals("Account is blocked", error["message"])
        assertEquals("req-403", error["requestId"])
    }
}
