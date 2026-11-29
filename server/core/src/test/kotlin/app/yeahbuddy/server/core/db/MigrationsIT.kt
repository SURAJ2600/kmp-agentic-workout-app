// M02 migrations against a REAL Postgres: V003 (identity accounts: users columns, profiles, consents, devices,
// data requests) and V004 (ops.idempotency_keys). Checks the CHECK constraints, the unique email, the grants
// (least privilege per role), and that the Exposed table objects match the real column names and types.
// Skipped automatically when Docker isn't running.
package app.yeahbuddy.server.core.db

import app.yeahbuddy.server.core.db.TestPostgres.CHECK_VIOLATION
import app.yeahbuddy.server.core.db.TestPostgres.INSUFFICIENT_PRIVILEGE
import app.yeahbuddy.server.core.db.TestPostgres.UNIQUE_VIOLATION
import app.yeahbuddy.server.core.db.TestPostgres.api
import app.yeahbuddy.server.core.db.TestPostgres.assertSqlState
import app.yeahbuddy.server.core.db.TestPostgres.connectAs
import app.yeahbuddy.server.core.db.TestPostgres.owner
import app.yeahbuddy.server.core.db.TestPostgres.queryInt
import app.yeahbuddy.server.core.db.TestPostgres.run
import app.yeahbuddy.server.core.ops.IdempotencyKeys
import app.yeahbuddy.server.identity.Consents
import app.yeahbuddy.server.identity.DataRequests
import app.yeahbuddy.server.identity.Devices
import app.yeahbuddy.server.identity.UserProfiles
import app.yeahbuddy.server.identity.Users
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer
import java.math.BigDecimal
import java.sql.Connection
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

@Testcontainers(disabledWithoutDocker = true)
class MigrationsIT {

    companion object {
        @Container
        @JvmStatic
        val postgres: PostgreSQLContainer = TestPostgres.container()

        private lateinit var db: Database

        @BeforeAll
        @JvmStatic
        fun migrateOnce() {
            db = Database.connect(app = postgres.api(), migrate = postgres.owner())
        }

        @AfterAll
        @JvmStatic
        fun close() = db.close()
    }

    private fun <T> asOwner(block: (Connection) -> T) = postgres.connectAs(postgres.username, postgres.password, block)

    private fun <T> asApi(block: (Connection) -> T) = postgres.connectAs("app_api", TestPostgres.API_PASSWORD, block)

    private fun <T> asRole(role: String, block: (Connection) -> T) =
        postgres.connectAs(role, TestPostgres.ROLE_PASSWORD, block)

    private fun newUser(id: String = "uid-${UUID.randomUUID()}"): String {
        asOwner { it.run("INSERT INTO identity.users (id) VALUES ('$id')") }
        return id
    }

    @Test
    fun newUser_getsGuestDefaults() {
        val uid = newUser()

        asApi { conn ->
            conn.createStatement().use { st ->
                st.executeQuery(
                    "SELECT auth_provider, timezone, units, status, updated_at IS NOT NULL FROM identity.users " +
                        "WHERE id = '$uid'",
                ).use {
                    it.next()
                    assertEquals("anonymous", it.getString(1))
                    assertEquals("UTC", it.getString(2))
                    assertEquals("kg", it.getString(3))
                    assertEquals("active", it.getString(4))
                    assertEquals(true, it.getBoolean(5))
                }
            }
        }
    }

