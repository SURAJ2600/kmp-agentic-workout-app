// /v1/me* end to end inside the server: real HTTP routing (testApplication) -> auth (fake ID-token verifier) ->
// IdentityService -> real Postgres (Testcontainers, migrated by Flyway, queried as app_api like production).
// Every success body is decoded STRICTLY into the generated OpenAPI models (docs/6-openapi.yaml), and every error
// into the generated `Error`, so the server can't drift from the contract the apps are built against.
package app.yeahbuddy.server

import app.yeahbuddy.model.account.HealthAiPolicy
import app.yeahbuddy.model.api.ConsentKind
import app.yeahbuddy.model.api.DataRequest
import app.yeahbuddy.model.api.Device
import app.yeahbuddy.model.api.Error
import app.yeahbuddy.model.api.ErrorCode
import app.yeahbuddy.model.api.ListConsents200Response
import app.yeahbuddy.model.api.Me
import app.yeahbuddy.model.api.User
import app.yeahbuddy.server.core.AppConfig
import app.yeahbuddy.server.core.auth.ApiAuth
import app.yeahbuddy.server.core.auth.AppCheckMode
import app.yeahbuddy.server.core.auth.FakeIdTokenVerifier
import app.yeahbuddy.server.core.auth.SessionRevoker
import app.yeahbuddy.server.core.auth.VerifiedUser
import app.yeahbuddy.server.core.auth.authenticatedUser
import app.yeahbuddy.server.core.db.Database
import app.yeahbuddy.server.core.db.TestPostgres
import app.yeahbuddy.server.core.db.TestPostgres.api
import app.yeahbuddy.server.core.db.TestPostgres.owner
import app.yeahbuddy.server.core.http.ExposedIdempotencyStore
import app.yeahbuddy.server.core.http.IDEMPOTENCY_KEY_HEADER
import app.yeahbuddy.server.identity.Consents
import app.yeahbuddy.server.identity.DataRequests
import app.yeahbuddy.server.identity.Devices
import app.yeahbuddy.server.identity.IdentityApi
import app.yeahbuddy.server.identity.IdentityRepository
import app.yeahbuddy.server.identity.IdentityService
import app.yeahbuddy.server.identity.UserProfiles
import app.yeahbuddy.server.identity.Users
import app.yeahbuddy.server.identity.requireHealthAiConsent
import app.yeahbuddy.server.memory.MemoryHealthData
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.patch
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.config.MapApplicationConfig
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.exposed.v1.jdbc.update
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer
import java.security.MessageDigest
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import app.yeahbuddy.model.api.AuthProvider as ContractAuthProvider

@Testcontainers(disabledWithoutDocker = true)
class IdentityApiIT {

    companion object {
        @Container
        @JvmStatic
        val postgres: PostgreSQLContainer = TestPostgres.container()

        private lateinit var db: Database

        @BeforeAll
        @JvmStatic
        fun connect() {
            db = Database.connect(app = postgres.api(), migrate = postgres.owner()) // queries run as app_api
        }

        @AfterAll
        @JvmStatic
        fun close() = db.close()
    }

    // Strict, like the apps' contract tests: an unknown or missing field fails decoding.
    private val strict = Json

    // Fresh uids per test (JUnit makes a new instance per test), so tests never see each other's rows.
    private val run = UUID.randomUUID().toString().take(8)
    private val guest = VerifiedUser("guest-$run", "anonymous", email = null, emailVerified = false)
    private val linked = guest.copy(provider = "google", email = "sam-$run@example.test", emailVerified = true)
    private val other = VerifiedUser("other-$run", "password", "other-$run@example.test", emailVerified = true)
    private val unverified = VerifiedUser("unver-$run", "password", "unver-$run@example.test", emailVerified = false)
    private val verifier = FakeIdTokenVerifier(
        mapOf(
            "guest" to guest,
            "linked" to linked,
            "other" to other,
            // Same email as `other` (upper case: emails are citext): a new uid, and the guest linking it.
            "dup" to VerifiedUser("dup-$run", "google", other.email!!.uppercase(), emailVerified = true),
            "clash" to guest.copy(provider = "password", email = other.email, emailVerified = true),
            "unverified" to unverified,
            // The real owner of `unverified`'s address signs up with Google under another uid.
            "owner" to VerifiedUser("owner-$run", "google", unverified.email, emailVerified = true),
            // Apple's token without email_verified: an IdP email is trusted anyway.
            "apple" to VerifiedUser("apple-$run", "apple", "apple-$run@example.test", emailVerified = false),
        ),
    )
    private val revokedUids = mutableListOf<String>()
    private val revoker = SessionRevoker { uid ->
        revokedUids += uid
        // Like Firebase: after a revoke, a revocation-checking verify of that user's tokens fails.
        if (uid == guest.uid) verifier.revoked += setOf("guest", "linked")
    }
    private val service = IdentityService(IdentityRepository(db.exposed, MemoryHealthData), revoker)

