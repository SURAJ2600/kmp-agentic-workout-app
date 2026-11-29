// adminAction { }: the change and its audit row commit together or not at all. Includes the case the plan asks
// for: the audit insert itself fails (a malformed IP the inet cast rejects), so the change must roll back too.
// Also: the audit log refuses UPDATE/DELETE even from the admin service (append-only trigger + grants, V007).
package app.yeahbuddy.server.admin

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.exceptions.ExposedSQLException
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.update
import org.junit.jupiter.api.Test
import org.testcontainers.junit.jupiter.Testcontainers
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

@Testcontainers(disabledWithoutDocker = true)
class AdminActionIT {

    private val h = AdminHarness()
    private val target = h.createAdmin(h.email("target"))
    private val actor = h.createAdmin(h.email("actor"), AdminRole.SUPER_ADMIN)

    private suspend fun suspendTarget(ip: String?, fail: Boolean = false) =
        h.db.adminAction(Actor(actor, ip), "admin.suspend", "admin_user", target.toString()) { entry ->
            AdminUsers.update({ AdminUsers.id eq target }) { it[status] = AdminStatus.SUSPENDED }
            entry.before = buildJsonObject { put("status", "active") }
            entry.after = buildJsonObject { put("status", "suspended") }
            entry.reason = "left the team"
            check(!fail) { "boom" }
        }

    private fun targetStatus() = h.adminRow(target)[AdminUsers.status]

    @Test
    fun success_writesTheChange_andExactlyOneAuditRow_withWhoWhatAndBeforeAfter() = runTest {
        suspendTarget(ip = "203.0.113.7")

        assertEquals(AdminStatus.SUSPENDED, targetStatus())
        val row = h.sql { AuditLog.selectAll().where { AuditLog.entityId eq target.toString() }.single() }
        assertEquals(actor, row[AuditLog.adminId])
        assertEquals("admin.suspend", row[AuditLog.action])
        assertEquals("admin_user", row[AuditLog.entityType])
        assertEquals("""{"status":"active"}""", row[AuditLog.before].toString())
        assertEquals("""{"status":"suspended"}""", row[AuditLog.after].toString())
        assertEquals("left the team", row[AuditLog.reason])
        assertEquals("203.0.113.7", row[AuditLog.ip])
    }

    @Test
    fun failingAuditInsert_rollsBackTheChange() = runTest {
        assertFailsWith<ExposedSQLException> { suspendTarget(ip = "not-an-ip") }

        assertEquals(AdminStatus.ACTIVE, targetStatus())
        assertEquals(emptyList(), h.audit(target.toString()))
    }

    @Test
    fun failingChange_writesNoAuditRow() = runTest {
        assertFailsWith<IllegalStateException> { suspendTarget(ip = null, fail = true) }

        assertEquals(AdminStatus.ACTIVE, targetStatus())
        assertEquals(emptyList(), h.audit(target.toString()))
    }

    @Test
    fun auditRows_cannotBeChangedOrDeleted_byTheAdminService() = runTest {
        suspendTarget(ip = null)

        assertFailsWith<ExposedSQLException> {
            h.sql { AuditLog.update({ AuditLog.entityId eq target.toString() }) { it[reason] = "rewritten" } }
        }
        assertFailsWith<ExposedSQLException> {
            h.sql { exec("DELETE FROM admin.audit_log WHERE entity_id = '$target'") }
        }
        assertEquals(
            "left the team",
            h.sql {
                AuditLog.selectAll().where { AuditLog.entityId eq target.toString() }.single()[AuditLog.reason]
            },
        )
    }
}