    @Test
    fun checks_rejectUnknownValues() {
        val uid = newUser()
        val badStatements = listOf(
            "UPDATE identity.users SET auth_provider = 'facebook' WHERE id = '$uid'",
            "UPDATE identity.users SET units = 'stone' WHERE id = '$uid'",
            "UPDATE identity.users SET status = 'gone' WHERE id = '$uid'",
            "INSERT INTO identity.user_profiles (user_id, days_per_week) VALUES ('$uid', 8)",
            "INSERT INTO identity.user_profiles (user_id, goal) VALUES ('$uid', 'get_huge')",
            "INSERT INTO identity.consents (id, user_id, kind, granted, policy_version, source) " +
                "VALUES (gen_random_uuid(), '$uid', 'cookies', true, 'v1', 'ios')",
            "INSERT INTO identity.consents (id, user_id, kind, granted, policy_version, source) " +
                "VALUES (gen_random_uuid(), '$uid', 'terms', true, 'v1', 'desktop')",
            "INSERT INTO identity.devices (id, user_id, install_id_hash, platform) " +
                "VALUES (gen_random_uuid(), '$uid', 'h', 'web')",
            "INSERT INTO identity.data_requests (id, user_id, kind) VALUES (gen_random_uuid(), '$uid', 'archive')",
            "INSERT INTO identity.data_requests (id, user_id, kind, status) " +
                "VALUES (gen_random_uuid(), '$uid', 'export', 'lost')",
        )

        asApi { conn -> badStatements.forEach { sql -> assertSqlState(CHECK_VIOLATION) { conn.run(sql) } } }
    }

    @Test
    fun email_isUniqueIgnoringCase() {
        asApi { conn ->
            conn.run("INSERT INTO identity.users (id, email) VALUES ('${UUID.randomUUID()}', 'Same@Example.test')")
            assertSqlState(UNIQUE_VIOLATION) {
                conn.run("INSERT INTO identity.users (id, email) VALUES ('${UUID.randomUUID()}', 'same@example.test')")
            }
            // Guests have no email: many NULLs are fine.
            conn.run("INSERT INTO identity.users (id) VALUES ('${UUID.randomUUID()}'), ('${UUID.randomUUID()}')")
        }
    }

    @Test
    fun devices_areUniquePerUserAndInstall_andAppApiMayDeleteThem() {
        val uid = newUser()
        val insert = "INSERT INTO identity.devices (id, user_id, install_id_hash, platform) " +
            "VALUES (gen_random_uuid(), '$uid', 'hash-1', 'android')"

        asApi { conn ->
            conn.run(insert)
            assertSqlState(UNIQUE_VIOLATION) { conn.run(insert) }
            conn.run("DELETE FROM identity.devices WHERE user_id = '$uid'")
            assertEquals(0, conn.queryInt("SELECT count(*) FROM identity.devices WHERE user_id = '$uid'"))
        }
    }

    @Test
    fun consents_areAppendOnlyForTheServices() {
        val uid = newUser()

        asApi { conn ->
            conn.run(
                "INSERT INTO identity.consents (id, user_id, kind, granted, policy_version, source) " +
                    "VALUES (gen_random_uuid(), '$uid', 'terms', true, 'terms-2026-11', 'android')",
            )
            assertSqlState(INSUFFICIENT_PRIVILEGE) { conn.run("UPDATE identity.consents SET granted = false") }
            assertSqlState(INSUFFICIENT_PRIVILEGE) { conn.run("DELETE FROM identity.consents") }
        }
        asRole("app_worker") { conn ->
            assertSqlState(INSUFFICIENT_PRIVILEGE) { conn.run("UPDATE identity.consents SET granted = false") }
        }
    }

    @Test
    fun deletingAUser_cascadesToItsRows() {
        val uid = newUser()
        asApi { conn ->
            conn.run("INSERT INTO identity.user_profiles (user_id) VALUES ('$uid')")
            conn.run(
                "INSERT INTO identity.consents (id, user_id, kind, granted, policy_version, source) " +
                    "VALUES (gen_random_uuid(), '$uid', 'privacy', true, 'privacy-2026-11', 'ios')",
            )
            conn.run(
                "INSERT INTO identity.devices (id, user_id, install_id_hash, platform) " +
                    "VALUES (gen_random_uuid(), '$uid', 'h', 'ios')",
            )
            conn.run(
                "INSERT INTO identity.data_requests (id, user_id, kind) VALUES (gen_random_uuid(), '$uid', 'export')",
            )
        }

        // app_privacy deletes the user; the foreign keys remove the child rows (consents included).
        asRole("app_privacy") { it.run("DELETE FROM identity.users WHERE id = '$uid'") }

        asOwner { conn ->
            listOf("user_profiles", "consents", "devices", "data_requests").forEach { table ->
                assertEquals(0, conn.queryInt("SELECT count(*) FROM identity.$table WHERE user_id = '$uid'"), table)
            }
        }
    }

