// Proves, against the REAL Firebase Auth emulator (infra/local, project demo-yeahbuddy), what M02 relies on:
//   1. a guest (anonymous sign-up) verifies with the real Admin SDK verifier as provider "anonymous";
//   2. linking a fake Google account (signInWithIdp with a plain-JSON id_token, as the dev apps will do) keeps the
//      SAME uid, and the new token verifies as provider "google" with the email; a refreshed token too;
//   3. revokeRefreshTokens makes checkRevoked verification fail (DELETE /v1/me relies on it).
//   4. the token claims really look the way AuthProviders expects ("email" identity next to "google.com").
// Skipped when the emulator isn't reachable at FIREBASE_AUTH_EMULATOR_HOST (set by server/api/build.gradle.kts),
// unless YB_REQUIRE_FIREBASE_EMULATOR=true (CI), where a missing emulator fails instead of skipping silently.
package app.yeahbuddy.server

import app.yeahbuddy.server.core.auth.DeployEnv
import app.yeahbuddy.server.core.auth.FirebaseAdmin
import app.yeahbuddy.server.core.auth.FirebaseConfig
import app.yeahbuddy.server.core.auth.FirebaseIdTokenVerifier
import app.yeahbuddy.server.core.auth.InvalidIdTokenException
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.BeforeAll
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.util.Base64
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class FirebaseEmulatorIT {

    companion object {
        private const val PROJECT = "demo-yeahbuddy"
        private const val CONNECT_TIMEOUT_MS = 1_000
        private const val REVOKE_GAP_MS = 1_100L // revocation has 1-second granularity (auth_time vs validSince)

        private val host: String = System.getenv(FirebaseConfig.EMULATOR_HOST_ENV).orEmpty()

        @BeforeAll
        @JvmStatic
        fun emulatorIsUp() {
            val reachable = host.isNotEmpty() && runCatching {
                val (name, port) = host.split(':')
                Socket().use { it.connect(InetSocketAddress(name, port.toInt()), CONNECT_TIMEOUT_MS) }
            }.isSuccess
            if (System.getenv("YB_REQUIRE_FIREBASE_EMULATOR") == "true") {
                check(reachable) { "Auth emulator not reachable at '$host'" }
            }
            assumeTrue(reachable, "Auth emulator not running at '$host' (docker compose -f infra/local/... up -d)")
        }
    }

    private val app by lazy { FirebaseAdmin.app(FirebaseConfig(PROJECT, host, DeployEnv.LOCAL)) }
    private val verifier by lazy { FirebaseIdTokenVerifier(FirebaseAuth.getInstance(app)) }
    private val http = HttpClient.newHttpClient()

    // ---- the emulator's REST API: what the Android/iOS SDKs call under the hood ----

    private fun post(path: String, body: JsonObject, contentType: String = "application/json"): JsonObject =
        postRaw(path, Json.encodeToString(body), contentType)

    private fun postRaw(path: String, body: String, contentType: String): JsonObject {
        val request = HttpRequest.newBuilder(URI("http://$host/$path?key=fake-api-key"))
            .header("Content-Type", contentType)
            .POST(HttpRequest.BodyPublishers.ofString(body))
            .build()
        val response = http.send(request, HttpResponse.BodyHandlers.ofString())
        check(response.statusCode() == 200) { "$path -> ${response.statusCode()}: ${response.body()}" }
        return Json.parseToJsonElement(response.body()).jsonObject
    }

    /** The JWT's middle part (claims), without checking anything: only to look at what the emulator issued. */
    private fun payload(jwt: String): JsonObject =
        Json.parseToJsonElement(String(Base64.getUrlDecoder().decode(jwt.split('.')[1]))).jsonObject

    private fun JsonObject.text(name: String) = getValue(name).jsonPrimitive.content

    private fun signUpGuest() = post(
        "identitytoolkit.googleapis.com/v1/accounts:signUp",
        buildJsonObject { put("returnSecureToken", JsonPrimitive(true)) },
    )

    /** Links a fake Google account to the user of [idToken]. The emulator takes the id_token as plain JSON. */
    private fun linkFakeGoogle(idToken: String, sub: String, email: String): JsonObject {
        val fakeIdToken = """{"sub":"$sub","email":"$email","email_verified":true}"""
        val postBody = "id_token=${URLEncoder.encode(fakeIdToken, Charsets.UTF_8)}&providerId=google.com"
        return post(
            "identitytoolkit.googleapis.com/v1/accounts:signInWithIdp",
            buildJsonObject {
                put("postBody", JsonPrimitive(postBody))
                put("requestUri", JsonPrimitive("http://localhost"))
                put("idToken", JsonPrimitive(idToken))
                put("returnSecureToken", JsonPrimitive(true))
            },
        )
    }

    private fun refresh(refreshToken: String) = postRaw(
        "securetoken.googleapis.com/v1/token",
        "grant_type=refresh_token&refresh_token=${URLEncoder.encode(refreshToken, Charsets.UTF_8)}",
        "application/x-www-form-urlencoded",
    )

    @Test
    fun guestLinksFakeGoogle_keepsTheSameUid_andTheServerSeesGoogle() = runTest {
        val guest = signUpGuest()
        val uid = guest.text("localId")

        val asGuest = verifier.verify(guest.text("idToken"))
        assertEquals(uid, asGuest.uid)
        assertEquals("anonymous", asGuest.provider)
        assertTrue(asGuest.isGuest)

        val email = "lifter-${UUID.randomUUID()}@example.test"
        val linked = linkFakeGoogle(guest.text("idToken"), sub = "g-${UUID.randomUUID()}", email = email)
        assertEquals(uid, linked.text("localId"), "linking must keep the guest's uid")

        // The claim shape AuthProviders relies on: "email" is listed next to "google.com" for a Google account.
        val firebaseClaim = payload(linked.text("idToken")).getValue("firebase").jsonObject
        assertEquals(setOf("email", "google.com"), firebaseClaim.getValue("identities").jsonObject.keys)

        val asLinked = verifier.verify(linked.text("idToken"))
        assertEquals(uid, asLinked.uid)
        assertEquals("google", asLinked.provider)
        assertEquals(email, asLinked.email)
        assertTrue(asLinked.emailVerified)

        // What the app gets after `idToken(forceRefresh = true)`: still the same user, still Google.
        val refreshed = refresh(linked.text("refreshToken"))
        val asRefreshed = verifier.verify(refreshed.text("id_token"))
        assertEquals(uid, asRefreshed.uid)
        assertEquals("google", asRefreshed.provider)
    }

    @Test
    fun revokedSessions_failTheCheckRevokedVerification() = runTest {
        val guest = signUpGuest()
        val token = guest.text("idToken")
        assertEquals(guest.text("localId"), verifier.verify(token, checkRevoked = true).uid)

        Thread.sleep(REVOKE_GAP_MS)
        FirebaseAuth.getInstance(app).revokeRefreshTokens(guest.text("localId"))

        assertFailsWith<InvalidIdTokenException> { verifier.verify(token, checkRevoked = true) }
        // In emulator mode the Admin SDK checks revocation on EVERY verify (it asks the emulator for the user), so
        // locally a revoked token fails even without checkRevoked. In production only checkRevoked = true does.
        assertFailsWith<InvalidIdTokenException> { verifier.verify(token) }
    }

    @Test
    fun garbageToken_isRejected() = runTest {
        assertFailsWith<InvalidIdTokenException> { verifier.verify("not-a-jwt") }
    }
}
