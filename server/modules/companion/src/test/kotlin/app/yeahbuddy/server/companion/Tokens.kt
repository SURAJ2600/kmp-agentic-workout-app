// A Ktor test server with the real plugins (errors, auth, rate limit) and the /v1/companion* routes over the shared
// test database. Tokens are the users' uids (FakeIdTokenVerifier), so `auth(user)` signs a request as that user.
package app.yeahbuddy.server.companion

import app.yeahbuddy.server.core.auth.ApiAuth
import app.yeahbuddy.server.core.auth.AppCheckMode
import app.yeahbuddy.server.core.auth.IdTokenVerifier
import app.yeahbuddy.server.core.auth.InvalidIdTokenException
import app.yeahbuddy.server.core.auth.VerifiedUser
import app.yeahbuddy.server.core.auth.installApiAuth
import app.yeahbuddy.server.core.installServiceBasics
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.server.config.MapApplicationConfig
import io.ktor.server.routing.routing
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import java.util.concurrent.ConcurrentHashMap

/** Every user a test made is a valid token (its uid). */
object Tokens : IdTokenVerifier {
    private val users = ConcurrentHashMap<String, VerifiedUser>()

    fun add(user: VerifiedUser): VerifiedUser = user.also { users[it.uid] = it }

    override suspend fun verify(idToken: String, checkRevoked: Boolean): VerifiedUser =
        users[idToken] ?: throw InvalidIdTokenException("unknown test token")
}

fun companionApp(api: CompanionApi, block: suspend ApplicationTestBuilder.() -> Unit) = testApplication {
    environment { config = MapApplicationConfig() }
    application {
        installServiceBasics()
        installApiAuth(ApiAuth(Tokens, AppCheckMode.OFF, { false }, requestsPerMinute = 1_000))
        routing { companionRoutes(lazyOf(api)) }
    }
    block()
}

fun HttpRequestBuilder.auth(user: VerifiedUser) = bearerAuth(Tokens.add(user).uid)

fun HttpRequestBuilder.json(body: String) {
    contentType(ContentType.Application.Json)
    setBody(body)
}