    @Test
    fun appReadonly_cannotReadIdentityOrOps() {
        asRole("app_readonly") { conn ->
            listOf("identity.user_profiles", "identity.consents", "identity.devices", "identity.data_requests")
                .forEach { table ->
                    assertSqlState(INSUFFICIENT_PRIVILEGE) { conn.queryInt("SELECT count(*) FROM $table") }
                }
            assertSqlState(INSUFFICIENT_PRIVILEGE) { conn.queryInt("SELECT count(*) FROM ops.idempotency_keys") }
        }
    }

    @Test
    fun opsSchema_isForTheApiOnly() {
        asApi { conn ->
            conn.run(
                "INSERT INTO ops.idempotency_keys (key, user_id, route, request_hash, status_code) " +
                    "VALUES (gen_random_uuid(), 'u-ops', 'DELETE /v1/me', 'abc', 0)",
            )
            conn.run("UPDATE ops.idempotency_keys SET status_code = 202 WHERE user_id = 'u-ops'")
            conn.run("DELETE FROM ops.idempotency_keys WHERE user_id = 'u-ops'")
        }
        asRole("app_admin") { conn ->
            assertSqlState(INSUFFICIENT_PRIVILEGE) { conn.queryInt("SELECT count(*) FROM ops.idempotency_keys") }
        }
    }

    @Test
    fun exposedTables_matchTheRealColumns() {
        val uid = "uid-exposed-${UUID.randomUUID()}"
        val now = OffsetDateTime.now(ZoneOffset.UTC)
        val requestId = UUID.randomUUID()

        transaction(db.exposed) {
            Users.insert {
                it[id] = uid
                it[email] = "exposed@example.test"
                it[authProvider] = "google"
                it[displayName] = "Lifter"
                it[country] = "MY"
                it[timezone] = "Asia/Kuala_Lumpur"
                it[timezoneChangedAt] = now
                it[units] = "lb"
                it[lastActiveAt] = now
            }
            UserProfiles.insert {
                it[userId] = uid
                it[goal] = "get_stronger"
                it[daysPerWeek] = 4.toShort()
                it[heightCm] = BigDecimal("180.5")
                it[weightKg] = BigDecimal("82.25")
            }
            Consents.insert {
                it[id] = UUID.randomUUID()
                it[userId] = uid
                it[kind] = "terms"
                it[granted] = true
                it[policyVersion] = "terms-2026-11"
                it[consentSource] = "android"
            }
            Devices.insert {
                it[id] = UUID.randomUUID()
                it[userId] = uid
                it[installIdHash] = "sha256-hex"
                it[platform] = "android"
                it[model] = "Pixel 8"
            }
            DataRequests.insert {
                it[id] = requestId
                it[userId] = uid
                it[kind] = "deletion"
                it[dueAt] = now.plusDays(30)
            }
            insertIdempotencyKey(uid, requestId)

            assertStoredRows(uid, requestId)
            Devices.deleteWhere { Devices.userId eq uid }
        }
    }

    private fun insertIdempotencyKey(uid: String, requestId: UUID) {
        IdempotencyKeys.insert {
            it[key] = UUID.randomUUID()
            it[userId] = uid
            it[route] = "DELETE /v1/me"
            it[requestHash] = "hash"
            it[statusCode] = 202.toShort()
            it[responseBody] = buildJsonObject { put("id", JsonPrimitive(requestId.toString())) }
        }
    }

    private fun assertStoredRows(uid: String, requestId: UUID) {
        val user = Users.selectAll().where { Users.id eq uid }.single()
        assertEquals("google", user[Users.authProvider])
        assertEquals("active", user[Users.status])
        assertNull(user[Users.blockedReason])
        val request = DataRequests.selectAll().where { DataRequests.id eq requestId }.single()
        assertEquals("queued", request[DataRequests.status])
        val stored = IdempotencyKeys.selectAll().where { IdempotencyKeys.userId eq uid }.single()
        assertEquals(
            JsonPrimitive(requestId.toString()),
            stored[IdempotencyKeys.responseBody]?.jsonObject?.get("id"),
        )
        assertEquals(false, Devices.selectAll().where { Devices.userId eq uid }.single()[Devices.pushEnabled])
    }
}
