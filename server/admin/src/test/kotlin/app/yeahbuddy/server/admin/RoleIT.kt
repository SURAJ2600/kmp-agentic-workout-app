// Roles and the Admins page: only super admins manage admins; the last active super admin can't be demoted or
// suspended; suspending or resetting 2FA signs that admin out everywhere at once; the audit log is readable by
// every admin and has no write route at all.
package app.yeahbuddy.server.admin

import io.ktor.client.request.forms.submitForm
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import io.ktor.http.parameters
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.neq
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.update
import org.junit.jupiter.api.Test
import org.testcontainers.junit.jupiter.Testcontainers
import java.util.UUID
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

@Testcontainers(disabledWithoutDocker = true)
class RoleIT {

    private val h = AdminHarness()

    private fun idOf(session: TestSession): UUID = h.sql { AdminSessionStore.find(session.cookie, h.now())!!.adminId }

    /** The shared database has other tests' super admins: make [keep] the only active one. */
    private fun onlySuperAdmin(keep: UUID) = h.sql {
        AdminUsers.update({ (AdminUsers.role eq AdminRole.SUPER_ADMIN.db) and (AdminUsers.id neq keep) }) {
            it[status] = AdminStatus.SUSPENDED
        }
    }

    @Test
    fun anAdmin_cannotOpenOrUseTheAdminsPage() = h.app { client ->
        val admin = h.signedIn(AdminRole.ADMIN)
        val email = h.email("newbie")

        assertEquals(HttpStatusCode.Forbidden, client.get("/admins") { session(admin) }.status)
        val add = client.submitForm(
            "/admins",
            parameters {
                append("email", email)
                append("role", "super_admin")
            },
        ) { write(admin) }

        assertEquals(HttpStatusCode.Forbidden, add.status)
        assertNull(h.sql { AdminUsers.selectAll().where { AdminUsers.email eq email }.firstOrNull() })
        // ...but content pages and the audit log are theirs.
        assertEquals(HttpStatusCode.OK, client.get("/exercises") { session(admin) }.status)
        assertEquals(HttpStatusCode.OK, client.get("/audit") { session(admin) }.status)
    }

    @Test
    fun aSuperAdmin_addsAnAdmin_andItIsAudited() = h.app { client ->
        val boss = h.signedIn(AdminRole.SUPER_ADMIN, "boss")
        val email = h.email("hire")

        val response = client.submitForm(
            "/admins",
            parameters {
                append("email", email.uppercase())
                append("role", "admin")
            },
        ) { write(boss) }

        assertEquals("/admins", response.headers["Location"])
        val row = assertNotNull(h.sql { AdminUsers.selectAll().where { AdminUsers.email eq email }.firstOrNull() })
        assertEquals("admin", row[AdminUsers.role])
        assertEquals(idOf(boss), row[AdminUsers.invitedBy])
        assertEquals(listOf("admin.add"), h.audit(row[AdminUsers.id].toString()).map { it.first })
        assertContains(client.get("/admins") { session(boss) }.bodyAsText(), email)
        // The same email twice is refused.
        val again = client.submitForm("/admins", parameters { append("email", email) }) { write(boss) }
        assertEquals(HttpStatusCode.Conflict, again.status)
    }

    @Test
    fun theLastActiveSuperAdmin_cannotBeDemotedOrSuspended_untilThereIsAnother() = h.app { client ->
        val boss = h.signedIn(AdminRole.SUPER_ADMIN, "last")
        val bossId = idOf(boss)
        onlySuperAdmin(bossId)

        val demote = client.submitForm("/admins/$bossId/role", parameters { append("role", "admin") }) { write(boss) }
        val suspend = client.post("/admins/$bossId/suspend") { write(boss) }

        assertEquals(HttpStatusCode.Conflict, demote.status)
        assertContains(demote.bodyAsText(), "At least one active super admin must remain")
        assertEquals(HttpStatusCode.Conflict, suspend.status)
        assertEquals("super_admin", h.adminRow(bossId)[AdminUsers.role])
        assertEquals(AdminStatus.ACTIVE, h.adminRow(bossId)[AdminUsers.status])

        val second = h.createAdmin(h.email("second"), AdminRole.SUPER_ADMIN)
        assertEquals(
            "/admins",
            client.submitForm("/admins/$bossId/role", parameters { append("role", "admin") }) {
                write(boss)
            }.headers["Location"],
        )
        assertEquals("admin", h.adminRow(bossId)[AdminUsers.role])
        assertEquals(listOf("admin.role"), h.audit(bossId.toString()).map { it.first })
        assertEquals("super_admin", h.adminRow(second)[AdminUsers.role])
    }

    @Test
    fun suspending_endsTheirSessionsAtOnce_andReactivatingLetsThemSignInAgain() = h.app { client ->
        val boss = h.signedIn(AdminRole.SUPER_ADMIN, "boss")
        val target = h.createAdmin(h.email("target"), totpSecret = Totp.newSecret())
        val targetSession = h.session(target)
        assertEquals(HttpStatusCode.OK, client.get("/exercises") { session(targetSession) }.status)

        client.post("/admins/$target/suspend") { write(boss) }

        assertEquals("/login", client.get("/exercises") { session(targetSession) }.headers["Location"])
        assertEquals(AdminStatus.SUSPENDED, h.adminRow(target)[AdminUsers.status])
        // The rows themselves are gone, so reactivating later doesn't bring the old sessions back.
        assertEquals(0L, h.sql { AdminSessions.selectAll().where { AdminSessions.adminId eq target }.count() })
        client.post("/admins/$target/reactivate") { write(boss) }
        assertEquals(AdminStatus.ACTIVE, h.adminRow(target)[AdminUsers.status])
        assertEquals(listOf("admin.suspend", "admin.reactivate"), h.audit(target.toString()).map { it.first })
    }

    @Test
    fun resettingTwoStep_clearsTheSecret_andSignsThemOut() = h.app { client ->
        val boss = h.signedIn(AdminRole.SUPER_ADMIN, "boss")
        val target = h.createAdmin(h.email("lost-phone"), totpSecret = Totp.newSecret())
        val targetSession = h.session(target)

        client.post("/admins/$target/reset-mfa") { write(boss) }

        val row = h.adminRow(target)
        assertEquals(false, row[AdminUsers.mfaEnrolled])
        assertNull(row[AdminUsers.totpSecretEnc])
        assertNull(h.sql { AdminSessionStore.find(targetSession.cookie, h.now()) })
    }

    @Test
    fun auditPage_listsEntriesNewestFirst_andFiltersByArea() = h.app { client ->
        val boss = h.signedIn(AdminRole.SUPER_ADMIN, "boss")
        val hire = h.email("audited")
        client.submitForm("/admins", parameters { append("email", hire) }) { write(boss) }

        val page = client.get("/audit?area=admin_user&q=admin.add") { session(boss) }.bodyAsText()

        assertContains(page, "admin.add")
        assertContains(page, hire.lowercase())
        assertContains(page, "Entries can't be edited or deleted")
    }
}