    private fun api(block: suspend ApplicationTestBuilder.() -> Unit) = testApplication {
        environment { config = MapApplicationConfig() }
        application {
            configureApi(
                AppConfig(
                    minIosVersion = "1.0.0",
                    minAndroidVersion = "1.0.0",
                    links = AppConfig.Links("https://t.invalid", "https://p.invalid", "mailto:s@x.invalid"),
                ),
                isDbUp = { true },
                auth = ApiAuth(verifier, AppCheckMode.OFF, { false }, requestsPerMinute = 1_000),
                identity = lazyOf(IdentityApi(service, ExposedIdempotencyStore(db.exposed))),
            )
            // How M04 will guard health data with the GDPR helper.
            routing {
                authenticatedUser {
                    get("/test/health") {
                        call.requireHealthAiConsent(service.healthAiConsent)
                        call.respondText("health ok")
                    }
                }
            }
        }
        block()
    }

    // ---- HTTP helpers ----

    private fun HttpRequestBuilder.auth(token: String) = header(HttpHeaders.Authorization, "Bearer $token")

    private fun HttpRequestBuilder.json(body: String) {
        contentType(ContentType.Application.Json)
        setBody(body)
    }

    private suspend fun ApplicationTestBuilder.upsert(
        token: String = "guest",
        body: String = """{"timezone":"Europe/Berlin","locale":"de-DE","country":"DE"}""",
    ) = client.post("/v1/me") {
        auth(token)
        json(body)
    }

    private suspend fun ApplicationTestBuilder.getMe(token: String = "guest") = client.get("/v1/me") { auth(token) }

    private suspend fun ApplicationTestBuilder.registerDevice(
        token: String = "guest",
        installId: String = "install-1",
    ) = client.post("/v1/me/devices") {
        auth(token)
        json("""{"installId":"$installId","platform":"android","model":"Pixel 8","osVersion":"15"}""")
    }

    private suspend fun ApplicationTestBuilder.putConsents(
        items: String,
        token: String = "guest",
        platform: String? = "android",
    ) = client.put("/v1/me/consents") {
        auth(token)
        platform?.let { header("X-Platform", it) }
        json("""{"items":[$items]}""")
    }

    // `profile.trainingDays` (M04) and `created` (M17) are the known additions not in docs/6-openapi.yaml yet: drop
    // them, then decode strictly into the generated contract model.
    private suspend fun HttpResponse.me(): Me {
        val body = strict.parseToJsonElement(bodyAsText()).jsonObject
        val profile = JsonObject(body.getValue("profile").jsonObject - "trainingDays")
        return strict.decodeFromJsonElement(Me.serializer(), JsonObject(body - "created" + ("profile" to profile)))
    }

    private suspend fun assertError(response: HttpResponse, status: HttpStatusCode, code: ErrorCode) {
        assertEquals(status, response.status, response.bodyAsText())
        assertEquals(code, strict.decodeFromString<Error>(response.bodyAsText()).error.code)
    }

    /** 401 `account_deleting` (M17; not in the contract's ErrorCode enum yet, so read as a string). */
    private suspend fun assertDeleting(response: HttpResponse) {
        assertEquals(HttpStatusCode.Unauthorized, response.status, response.bodyAsText())
        val error = strict.parseToJsonElement(response.bodyAsText()).jsonObject.getValue("error").jsonObject
        assertEquals("account_deleting", error.getValue("code").toString().trim('"'))
    }

    private fun <T> sql(block: () -> T): T = transaction(db.exposed) { block() }

    private fun setStatus(uid: String, status: String) = sql {
        Users.update({ Users.id eq uid }) { it[Users.status] = status }
    }

