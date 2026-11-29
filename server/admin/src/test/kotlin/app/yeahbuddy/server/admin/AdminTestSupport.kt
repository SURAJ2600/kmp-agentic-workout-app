// Shared set-up for the admin service's integration tests: ONE Postgres container (Testcontainers) for the whole test
// run, migrated by the real Flyway SQL and queried as app_admin like production; a clock tests can move; helpers to
// create admins and sessions directly in the database; and a Ktor test client that never follows redirects.
package app.yeahbuddy.server.admin

import app.yeahbuddy.server.core.auth.FakeIdTokenVerifier
import app.yeahbuddy.server.core.auth.VerifiedUser
import app.yeahbuddy.server.core.db.Database
import app.yeahbuddy.server.core.db.DbConfig
import app.yeahbuddy.server.core.db.TestPostgres
import app.yeahbuddy.server.core.db.TestPostgres.owner
import io.ktor.client.HttpClient
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.header
import io.ktor.http.HttpHeaders
import io.ktor.server.config.MapApplicationConfig
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.exposed.v1.jdbc.update
import org.testcontainers.postgresql.PostgreSQLContainer
import java.nio.file.Files
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.UUID

/** Started once on first use; Testcontainers' reaper removes it when the test JVM exits. */
object AdminTestDb {
    val postgres: PostgreSQLContainer by lazy { TestPostgres.container().also { it.start() } }

    val db: Database by lazy {
        Database.connect(
            app = DbConfig(postgres.jdbcUrl, "app_admin", TestPostgres.ROLE_PASSWORD),
            migrate = postgres.owner(),
        )
    }
}

class MutableClock(var instant: Instant = Instant.parse("2026-11-18T10:00:00Z")) : Clock() {
    override fun getZone(): ZoneId = ZoneOffset.UTC

    override fun withZone(zone: ZoneId?): Clock = this

    override fun instant(): Instant = instant

    fun advanceSeconds(seconds: Long) {
        instant = instant.plusSeconds(seconds)
    }
}

const val TEST_ORIGIN = "http://localhost"

/** One test's world: its own admins (unique emails), a clock, a fake Firebase verifier and the admin context. */
class AdminHarness {
    val run = UUID.randomUUID().toString().take(8)
    val clock = MutableClock()
    val tokens = mutableMapOf<String, VerifiedUser>()
    val db = AdminDb(AdminTestDb.db.exposed, clock)
    val config = AdminConfig(
        publicOrigin = TEST_ORIGIN,
        totpKey = ByteArray(TotpCipher.KEY_BYTES) { it.toByte() },
        bootstrapEmail = null,
        firebaseWeb = FirebaseWebConfig("demo-api-key", "localhost", "demo-yeahbuddy", "http://localhost:9099"),
        mediaDir = Files.createTempDirectory("yb-admin-media"),
    )
    val ctx = AdminContext(db, config, FakeIdTokenVerifier(tokens))

    fun email(name: String) = "$name-$run@example.test"

    /** A Google ID token for [email], signed in [ageSeconds] ago; override any claim with [copy]. */
    fun googleToken(email: String, ageSeconds: Long = 60, uid: String = "uid-$email"): VerifiedUser = VerifiedUser(
        uid = uid,
        provider = "google",
        email = email,
        emailVerified = true,
        signInProvider = "google.com",
        authTime = clock.instant.minusSeconds(ageSeconds),
    )

    fun createAdmin(
        email: String,
        role: AdminRole = AdminRole.ADMIN,
        status: String = AdminStatus.ACTIVE,
        totpSecret: ByteArray? = null,
    ): UUID {
        val id = newId()
        transaction(db.exposed) {
            AdminUsers.insert {
                it[AdminUsers.id] = id
                it[AdminUsers.email] = email.lowercase()
                it[AdminUsers.role] = role.db
                it[AdminUsers.status] = status
                it[mfaEnrolled] = totpSecret != null
                it[totpSecretEnc] = totpSecret?.let { secret -> ctx.totp.encrypt(secret, id) }
                it[mfaFailedCount] = 0
                it[createdAt] = now()
                it[updatedAt] = now()
            }
        }
        return id
    }

    /** A session row for [adminId] (as if signed in with Google); [mfa] = the TOTP step is done too. */
    fun session(adminId: UUID, mfa: Boolean = true): TestSession = transaction(db.exposed) {
        val cookie = AdminSessionStore.create(adminId, "127.0.0.1", "test", now(), config.sessionTtl.toHours())
        val principal = AdminSessionStore.find(cookie, now())!!
        if (mfa) AdminSessionStore.markMfaVerified(principal.sessionHash, now())
        TestSession(cookie, principal.csrfToken)
    }

    /** A signed-in, fully verified admin with [role]. */
    fun signedIn(role: AdminRole = AdminRole.ADMIN, name: String = "admin"): TestSession =
        session(createAdmin(email(name), role, totpSecret = Totp.newSecret()))

    fun now(): OffsetDateTime = OffsetDateTime.now(clock)

    fun <T> sql(block: org.jetbrains.exposed.v1.jdbc.JdbcTransaction.() -> T): T = transaction(db.exposed) { block() }

    fun adminRow(id: UUID) = sql { AdminUsers.selectAll().where { AdminUsers.id eq id }.single() }

    fun setAdmin(id: UUID, change: (org.jetbrains.exposed.v1.core.statements.UpdateStatement) -> Unit) = sql {
        AdminUsers.update({ AdminUsers.id eq id }) { change(it) }
    }

    /** Audit rows written for [entityId] (newest last). */
    fun audit(entityId: String): List<Pair<String, String?>> = sql {
        AuditLog.selectAll().where { AuditLog.entityId eq entityId }.orderBy(AuditLog.id)
            .map { it[AuditLog.action] to it[AuditLog.reason] }
    }

    /** The admin app on [context] (default: this harness's; a test can swap in fakes, e.g. a price feed). */
    fun app(context: AdminContext = ctx, block: suspend ApplicationTestBuilder.(HttpClient) -> Unit) = testApplication {
        // Same request size limit as the admin's application.conf (image uploads up to 5 MB).
        environment { config = MapApplicationConfig("http.maxBodyBytes" to "6291456") }
        application { configureAdmin(context) }
        block(createClient { followRedirects = false })
    }
}

data class TestSession(val cookie: String, val csrf: String)

/** Sends the session cookie (the test client won't send a Secure cookie over http by itself). */
fun HttpRequestBuilder.session(session: TestSession) {
    header(HttpHeaders.Cookie, "${AdminSessionStore.COOKIE}=${session.cookie}")
}

/** Session cookie + the two CSRF proofs a real page sends with every write. */
fun HttpRequestBuilder.write(session: TestSession) {
    session(session)
    header(HttpHeaders.Origin, TEST_ORIGIN)
    header(Csrf.HEADER, session.csrf)
}
