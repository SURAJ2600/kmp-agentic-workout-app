// First run: nobody can sign in to add the first admin, so the service makes ADMIN_BOOTSTRAP_EMAIL a super admin at
// start-up, but ONLY while no active super admin exists. After that the variable does nothing (it can't be used to
// take over a running panel), and admins are managed on the Admins page.
package app.yeahbuddy.server.admin

import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.update
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import kotlin.uuid.toJavaUuid

/** True if [email] was made (or turned back into) the super admin. */
suspend fun bootstrapSuperAdmin(db: AdminDb, email: String?): Boolean {
    val wanted = email?.trim()?.lowercase()?.ifEmpty { null }
    val hasSuperAdmin = db.read {
        AdminUsers.selectAll()
            .where { (AdminUsers.role eq AdminRole.SUPER_ADMIN.db) and (AdminUsers.status eq AdminStatus.ACTIVE) }
            .any()
    }
    if (wanted == null || hasSuperAdmin) return false
    db.adminAction(Actor(null, null), "admin.bootstrap", "admin_user", wanted) { entry ->
        val now = db.now()
        val existing = AdminUsers.selectAll().where { AdminUsers.email eq wanted }.firstOrNull()
        if (existing == null) {
            AdminUsers.insert {
                it[id] = newId()
                it[AdminUsers.email] = wanted
                it[role] = AdminRole.SUPER_ADMIN.db
                it[status] = AdminStatus.ACTIVE
                it[mfaEnrolled] = false
                it[mfaFailedCount] = 0
                it[createdAt] = now
                it[updatedAt] = now
            }
        } else {
            AdminUsers.update({ AdminUsers.email eq wanted }) {
                it[role] = AdminRole.SUPER_ADMIN.db
                it[status] = AdminStatus.ACTIVE
                it[updatedAt] = now
            }
        }
        entry.reason = "ADMIN_BOOTSTRAP_EMAIL at start-up (no active super admin)"
    }
    return true
}

/** UUIDv7: time-ordered ids generated in Kotlin (DB design). */
@OptIn(ExperimentalUuidApi::class)
fun newId(): java.util.UUID = Uuid.generateV7().toJavaUuid()