    // ---- POST / GET /v1/me ----

    @Test
    fun given_guestThenLinkedGoogle_when_upserted_then_201ThenSameRow200_withProviderAndEmail() = api {
        val created = upsert("guest")
        assertEquals(HttpStatusCode.Created, created.status)
        val guestMe = created.me()
        assertEquals(guest.uid, guestMe.user.id)
        assertEquals(ContractAuthProvider.anonymous, guestMe.user.authProvider)
        assertNull(guestMe.user.email)
        assertEquals("Europe/Berlin", guestMe.user.timezone)
        assertEquals(User.Units.kg, guestMe.user.units)
        assertEquals(User.Status.active, guestMe.user.status)
        assertEquals(true, guestMe.access.isGuest)
        assertNull(guestMe.companion)

        // The same Firebase uid after linking Google: same row, provider and email from the TOKEN.
        val updated = upsert("linked", """{"timezone":"Asia/Tokyo","country":"JP","units":"lb"}""")
        assertEquals(HttpStatusCode.OK, updated.status)
        val linkedMe = updated.me()
        assertEquals(guest.uid, linkedMe.user.id)
        assertEquals(ContractAuthProvider.google, linkedMe.user.authProvider)
        assertEquals(linked.email, linkedMe.user.email)
        assertEquals(true, linkedMe.user.emailVerified)
        assertEquals(false, linkedMe.access.isGuest)
        assertEquals(guestMe.user.createdAt, linkedMe.user.createdAt)
        // The phone's facts are only taken on create; settings change through PATCH.
        assertEquals("Europe/Berlin", linkedMe.user.timezone)
        assertEquals(User.Units.kg, linkedMe.user.units)

        assertEquals(1L, sql { Users.selectAll().where { Users.id eq guest.uid }.count() })
        assertEquals(1L, sql { UserProfiles.selectAll().where { UserProfiles.userId eq guest.uid }.count() })
        assertEquals(linkedMe, getMe("linked").me())
    }

    @Test
    fun given_newUser_when_upserted_then_defaultAccess_withConsentRequired_andResetAtLocalMidnight() = api {
        val me = upsert(body = """{"timezone":"America/New_York","country":"US"}""").me()

        assertEquals(User.Units.lb, me.user.units) // picked from the country
        assertEquals("US", me.user.country)
        assertEquals(true, me.access.consentRequired)
        assertFalse(me.access.showPaywall)
        assertEquals(0, me.access.credits.remainingToday)
        val zone = ZoneId.of("America/New_York")
        val midnight = LocalDate.now(zone).plusDays(1).atStartOfDay(zone).toInstant()
        assertEquals(midnight.epochSecond, me.access.credits.resetsAt.epochSeconds)
        assertNull(me.profile.goal)
    }

    @Test
    fun given_noAccount_when_get_then_404NotFound() = api {
        assertError(getMe(), HttpStatusCode.NotFound, ErrorCode.not_found)
    }

    @Test
    fun given_noToken_when_anyMeRoute_then_401() = api {
        assertError(client.get("/v1/me"), HttpStatusCode.Unauthorized, ErrorCode.unauthenticated)
        assertError(client.get("/v1/me/consents"), HttpStatusCode.Unauthorized, ErrorCode.unauthenticated)
    }

    @Test
    fun given_twoRacingFirstPosts_when_upserted_then_exactlyOne201() = api {
        val statuses = coroutineScope { (1..8).map { async { upsert().status } }.awaitAll() }

        assertEquals(1, statuses.count { it == HttpStatusCode.Created }, statuses.toString())
        assertEquals(7, statuses.count { it == HttpStatusCode.OK }, statuses.toString())
    }

    @Test
    fun given_emailOfAnotherAccount_when_upserted_then_409Conflict_onCreateAndOnLink_ignoringCase() = api {
        assertEquals(HttpStatusCode.Created, upsert("other").status)

        // A new uid whose token carries that email (Firebase and our DB disagree): no row is created.
        assertError(upsert("dup"), HttpStatusCode.Conflict, ErrorCode.conflict)
        assertEquals(0L, sql { Users.selectAll().where { Users.id eq "dup-$run" }.count() })

        // An existing guest linking that email: the row keeps its own (null) email.
        assertEquals(HttpStatusCode.Created, upsert("guest").status)
        assertError(upsert("clash"), HttpStatusCode.Conflict, ErrorCode.conflict)
        assertNull(sql { Users.selectAll().where { Users.id eq guest.uid }.single()[Users.email] })
    }

