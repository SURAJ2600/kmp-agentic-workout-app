// ADMIN_BOOTSTRAP_EMAIL makes the first super admin, and does nothing once an active super admin exists (so the
// variable can't be used to take over a running panel). The shared test database may already hold super admins
// from other tests, so each case first makes sure of the state it needs.
package app.yeahbuddy.server.admin

import kotlinx.coroutines.test.runTest
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.update
import org.junit.jupiter.api.Test
import org.testcontainers.junit.jupiter.Testcontainers
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@Testcontainers(disabledWithoutDocker = true)
class BootstrapIT {

    private val h = AdminHarness()

    private fun suspendAllSuperAdmins() = h.sql {
        AdminUsers.update({ AdminUsers.role eq AdminRole.SUPER_ADMIN.db }) { it[status] = AdminStatus.SUSPENDED }
    }

    private fun roleOf(email: String) = h.sql {
        AdminUsers.selectAll().where { AdminUsers.email eq email }.singleOrNull()?.get(AdminUsers.role)
    }

    @Test
    fun withoutAnActiveSuperAdmin_theEmailBecomesOne_andItIsAudited() = runTest {
        suspendAllSuperAdmins()
        val email = h.email("Founder") // stored lower-cased

        assertTrue(bootstrapSuperAdmin(h.db, email.uppercase()))

        assertEquals(AdminRole.SUPER_ADMIN.db, roleOf(email.lowercase()))
        assertEquals(listOf("admin.bootstrap"), h.audit(email.lowercase()).map { it.first })
    }

    @Test
    fun anExistingAdmin_isPromoted_whenNoSuperAdminIsLeft() = runTest {
        val email = h.email("promoted")
        h.createAdmin(email, status = AdminStatus.SUSPENDED)
        suspendAllSuperAdmins()

        assertTrue(bootstrapSuperAdmin(h.db, email))

        assertEquals(AdminRole.SUPER_ADMIN.db, roleOf(email))
    }

    @Test
    fun withAnActiveSuperAdmin_nothingHappens() = runTest {
        h.createAdmin(h.email("boss"), AdminRole.SUPER_ADMIN)
        val email = h.email("intruder")

        assertFalse(bootstrapSuperAdmin(h.db, email))
        assertFalse(bootstrapSuperAdmin(h.db, " "))

        assertEquals(null, roleOf(email))
    }
}
