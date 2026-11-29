// PATCH /v1/me/profile and the health_ai consent rules (M04), end to end inside the server: real routing -> auth
// (fake ID-token verifier) -> IdentityService -> real Postgres (Testcontainers, queried as app_api like production).
// GDPR: body stats and injuries are written, shown and kept only under a CURRENT health_ai consent (granted, policy
// version = HealthAiPolicy.VERSION). An old-version grant keeps the data stored but hidden and read-only; a
// withdrawal deletes it. Success bodies are decoded strictly into the generated OpenAPI models.
package app.yeahbuddy.server

import app.yeahbuddy.account.PolicyVersions
import app.yeahbuddy.model.account.HealthAiPolicy
import app.yeahbuddy.model.api.Error
import app.yeahbuddy.model.api.ErrorCode
import app.yeahbuddy.model.api.ListConsents200Response
import app.yeahbuddy.model.api.Me
import app.yeahbuddy.model.api.Profile
import app.yeahbuddy.server.core.AppConfig
import app.yeahbuddy.server.core.auth.ApiAuth
import app.yeahbuddy.server.core.auth.AppCheckMode
import app.yeahbuddy.server.core.auth.FakeIdTokenVerifier
import app.yeahbuddy.server.core.auth.SessionRevoker
import app.yeahbuddy.server.core.auth.VerifiedUser
import app.yeahbuddy.server.core.db.Database
import app.yeahbuddy.server.core.db.TestPostgres
import app.yeahbuddy.server.core.db.TestPostgres.api
import app.yeahbuddy.server.core.db.TestPostgres.owner
import app.yeahbuddy.server.core.http.ExposedIdempotencyStore
import app.yeahbuddy.server.identity.Consents
import app.yeahbuddy.server.identity.IdentityApi
import app.yeahbuddy.server.identity.IdentityRepository
import app.yeahbuddy.server.identity.IdentityService
import app.yeahbuddy.server.identity.UserProfiles
import app.yeahbuddy.server.identity.Users
import app.yeahbuddy.server.memory.Actor
import app.yeahbuddy.server.memory.ConsolidationState
import app.yeahbuddy.server.memory.Forgotten
import app.yeahbuddy.server.memory.Memories
import app.yeahbuddy.server.memory.MemoryDraft
import app.yeahbuddy.server.memory.MemoryEvents
import app.yeahbuddy.server.memory.MemoryHealthData
import app.yeahbuddy.server.memory.MemoryStore
import app.yeahbuddy.server.memory.SaveOutcome
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import io.ktor.client.request.HttpRequestBuilder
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
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.TransactionManager
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.exposed.v1.jdbc.update
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.slf4j.LoggerFactory
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer
import java.math.BigDecimal
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID
import java.util.concurrent.CountDownLatch
import kotlin.concurrent.thread
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail
import kotlin.time.Clock
import kotlin.time.Instant

@Testcontainers(disabledWithoutDocker = true)
class ProfileApiIT {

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