    @Test
    fun given_unverifiedPasswordEmail_when_upserted_then_notStored_andTheRealOwnerCanStillSignUp() = api {
        val created = upsert("unverified")
        assertEquals(HttpStatusCode.Created, created.status)
        assertNull(created.me().user.email) // anyone can type any address into a password sign-up
        assertNull(sql { Users.selectAll().where { Users.id eq unverified.uid }.single()[Users.email] })

        val owner = upsert("owner")

        assertEquals(HttpStatusCode.Created, owner.status) // not 409: the unverified claim holds nothing
        assertEquals(unverified.email, owner.me().user.email)
    }

    @Test
    fun given_idpTokenWithoutEmailVerified_when_upserted_then_emailStored() = api {
        assertEquals("apple-$run@example.test", upsert("apple").me().user.email)
    }

    @Test
    fun given_badUpsertBodies_when_posted_then_400ValidationFailed() = api {
        val bad = listOf(
            """{"timezone":"Mars/Base"}""",
            """{"timezone":"UTC","country":"de"}""",
            """{"timezone":"UTC","units":"stone"}""",
            """{"country":"DE"}""",
            """not json""",
        )
        bad.forEach { assertError(upsert(body = it), HttpStatusCode.BadRequest, ErrorCode.validation_failed) }
        assertEquals(0L, sql { Users.selectAll().where { Users.id eq guest.uid }.count() })
    }

    @Test
    fun given_blockedOrDeletingUser_when_calling_then_403Or401() = api {
        upsert()
        setStatus(guest.uid, "blocked")
        assertError(getMe(), HttpStatusCode.Forbidden, ErrorCode.forbidden)
        assertError(upsert(), HttpStatusCode.Forbidden, ErrorCode.forbidden)
        assertError(registerDevice(), HttpStatusCode.Forbidden, ErrorCode.forbidden)

        setStatus(guest.uid, "deleting")
        assertDeleting(getMe())
        assertDeleting(upsert())
        assertDeleting(client.get("/v1/me/consents") { auth("guest") })
    }

    // ---- PATCH /v1/me ----

    @Test
    fun given_patch_when_valid_then_200User_trimmedName_andTimezoneChangeRecorded() = api {
        upsert()
        val response = client.patch("/v1/me") {
            auth("guest")
            json("""{"displayName":"  Sam  ","timezone":"Asia/Kuala_Lumpur","units":"lb"}""")
        }

        assertEquals(HttpStatusCode.OK, response.status)
        val user = strict.decodeFromString<User>(response.bodyAsText())
        assertEquals("Sam", user.displayName)
        assertEquals("Asia/Kuala_Lumpur", user.timezone)
        assertEquals(User.Units.lb, user.units)
        assertNotNull(sql { Users.selectAll().where { Users.id eq guest.uid }.single()[Users.timezoneChangedAt] })

        // Same zone again: no new "changed" time. Blank name clears it. Empty body changes nothing.
        val changedAt = sql { Users.selectAll().where { Users.id eq guest.uid }.single()[Users.timezoneChangedAt] }
        val cleared = client.patch("/v1/me") {
            auth("guest")
            json("""{"displayName":"  ","timezone":"Asia/Kuala_Lumpur"}""")
        }
        assertNull(strict.decodeFromString<User>(cleared.bodyAsText()).displayName)
        assertEquals(
            changedAt,
            sql {
                Users.selectAll().where { Users.id eq guest.uid }.single()[Users.timezoneChangedAt]
            },
        )
        val unchanged = client.patch("/v1/me") {
            auth("guest")
            json("{}")
        }
        assertEquals(HttpStatusCode.OK, unchanged.status)
    }

    @Test
    fun given_patch_when_invalid_then_400_andNothingChanges() = api {
        upsert()
        listOf(
            """{"displayName":"${"x".repeat(61)}"}""",
            """{"timezone":"+05:00"}""",
            """{"units":"stone"}""",
        ).forEach { body ->
            val response = client.patch("/v1/me") {
                auth("guest")
                json(body)
            }
            assertError(response, HttpStatusCode.BadRequest, ErrorCode.validation_failed)
        }
        assertEquals("Europe/Berlin", getMe().me().user.timezone)
        val noAccount = client.patch("/v1/me") {
            auth("other")
            json("{}")
        }
        assertError(noAccount, HttpStatusCode.NotFound, ErrorCode.not_found)
    }

    // ---- DELETE /v1/me ----

    @Test
    fun given_delete_when_requested_then_202DataRequest_due30Days_statusDeleting_andSessionsRevokedAfter() = api {
        upsert()
        val response = client.delete("/v1/me") { auth("guest") }

        assertEquals(HttpStatusCode.Accepted, response.status)
        val request = strict.decodeFromString<DataRequest>(response.bodyAsText())
        assertEquals(DataRequest.Kind.deletion, request.kind)
        assertEquals(DataRequest.Status.queued, request.status)
        assertEquals(request.createdAt + 30.days, request.dueAt)
        assertEquals(true, verifier.lastCheckRevoked) // the sensitive call checked revocation
        assertEquals(listOf(guest.uid), revokedUids)
        assertEquals("deleting", sql { Users.selectAll().where { Users.id eq guest.uid }.single()[Users.status] })

        // Their (still unexpired) token is now refused everywhere else.
        assertDeleting(getMe())
    }

    @Test
    fun given_repeatDelete_when_sameKeyReplayed_orCalledAgain_then_sameRequest_noSecondRow() = api {
        upsert()
        val key = UUID.randomUUID().toString()
        val first = client.delete("/v1/me") {
            auth("guest")
            header(IDEMPOTENCY_KEY_HEADER, key)
        }
        // Same key: the stored 202 is replayed (even though the session is now revoked).
        val replay = client.delete("/v1/me") {
            auth("guest")
            header(IDEMPOTENCY_KEY_HEADER, key)
        }
        assertEquals(HttpStatusCode.Accepted, replay.status)
        // Same content (Postgres jsonb may reorder the keys).
        assertEquals(
            strict.decodeFromString<DataRequest>(first.bodyAsText()),
            strict.decodeFromString<DataRequest>(replay.bodyAsText()),
        )

        // Without the key, a still-valid session (e.g. revoke didn't reach Firebase) gets the open request back.
        verifier.revoked = emptySet()
        val again = client.delete("/v1/me") { auth("guest") }
        assertEquals(HttpStatusCode.Accepted, again.status)
        assertEquals(
            strict.decodeFromString<DataRequest>(first.bodyAsText()).id,
            strict.decodeFromString<DataRequest>(again.bodyAsText()).id,
        )
        assertEquals(1L, sql { DataRequests.selectAll().where { DataRequests.userId eq guest.uid }.count() })
    }

    @Test
    fun given_revokedSession_when_delete_then_401_andNothingQueued() = api {
        upsert()
        verifier.revoked = setOf("guest")

        assertError(client.delete("/v1/me") { auth("guest") }, HttpStatusCode.Unauthorized, ErrorCode.unauthenticated)
        assertEquals(0L, sql { DataRequests.selectAll().where { DataRequests.userId eq guest.uid }.count() })
        assertEquals("active", sql { Users.selectAll().where { Users.id eq guest.uid }.single()[Users.status] })
    }

    @Test
    fun given_blockedUser_when_delete_then_stillAllowed_gdprErasure() = api {
        upsert()
        setStatus(guest.uid, "blocked")

        assertEquals(HttpStatusCode.Accepted, client.delete("/v1/me") { auth("guest") }.status)
        assertError(client.delete("/v1/me") { auth("other") }, HttpStatusCode.NotFound, ErrorCode.not_found)
    }

    // ---- /v1/me/devices ----

    @Test
    fun given_device_when_registeredTwice_then_sameRow_hashOnly_andRefreshed() = api {
        upsert()
        val first = registerDevice()
        assertEquals(HttpStatusCode.OK, first.status)
        val device = strict.decodeFromString<Device>(first.bodyAsText())
        assertEquals(Device.Platform.android, device.platform)
        assertEquals("Pixel 8", device.model)
        assertFalse(device.pushEnabled)

        val second = strict.decodeFromString<Device>(registerDevice().bodyAsText())
        assertEquals(device.id, second.id)
        assertTrue(second.lastSeenAt >= device.lastSeenAt)

        val stored = sql { Devices.selectAll().where { Devices.userId eq guest.uid }.single()[Devices.installIdHash] }
        assertEquals(sha256("install-1"), stored)
        assertNotEquals("install-1", stored)
    }