        private const val OLD_VERSION = "health-ai-2025-01" // a policy text the user agreed to before a bump
        private val AGE_ITEM = """{"kind":"age_confirmed","granted":true,"policyVersion":"${PolicyVersions.AGE}"}"""
        private const val NOTE = "sore on deep squats"
        private const val FULL_HEALTH =
            """{"heightCm":180,"weightKg":78.5,"birthYear":1997,"sex":"male",""" +
                """"injuries":[{"bodyArea":"knee","side":"left","note":"  $NOTE\n"},{"bodyArea":"lower_back"}]}"""
    }

    private val strict = Json

    private val run = UUID.randomUUID().toString().take(8)
    private val guest = VerifiedUser("guest-$run", "anonymous", email = null, emailVerified = false)
    private val other = VerifiedUser("other-$run", "password", "other-$run@example.test", emailVerified = true)
    private val verifier = FakeIdTokenVerifier(mapOf("guest" to guest, "other" to other))
    private val service = IdentityService(IdentityRepository(db.exposed, MemoryHealthData), SessionRevoker { })

    private val serviceLogger = LoggerFactory.getLogger(IdentityService::class.java) as Logger
    private val logLines = ListAppender<ILoggingEvent>()

    @BeforeTest
    fun attachLog() {
        logLines.start()
        serviceLogger.addAppender(logLines)
    }

    @AfterTest
    fun detachLog() {
        serviceLogger.detachAppender(logLines)
    }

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
        }
        block()
    }

    // ---- HTTP helpers ----

    private fun HttpRequestBuilder.auth(token: String) = header(HttpHeaders.Authorization, "Bearer $token")

    private fun HttpRequestBuilder.json(body: String) {
        contentType(ContentType.Application.Json)
        setBody(body)
    }

    private suspend fun ApplicationTestBuilder.upsert(token: String = "guest") = client.post("/v1/me") {
        auth(token)
        json("""{"timezone":"Europe/Berlin","locale":"de-DE","country":"DE"}""")
    }

    private suspend fun ApplicationTestBuilder.patchProfile(body: String, token: String = "guest") =
        client.patch("/v1/me/profile") {
            auth(token)
            json(body)
        }

    // Like the apps: a grant goes with "I'm 16 or older" ([withAge]) unless the test says otherwise.
    private suspend fun ApplicationTestBuilder.healthConsent(
        granted: Boolean,
        version: String = HealthAiPolicy.VERSION,
        token: String = "guest",
        withAge: Boolean = granted,
    ) = putConsents(
        listOfNotNull(
            """{"kind":"health_ai","granted":$granted,"policyVersion":"$version"}""",
            AGE_ITEM.takeIf { withAge },
        ),
        token,
    )

    private suspend fun ApplicationTestBuilder.putConsents(items: List<String>, token: String = "guest") =
        client.put("/v1/me/consents") {
            auth(token)
            header("X-Platform", "android")
            json("""{"items":[${items.joinToString(",")}]}""")
        }

    private suspend fun ApplicationTestBuilder.getMe(token: String = "guest"): Me =
        client.get("/v1/me") { auth(token) }.let { response ->
            assertEquals(HttpStatusCode.OK, response.status, response.bodyAsText())
            response.me()
        }

    // `trainingDays` (M04) and `created` (M17) aren't in docs/6-openapi.yaml yet: drop them, then decode strictly into
    // the contract model.
    private suspend fun HttpResponse.me(): Me {
        val body = strict.parseToJsonElement(bodyAsText()).jsonObject
        val profile = JsonObject(body.getValue("profile").jsonObject - "trainingDays")
        return strict.decodeFromJsonElement(Me.serializer(), JsonObject(body - "created" + ("profile" to profile)))
    }

    // `age_confirmed` isn't in docs/6-openapi.yaml's ConsentKind yet: drop those rows, then decode strictly.
    private suspend fun HttpResponse.consentList(): ListConsents200Response {
        val body = strict.parseToJsonElement(bodyAsText()).jsonObject
        val items = body.getValue("items").jsonArray.filterNot {
            it.jsonObject.getValue("kind").jsonPrimitive.content == "age_confirmed"
        }
        return strict.decodeFromJsonElement(
            ListConsents200Response.serializer(),
            JsonObject(body + ("items" to JsonArray(items))),
        )
    }

    private suspend fun HttpResponse.profile(): Profile {
        assertEquals(HttpStatusCode.OK, status, bodyAsText())
        val body = strict.parseToJsonElement(bodyAsText()).jsonObject
        return strict.decodeFromJsonElement(Profile.serializer(), JsonObject(body - "trainingDays"))
    }

    private suspend fun assertError(response: HttpResponse, status: HttpStatusCode, code: ErrorCode) {
        assertEquals(status, response.status, response.bodyAsText())
        assertEquals(code, strict.decodeFromString<Error>(response.bodyAsText()).error.code)
    }

    // ---- DB helpers (as app_api) ----

    private fun <T> sql(block: () -> T): T = transaction(db.exposed) { block() }

    private data class StoredProfile(
        val goal: String?,
        val daysPerWeek: Short?,
        val trainingDays: List<Short>?,
        val heightCm: BigDecimal?,
        val weightKg: BigDecimal?,
        val birthYear: Short?,
        val sex: String?,
        val onboardingCompletedAt: OffsetDateTime?,
    )

    private fun stored(uid: String = guest.uid) = sql {
        UserProfiles.selectAll().where { UserProfiles.userId eq uid }.single().let {
            StoredProfile(
                it[UserProfiles.goal],
                it[UserProfiles.daysPerWeek],
                it[UserProfiles.trainingDays],
                it[UserProfiles.heightCm],
                it[UserProfiles.weightKg],
                it[UserProfiles.birthYear],
                it[UserProfiles.sex],
                it[UserProfiles.onboardingCompletedAt],
            )
        }
    }

    private data class StoredMemory(
        val category: String,
        val text: String,
        val entities: List<String>,
        val source: String,
    )

    private fun memories(uid: String = guest.uid) = sql {
        Memories.selectAll().where { Memories.userId eq uid }.map {
            StoredMemory(it[Memories.category], it[Memories.text], it[Memories.entities], it[Memories.memorySource])
        }.sortedBy { it.text }
    }

    /** Rows [uid] has in memories, memory_events and forgotten. */
    private fun memoryTableRows(uid: String = guest.uid) = sql {
        listOf(
            Memories.selectAll().where { Memories.userId eq uid }.count(),
            MemoryEvents.selectAll().where { MemoryEvents.userId eq uid }.count(),
            Forgotten.selectAll().where { Forgotten.userId eq uid }.count(),
        )
    }

    private fun consentRows(uid: String = guest.uid) =
        sql { Consents.selectAll().where { Consents.userId eq uid }.count() }

    private fun insertMemory(uid: String, text: String, source: String = "onboarding") = Memories.insert {
        it[id] = UUID.randomUUID()
        it[userId] = uid
        it[category] = "injury"
        it[Memories.text] = text
        it[entities] = listOf("knee")
        it[confidence] = 1.0f
        it[memorySource] = source
        it[status] = "active"
        it[createdAt] = OffsetDateTime.now(ZoneOffset.UTC)
        it[updatedAt] = OffsetDateTime.now(ZoneOffset.UTC)
    }

    /** Waits (real time) until some session in the test database is blocked on a row lock. */
    private suspend fun awaitSomeoneWaitingOnALock() = withContext(Dispatchers.IO) {
        repeat(200) {
            val waiting = sql {
                TransactionManager.current().exec(
                    "SELECT count(*) FROM pg_stat_activity WHERE wait_event_type = 'Lock'",
                ) { rs ->
                    rs.next()
                    rs.getInt(1)
                }
            }
            if ((waiting ?: 0) > 0) return@withContext
            Thread.sleep(25)
        }
        fail("no request ever waited for the profile lock")
    }

    // ---- PATCH /v1/me/profile: answers (no consent needed) ----

    @Test
    fun given_noToken_when_patchProfile_then_401() = api {
        assertError(
            client.patch("/v1/me/profile") { json("""{"goal":"lose_fat"}""") },
            HttpStatusCode.Unauthorized,
            ErrorCode.unauthenticated,
        )
    }

    @Test
    fun given_noAccountOrBlocked_when_patchProfile_then_404Or403() = api {
        assertError(patchProfile("""{"goal":"lose_fat"}"""), HttpStatusCode.NotFound, ErrorCode.not_found)
        upsert()
        sql { Users.update({ Users.id eq guest.uid }) { it[status] = "blocked" } }
        assertError(patchProfile("""{"goal":"lose_fat"}"""), HttpStatusCode.Forbidden, ErrorCode.forbidden)
        assertNull(stored().goal)
    }

    @Test
    fun given_anonymousGuest_when_patchingAnswers_then_200_storedAndReturned_withoutConsent() = api {
        upsert()

        val profile = patchProfile(
            """{"goal":"build_muscle","experience":"1_3y","daysPerWeek":3,"sessionMinutes":60,""" +
                """"locationType":"full_gym","trainingDays":[5,1,3]}""",
        )

        val body = strict.parseToJsonElement(profile.bodyAsText()).jsonObject
        assertEquals("[1,3,5]", body.getValue("trainingDays").toString()) // sorted
        val decoded = profile.profile()
        assertEquals(Profile.Goal.build_muscle, decoded.goal)
        assertEquals(Profile.Experience._1_3y, decoded.experience)
        assertEquals(60, decoded.sessionMinutes)
        assertNull(decoded.injuries) // write-only
        val row = stored()
        assertEquals("build_muscle", row.goal)
        assertEquals(listOf<Short>(1, 3, 5), row.trainingDays)
        val me = strict.parseToJsonElement(client.get("/v1/me") { auth("guest") }.bodyAsText()).jsonObject
        assertEquals("[1,3,5]", me.getValue("profile").jsonObject.getValue("trainingDays").toString())
        assertTrue(getMe().access.consentRequired)
    }

    @Test
    fun given_partialPatch_when_sent_then_onlyThoseFieldsChange() = api {
        upsert()
        patchProfile("""{"goal":"build_muscle","daysPerWeek":4}""")

        patchProfile("""{"goal":"lose_fat"}""").profile()

        val row = stored()
        assertEquals("lose_fat", row.goal)
        assertEquals(4.toShort(), row.daysPerWeek)
    }

    @Test
    fun given_storedWeekdays_when_patchedWithNoneAndADayCount_then_200_andTheColumnIsCleared() = api {
        upsert()
        patchProfile("""{"daysPerWeek":3,"trainingDays":[1,3,5]}""").profile()

        val body = strict.parseToJsonElement(
            patchProfile("""{"daysPerWeek":4,"trainingDays":[]}""").also {
                assertEquals(HttpStatusCode.OK, it.status, it.bodyAsText())
            }.bodyAsText(),
        ).jsonObject

        assertFalse("trainingDays" in body && body.getValue("trainingDays").toString() != "null", "$body")
        val row = stored()
        assertNull(row.trainingDays) // NULL = not chosen, never an empty array
        assertEquals(4.toShort(), row.daysPerWeek)
        patchProfile("""{"goal":"lose_fat"}""").profile() // absent = unchanged: still cleared
        assertNull(stored().trainingDays)
    }

    @Test
    fun given_onboardingCompletedAtFromTheClient_when_patched_then_serverTime_setOnlyOnce() = api {
        upsert()
        val before = Clock.System.now()

        val first = patchProfile("""{"onboardingCompletedAt":"2001-01-01T00:00:00Z"}""").profile()
        val after = Clock.System.now()
        patchProfile("""{"onboardingCompletedAt":"2030-01-01T00:00:00Z"}""").profile()

        val completed = assertNotNull(first.onboardingCompletedAt)
        assertTrue(completed in before..after, "expected server time, got $completed")
        assertEquals(completed, Instant.parse(stored().onboardingCompletedAt.toString()))
        assertEquals(completed, getMe().profile.onboardingCompletedAt)
    }

    @Test
    fun given_invalidBodies_when_patched_then_400_noValueEchoed_andNothingChanges() = api {
        upsert()
        healthConsent(granted = true)
        val bad = listOf(
            """{"goal":"get_huge"}""",
            """{"daysPerWeek":8}""",
            """{"sessionMinutes":9}""",
            """{"daysPerWeek":3,"trainingDays":[1,2]}""",
            """{"trainingDays":[1,1]}""",
            """{"trainingDays":[0]}""",
            """{"heightCm":49.9}""",
            """{"weightKg":400.5}""",
            """{"birthYear":1899}""",
            """{"birthYear":${java.time.Year.now(ZoneOffset.ofHours(14)).value - 15}}""",
            """{"sex":"robot"}""",
            """{"injuries":[{"bodyArea":"tail"}]}""",
            """{"injuries":[{"bodyArea":"knee","side":"middle"}]}""",
            """{"injuries":[{"bodyArea":"knee","side":"left"},{"bodyArea":"knee","side":"left"}]}""",
            """{"injuries":[${(1..11).joinToString(",") { """{"bodyArea":"other","note":"n$it"}""" }}]}""",
            """{"injuries":[{"bodyArea":"knee","note":"${"x".repeat(301)}"}]}""",
            """{"goal":"lose_fat","weightKg":-1}""",
        )

        bad.forEach { body ->
            val response = patchProfile(body)
            assertError(response, HttpStatusCode.BadRequest, ErrorCode.validation_failed)
            assertFalse("49.9" in response.bodyAsText() || "400.5" in response.bodyAsText(), body)
        }

        assertEquals(StoredProfile(null, null, null, null, null, null, null, null), stored())
        assertEquals(emptyList(), memories())
    }

    @Test
    fun given_edgeValues_when_patched_then_accepted() = api {
        upsert()
        healthConsent(granted = true)
        val oldest = java.time.Year.now(ZoneOffset.ofHours(14)).value - 16

        patchProfile("""{"heightCm":50,"weightKg":400,"birthYear":$oldest,"daysPerWeek":7,"sessionMinutes":240}""")
            .profile()
        patchProfile("""{"heightCm":260,"weightKg":20,"birthYear":1900,"daysPerWeek":1,"sessionMinutes":10}""")
            .profile()

        assertEquals(1900.toShort(), stored().birthYear)
    }

    // ---- A health_ai grant needs "I'm 16 or older" (same request, or the latest stored age row) ----

    @Test
    fun given_noAgeConfirmed_when_grantingHealthAi_then_403_andNothingRecorded() = api {
        upsert()

        assertError(
            healthConsent(granted = true, withAge = false),
            HttpStatusCode.Forbidden,
            ErrorCode.consent_required,
        )
        assertError(
            putConsents( // with other kinds in the same request: none of them is recorded either
                listOf(
                    """{"kind":"health_ai","granted":true,"policyVersion":"${HealthAiPolicy.VERSION}"}""",
                    """{"kind":"terms","granted":true,"policyVersion":"${PolicyVersions.TERMS}"}""",
                ),
            ),
            HttpStatusCode.Forbidden,
            ErrorCode.consent_required,
        )

        assertEquals(0, consentRows())
        assertTrue(getMe().access.consentRequired)
    }

    @Test
    fun given_ageConfirmedAtAnOlderRuleOrWithdrawn_when_grantingHealthAi_then_403() = api {
        upsert()
        upsert("other")
        putConsents(listOf("""{"kind":"age_confirmed","granted":true,"policyVersion":"age-18-2025-01"}"""))
        putConsents(listOf(AGE_ITEM), token = "other")
        putConsents(listOf(AGE_ITEM.replace("true", "false")), token = "other") // the latest age row decides

        assertError(
            healthConsent(granted = true, withAge = false),
            HttpStatusCode.Forbidden,
            ErrorCode.consent_required,
        )
        assertError(
            healthConsent(granted = true, token = "other", withAge = false),
            HttpStatusCode.Forbidden,
            ErrorCode.consent_required,
        )

        assertEquals(1, consentRows()) // the age rows only
        assertEquals(2, consentRows(other.uid))
    }

    @Test
    fun given_ageConfirmedInTheSameRequestOrStoredEarlier_when_grantingHealthAi_then_200() = api {
        upsert()
        upsert("other")

        assertEquals(HttpStatusCode.OK, healthConsent(granted = true).status) // same request
        putConsents(listOf(AGE_ITEM), token = "other")
        assertEquals(HttpStatusCode.OK, healthConsent(granted = true, token = "other", withAge = false).status)

        assertFalse(getMe().access.consentRequired)
        assertFalse(getMe("other").access.consentRequired)
    }

    @Test
    fun given_noAgeConfirmed_when_decliningHealthAi_then_200() = api {
        upsert()

        assertEquals(HttpStatusCode.OK, healthConsent(granted = false).status) // a "no" never needs the age

        assertEquals(1, consentRows())
    }

    // ---- Health data needs a CURRENT health_ai consent (403 consent_required, nothing written) ----

    @Test
    fun given_noConsent_when_patchingHealthData_then_403_andNothingWritten_evenTheAnswers() = api {
        upsert()

        assertError(
            patchProfile("""{"goal":"lose_fat","weightKg":80}"""),
            HttpStatusCode.Forbidden,
            ErrorCode.consent_required,
        )

        assertEquals(StoredProfile(null, null, null, null, null, null, null, null), stored())
        assertTrue(logLines.list.any { "profile_update=consent_required" in it.formattedMessage })
    }

    @Test
    fun given_noConsent_when_patchingOnlyInjuries_then_403_noMemory() = api {
        upsert()

        assertError(
            patchProfile("""{"injuries":[{"bodyArea":"knee","side":"left"}]}"""),
            HttpStatusCode.Forbidden,
            ErrorCode.consent_required,
        )
        assertError(patchProfile("""{"injuries":[]}"""), HttpStatusCode.Forbidden, ErrorCode.consent_required)

        assertEquals(emptyList(), memories())
    }

    @Test
    fun given_declinedOrOldVersionOrOtherUsersGrant_when_patchingHealthData_then_403() = api {
        upsert()
        upsert("other")
        healthConsent(granted = true, token = "other") // someone else's grant doesn't count

        assertError(patchProfile("""{"sex":"female"}"""), HttpStatusCode.Forbidden, ErrorCode.consent_required)
        healthConsent(granted = false)
        assertError(patchProfile("""{"sex":"female"}"""), HttpStatusCode.Forbidden, ErrorCode.consent_required)
        healthConsent(granted = true, version = OLD_VERSION)
        assertError(patchProfile("""{"sex":"female"}"""), HttpStatusCode.Forbidden, ErrorCode.consent_required)

        assertNull(stored().sex)
    }

    @Test
    fun given_currentConsent_when_patchingHealthData_then_200_bodyStatsStored_andInjuriesBecomeMemories() = api {
        upsert()
        healthConsent(granted = true)

        val profile = patchProfile(FULL_HEALTH).profile()

        assertEquals(180.0, profile.heightCm)
        assertEquals(78.5, profile.weightKg)
        assertEquals(1997, profile.birthYear)
        assertEquals(Profile.Sex.male, profile.sex)
        assertNull(profile.injuries)
        assertEquals(
            listOf(
                StoredMemory("injury", "Lower back", listOf("lower_back"), "onboarding"),
                StoredMemory("injury", NOTE, listOf("knee", "left"), "onboarding"), // trimmed, control chars gone
            ),
            memories(),
        )
        assertFalse(getMe().access.consentRequired)
        assertEquals(78.5, getMe().profile.weightKg)
    }

    @Test
    fun given_storedInjuries_when_patchedAgain_then_replaced_neverDuplicated_emptyClears_absentKeeps() = api {
        upsert()
        healthConsent(granted = true)
        patchProfile(FULL_HEALTH).profile()
        patchProfile(FULL_HEALTH).profile() // a retry

        assertEquals(2, memories().size)

        patchProfile("""{"injuries":[{"bodyArea":"knee","side":"both"}]}""").profile()
        assertEquals(
            listOf(StoredMemory("injury", "Knee (both sides)", listOf("knee", "both"), "onboarding")),
            memories(),
        )

        patchProfile("""{"goal":"lose_fat"}""").profile()
        assertEquals(1, memories().size)

        patchProfile("""{"injuries":[]}""").profile()
        assertEquals(emptyList(), memories())
    }

    @Test
    fun given_twoUsers_when_onePatches_then_theOtherIsUntouched() = api {
        upsert()
        upsert("other")
        healthConsent(granted = true)
        healthConsent(granted = true, token = "other")
        patchProfile("""{"goal":"get_stronger","weightKg":90,"injuries":[{"bodyArea":"wrist"}]}""", token = "other")

        patchProfile(FULL_HEALTH).profile()
        healthConsent(granted = false)

        assertEquals("get_stronger", stored(other.uid).goal)
        assertEquals(BigDecimal("90.00"), stored(other.uid).weightKg)
        assertEquals(1, memories(other.uid).size)
    }

    @Test
    fun given_healthPatch_when_logged_then_onlyUidAndHealthFlag_neverValues() = api {
        upsert()
        healthConsent(granted = true)

        patchProfile(FULL_HEALTH).profile()

        val lines = logLines.list.map { it.formattedMessage }
        assertTrue(lines.any { "profile_update=ok" in it && "health=true" in it && guest.uid in it }, "$lines")
        lines.forEach { line ->
            listOf("78.5", "180", "1997", "male", "knee", "squats").forEach { value ->
                assertFalse(value in line, "health value '$value' in log line: $line")
            }
        }
    }

    // ---- Concurrency: the consent check and the write it guards are one locked unit ----

    @Test
    fun given_withdrawalHoldingTheProfileLock_when_healthPatchRuns_then_itWaits_andSeesTheWithdrawal() = api {
        upsert()
        healthConsent(granted = true)
        val locked = CountDownLatch(1)
        val release = CountDownLatch(1)
        // What PUT /v1/me/consents does for a withdrawal, paused while holding the row lock.
        val withdrawal = thread {
            sql {
                UserProfiles.selectAll().where { UserProfiles.userId eq guest.uid }.forUpdate().single()
                locked.countDown()
                release.await()
                Consents.insert {
                    it[id] = UUID.randomUUID()
                    it[userId] = guest.uid
                    it[kind] = "health_ai"
                    it[granted] = false
                    it[policyVersion] = HealthAiPolicy.VERSION
                    it[consentSource] = "android"
                    it[createdAt] = OffsetDateTime.now(ZoneOffset.UTC)
                }
                UserProfiles.update({ UserProfiles.userId eq guest.uid }) { it[weightKg] = null }
            }
        }
        locked.await()

        val response = coroutineScope {
            val patch = async { patchProfile("""{"weightKg":80}""") }
            awaitSomeoneWaitingOnALock() // the PATCH is now blocked behind the withdrawal
            release.countDown()
            withContext(Dispatchers.IO) { withdrawal.join() }
            patch.await()
        }

        assertError(response, HttpStatusCode.Forbidden, ErrorCode.consent_required)
        assertNull(stored().weightKg)
    }

    @Test
    fun given_healthWriteHoldingTheProfileLock_when_withdrawalRuns_then_itWaits_andWipesWhatWasWritten() = api {
        upsert()
        healthConsent(granted = true)
        val locked = CountDownLatch(1)
        val release = CountDownLatch(1)
        // What PATCH /v1/me/profile does with a current consent, paused while holding the row lock.
        val write = thread {
            sql {
                UserProfiles.selectAll().where { UserProfiles.userId eq guest.uid }.forUpdate().single()
                locked.countDown()
                release.await()
                UserProfiles.update({ UserProfiles.userId eq guest.uid }) { it[weightKg] = BigDecimal("80") }
                insertMemory(guest.uid, "Left knee")
            }
        }
        locked.await()

        val response = coroutineScope {
            val withdraw = async { healthConsent(granted = false) }
            awaitSomeoneWaitingOnALock()
            release.countDown()
            withContext(Dispatchers.IO) { write.join() }
            withdraw.await()
        }

        assertEquals(HttpStatusCode.OK, response.status, response.bodyAsText())
        assertNull(stored().weightKg)
        assertEquals(emptyList(), memories())
    }

    // ---- PUT /v1/me/consents: withdrawal wipes; access.consentRequired follows the CURRENT version ----

    @Test
    fun given_storedHealthData_when_healthAiWithdrawn_then_bodyStatsAndInjuriesDeleted_answersAndHistoryKept() = api {
        upsert()
        healthConsent(granted = true)
        patchProfile(
            """{"goal":"build_muscle","daysPerWeek":3,"trainingDays":[1,3,5],""" + FULL_HEALTH.removePrefix("{"),
        ).profile()
        sql { insertMemory(guest.uid, "from chat", source = "chat") } // every injury memory goes, not only onboarding
        // M11 (Q1): every memory goes, whatever its category, with its history and the "deleted" markers.
        val memories = MemoryStore(db.exposed)
        val diet = memories.save(guest.uid, MemoryDraft("diet", "Vegetarian"), Actor.COMPANION, null, null)
        val goal = memories.save(guest.uid, MemoryDraft("goal", "Run a 10k"), Actor.COMPANION, null, null)
        assertTrue(diet is SaveOutcome.Saved && goal is SaveOutcome.Saved)
        assertTrue(memories.delete(guest.uid, goal.memory.id)) // leaves a marker
        val beforeWithdrawal = OffsetDateTime.now(ZoneOffset.UTC).minusSeconds(1)

        val response = healthConsent(granted = false)

        assertEquals(HttpStatusCode.OK, response.status)
        val items = response.consentList().items
        assertFalse(items.single().granted)
        assertEquals(
            StoredProfile("build_muscle", 3, listOf<Short>(1, 3, 5), null, null, null, null, null),
            stored().copy(onboardingCompletedAt = null),
        )
        assertEquals(emptyList(), memories())
        assertEquals(listOf(0L, 0L, 0L), memoryTableRows())
        val mark = sql {
            ConsolidationState.selectAll().where { ConsolidationState.userId eq guest.uid }.single()
        }[ConsolidationState.consolidatedUntil]
        assertTrue(mark > beforeWithdrawal, "the nightly mark moved to the withdrawal") // no rebuild from old chat
        assertEquals(3L, consentRows()) // the grant (+ its age row) stays as history (insert-only)
        assertTrue(getMe().access.consentRequired)
    }

    @Test
    fun given_eachConsentState_when_me_then_consentRequiredOnlyFalseForACurrentGrant() = api {
        upsert()
        assertTrue(getMe().access.consentRequired) // never asked

        healthConsent(granted = false)
        assertTrue(getMe().access.consentRequired)

        val old = healthConsent(granted = true, version = OLD_VERSION) // recorded, not rejected
        assertEquals(HttpStatusCode.OK, old.status)
        assertEquals(
            OLD_VERSION,
            old.consentList().items[0].policyVersion,
        )
        assertTrue(getMe().access.consentRequired)
        assertTrue(upsert().me().access.consentRequired) // POST /v1/me answers the same

        healthConsent(granted = true)
        assertFalse(getMe().access.consentRequired)
        assertTrue(service.healthAiConsent.isCurrent(guest.uid))
    }

    // ---- the owner's answer 2: an old-version grant keeps the data, but hidden and unused ----

    @Test
    fun given_storedHealthData_when_consentNoLongerCurrent_then_hiddenAndLocked_rowsKept_thenVisibleAfterAgreeing() =
        api {
            upsert()
            healthConsent(granted = true)
            patchProfile("""{"goal":"lose_fat",""" + FULL_HEALTH.removePrefix("{")).profile()
            val before = stored()

            // The newest answer is a grant of an older text (as after a policy bump): not current.
            healthConsent(granted = true, version = OLD_VERSION)

            val hidden = getMe()
            assertTrue(hidden.access.consentRequired)
            assertEquals(Profile.Goal.lose_fat, hidden.profile.goal)
            assertNull(hidden.profile.heightCm)
            assertNull(hidden.profile.weightKg)
            assertNull(hidden.profile.birthYear)
            assertNull(hidden.profile.sex)
            assertEquals(hidden.profile, upsert().me().profile) // POST /v1/me hides them too
            val answersOnly = patchProfile("""{"daysPerWeek":2}""").profile() // non-health PATCH still works
            assertNull(answersOnly.weightKg)
            assertError(patchProfile("""{"weightKg":70}"""), HttpStatusCode.Forbidden, ErrorCode.consent_required)
            assertEquals(before.copy(daysPerWeek = 2), stored()) // rows untouched
            assertEquals(2, memories().size)

            healthConsent(granted = true)

            val visible = getMe()
            assertFalse(visible.access.consentRequired)
            assertEquals(180.0, visible.profile.heightCm)
            assertEquals(78.5, visible.profile.weightKg)
            assertEquals(1997, visible.profile.birthYear)
            assertEquals(Profile.Sex.male, visible.profile.sex)
        }
}