    @Test
    fun given_sameInstall_when_anotherUserSignsIn_then_ownRow_andCannotDeleteTheOther() = api {
        upsert("guest")
        upsert("other")
        val mine = strict.decodeFromString<Device>(registerDevice("guest").bodyAsText())
        val theirs = strict.decodeFromString<Device>(registerDevice("other").bodyAsText())
        assertNotEquals(mine.id, theirs.id)

        // Another user's device id: 404, and it stays.
        assertError(
            client.delete("/v1/me/devices/${theirs.id}") { auth("guest") },
            HttpStatusCode.NotFound,
            ErrorCode.not_found,
        )
        assertEquals(1L, sql { Devices.selectAll().where { Devices.userId eq other.uid }.count() })

        assertEquals(HttpStatusCode.NoContent, client.delete("/v1/me/devices/${mine.id}") { auth("guest") }.status)
        assertError(
            client.delete("/v1/me/devices/${mine.id}") { auth("guest") },
            HttpStatusCode.NotFound,
            ErrorCode.not_found,
        )
        assertError(
            client.delete("/v1/me/devices/not-a-uuid") {
                auth("guest")
            },
            HttpStatusCode.NotFound,
            ErrorCode.not_found,
        )
    }

    @Test
    fun given_21stDevice_when_registered_then_capAt20_leastRecentlySeenRemoved() = api {
        upsert()
        val ids = (1..21).map {
            strict.decodeFromString<Device>(registerDevice(installId = "i-$it").bodyAsText()).id.toString()
        }

        val kept = sql { Devices.selectAll().where { Devices.userId eq guest.uid }.map { it[Devices.id].toString() } }
        assertEquals(20, kept.size)
        assertFalse(ids.first() in kept, "the oldest device is removed")
        assertTrue(ids.last() in kept)
    }

    @Test
    fun given_badDevice_orNoAccount_when_registered_then_400Or404() = api {
        assertError(registerDevice(), HttpStatusCode.NotFound, ErrorCode.not_found)
        upsert()
        val response = client.post("/v1/me/devices") {
            auth("guest")
            json("""{"installId":"i","platform":"windows"}""")
        }
        assertError(response, HttpStatusCode.BadRequest, ErrorCode.validation_failed)
    }

    @Test
    fun given_pushToken_when_anotherAccountRegistersIt_then_itMovesToTheNewRow() = api {
        upsert("guest")
        upsert("other")
        val body = """{"installId":"i-push","platform":"ios","pushToken":"tok-$run","pushEnabled":true}"""
        client.post("/v1/me/devices") {
            auth("guest")
            json(body)
        }
        val second = client.post("/v1/me/devices") {
            auth("other")
            json(body)
        }

        assertEquals(HttpStatusCode.OK, second.status)
        assertTrue(strict.decodeFromString<Device>(second.bodyAsText()).pushEnabled)
        assertNull(sql { Devices.selectAll().where { Devices.userId eq guest.uid }.single()[Devices.pushToken] })
    }

    // ---- /v1/me/consents ----

    @Test
    fun given_consents_when_putThenChanged_then_latestPerKind_andHistoryKept() = api {
        upsert()
        val first = putConsents(
            """{"kind":"terms","granted":true,"policyVersion":"terms-2026-11"},
               {"kind":"privacy","granted":true,"policyVersion":"privacy-2026-11"},
               {"kind":"marketing_email","granted":true,"policyVersion":"marketing-2026-11"}""",
        )
        assertEquals(HttpStatusCode.OK, first.status)
        assertEquals(3, strict.decodeFromString<ListConsents200Response>(first.bodyAsText()).items.size)

        putConsents(
            """{"kind":"marketing_email","granted":false,"policyVersion":"marketing-2026-11"}""",
            platform = "ios",
        )

        val current = strict.decodeFromString<ListConsents200Response>(
            client.get("/v1/me/consents") { auth("guest") }.bodyAsText(),
        ).items.associateBy { it.kind }
        assertEquals(setOf(ConsentKind.terms, ConsentKind.privacy, ConsentKind.marketing_email), current.keys)
        assertFalse(current.getValue(ConsentKind.marketing_email).granted)
        assertTrue(current.getValue(ConsentKind.terms).granted)
        assertEquals("terms-2026-11", current.getValue(ConsentKind.terms).policyVersion)

        val history = sql {
            Consents.selectAll().where { (Consents.userId eq guest.uid) and (Consents.kind eq "marketing_email") }
                .map { it[Consents.consentSource] to it[Consents.granted] }
                .toSet()
        }
        assertEquals(setOf("android" to true, "ios" to false), history)
        // Another user sees none of it.
        upsert("other")
        val theirs = client.get("/v1/me/consents") { auth("other") }.bodyAsText()
        assertEquals(emptyList(), strict.decodeFromString<ListConsents200Response>(theirs).items)
    }

    @Test
    fun given_signUpConsentStep_when_put_then_ageConfirmationIsStoredWithTermsAndPrivacy() = api {
        upsert()

        val response = putConsents(
            """{"kind":"terms","granted":true,"policyVersion":"terms-2026-11"},
               {"kind":"privacy","granted":true,"policyVersion":"privacy-2026-11"},
               {"kind":"age_confirmed","granted":true,"policyVersion":"age-16-2026-11"}""",
        )

        // Not decoded with the generated contract models: docs/6-openapi.yaml doesn't list age_confirmed yet.
        assertEquals(HttpStatusCode.OK, response.status)
        assertTrue(""""kind":"age_confirmed"""" in response.bodyAsText())
        val stored = sql {
            Consents.selectAll().where { (Consents.userId eq guest.uid) and (Consents.kind eq "age_confirmed") }
                .map { it[Consents.granted] to it[Consents.policyVersion] }
        }
        assertEquals(listOf(true to "age-16-2026-11"), stored)
    }

    @Test
    fun given_badConsentRequests_when_put_then_400() = api {
        upsert()
        val terms = """{"kind":"terms","granted":true,"policyVersion":"terms-2026-11"}"""
        assertError(putConsents(terms, platform = null), HttpStatusCode.BadRequest, ErrorCode.validation_failed)
        assertError(putConsents(""), HttpStatusCode.BadRequest, ErrorCode.validation_failed)
        assertError(putConsents("$terms,$terms"), HttpStatusCode.BadRequest, ErrorCode.validation_failed)
        assertError(
            putConsents("""{"kind":"selling_data","granted":true,"policyVersion":"v1"}"""),
            HttpStatusCode.BadRequest,
            ErrorCode.validation_failed,
        )
        assertEquals(0L, sql { Consents.selectAll().where { Consents.userId eq guest.uid }.count() })
    }

    // ---- GDPR: health_ai consent helper (used from M04 on) ----

    @Test
    fun given_healthAiConsent_when_grantedThenWithdrawn_then_helperAndAccessFollowTheLatestCurrentRow() = api {
        upsert()
        upsert("other")
        val health = service.healthAiConsent
        assertFalse(health.isCurrent(guest.uid))
        assertError(client.get("/test/health") { auth("guest") }, HttpStatusCode.Forbidden, ErrorCode.consent_required)

        // Another user's grant doesn't count for this one.
        val grant = """{"kind":"health_ai","granted":true,"policyVersion":"${HealthAiPolicy.VERSION}"},""" +
            """{"kind":"age_confirmed","granted":true,"policyVersion":"age-16-2026-11"}""" // a grant needs 16+
        putConsents(grant, token = "other")
        assertFalse(health.isCurrent(guest.uid))

        putConsents(grant)
        assertTrue(health.isCurrent(guest.uid))
        assertEquals("health ok", client.get("/test/health") { auth("guest") }.bodyAsText())
        assertFalse(getMe().me().access.consentRequired)

        putConsents("""{"kind":"health_ai","granted":false,"policyVersion":"${HealthAiPolicy.VERSION}"}""")
        assertFalse(health.isCurrent(guest.uid))
        assertTrue(getMe().me().access.consentRequired)
        assertError(client.get("/test/health") { auth("guest") }, HttpStatusCode.Forbidden, ErrorCode.consent_required)
    }

    private fun sha256(value: String) =
        MessageDigest.getInstance("SHA-256").digest(value.toByteArray()).joinToString("") { "%02x".format(it) }
}
