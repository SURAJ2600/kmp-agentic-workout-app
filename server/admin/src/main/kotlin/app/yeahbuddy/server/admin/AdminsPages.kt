// s-admins (super admins only): the team table, "Add an admin" (decision 5: by email + role, no emailed invite until
// M15; the person signs in with that Google account and sets up 2FA), change role, suspend / reactivate, reset 2FA.
// Rules: at least one ACTIVE super admin must remain (the last one can't be demoted or suspended); suspending or
// resetting 2FA ends that admin's sessions at once. Every change is audited with before/after.
package app.yeahbuddy.server.admin

import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.receiveParameters
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import kotlinx.html.FlowContent
import kotlinx.html.InputType
import kotlinx.html.button
import kotlinx.html.div
import kotlinx.html.form
import kotlinx.html.id
import kotlinx.html.input
import kotlinx.html.label
import kotlinx.html.option
import kotlinx.html.p
import kotlinx.html.select
import kotlinx.html.span
import kotlinx.html.table
import kotlinx.html.tbody
import kotlinx.html.td
import kotlinx.html.th
import kotlinx.html.thead
import kotlinx.html.tr
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.neq
import org.jetbrains.exposed.v1.jdbc.JdbcTransaction
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.update
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.UUID

data class TeamMember(
    val id: UUID,
    val email: String,
    val role: AdminRole,
    val status: String,
    val mfaEnrolled: Boolean,
    val lastSignInAt: OffsetDateTime?,
)

class AdminsService(private val ctx: AdminContext) {

    suspend fun team(): List<TeamMember> = ctx.db.read {
        AdminUsers.selectAll().orderBy(AdminUsers.email to SortOrder.ASC).map { it.toMember() }
    }

    suspend fun add(actor: Actor, email: String, role: AdminRole): UUID {
        val clean = email.trim().lowercase()
        if (!EMAIL.matches(clean)) throw EditRejected(false, listOf("Enter a work email address."))
        val id = newId()
        return ctx.db.adminAction(actor, "admin.add", "admin_user", id.toString()) { entry ->
            if (AdminUsers.selectAll().where { AdminUsers.email eq clean }.any()) {
                throw EditRejected(true, listOf("$clean is already on the team."))
            }
            val now = ctx.db.now()
            AdminUsers.insert {
                it[AdminUsers.id] = id
                it[AdminUsers.email] = clean
                it[AdminUsers.role] = role.db
                it[status] = AdminStatus.ACTIVE
                it[mfaEnrolled] = false
                it[mfaFailedCount] = 0
                it[invitedBy] = actor.adminId
                it[createdAt] = now
                it[updatedAt] = now
            }
            entry.after = buildJsonObject {
                put("email", clean)
                put("role", role.db)
            }
            id
        }
    }

    suspend fun setRole(actor: Actor, id: UUID, role: AdminRole) = change(actor, id, "admin.role") { member, entry ->
        if (member.role == role) return@change
        if (member.role == AdminRole.SUPER_ADMIN) requireAnotherSuperAdmin(id)
        AdminUsers.update({ AdminUsers.id eq id }) {
            it[AdminUsers.role] = role.db
            it[updatedAt] = ctx.db.now()
        }
        entry.before = buildJsonObject { put("role", member.role.db) }
        entry.after = buildJsonObject { put("role", role.db) }
    }

    suspend fun setSuspended(actor: Actor, id: UUID, suspended: Boolean) =
        change(actor, id, if (suspended) "admin.suspend" else "admin.reactivate") { member, entry ->
            val next = if (suspended) AdminStatus.SUSPENDED else AdminStatus.ACTIVE
            if (member.status == next) return@change
            if (suspended && member.role == AdminRole.SUPER_ADMIN) requireAnotherSuperAdmin(id)
            AdminUsers.update({ AdminUsers.id eq id }) {
                it[status] = next
                it[updatedAt] = ctx.db.now()
            }
            if (suspended) AdminSessionStore.deleteAllFor(id) // signed out everywhere, now
            entry.before = buildJsonObject { put("status", member.status) }
            entry.after = buildJsonObject { put("status", next) }
        }

    /** Lost phone: 2FA starts over at their next sign-in (new secret, new QR). Their sessions end now. */
    suspend fun resetMfa(actor: Actor, id: UUID) = change(actor, id, "admin.mfa_reset") { member, entry ->
        AdminUsers.update({ AdminUsers.id eq id }) {
            it[mfaEnrolled] = false
            it[totpSecretEnc] = null
            it[totpLastStep] = null
            it[mfaFailedCount] = 0
            it[mfaLockedUntil] = null
            it[updatedAt] = ctx.db.now()
        }
        AdminSessionStore.deleteAllFor(id)
        entry.before = buildJsonObject { put("mfa_enrolled", member.mfaEnrolled) }
        entry.after = buildJsonObject { put("mfa_enrolled", false) }
    }

    private suspend fun change(
        actor: Actor,
        id: UUID,
        action: String,
        block: JdbcTransaction.(TeamMember, AuditEntry) -> Unit,
    ) = ctx.db.adminAction(actor, action, "admin_user", id.toString()) { entry ->
        // Lock every super admin row: two "demote" clicks at once can't both see "there is another one".
        AdminUsers.selectAll().where { AdminUsers.role eq AdminRole.SUPER_ADMIN.db }.forUpdate().toList()
        val member = AdminUsers.selectAll().where { AdminUsers.id eq id }.forUpdate().firstOrNull()?.toMember()
            ?: throw EditRejected(true, listOf("This admin no longer exists."))
        block(member, entry)
    }

    private fun requireAnotherSuperAdmin(id: UUID) {
        val others = AdminUsers.selectAll().where {
            (AdminUsers.role eq AdminRole.SUPER_ADMIN.db) and (AdminUsers.status eq AdminStatus.ACTIVE) and
                (AdminUsers.id neq id)
        }.count()
        if (others == 0L) {
            throw EditRejected(true, listOf("At least one active super admin must remain. Promote someone else first."))
        }
    }

    private fun ResultRow.toMember() = TeamMember(
        id = this[AdminUsers.id],
        email = this[AdminUsers.email],
        role = AdminRole.of(this[AdminUsers.role]),
        status = this[AdminUsers.status],
        mfaEnrolled = this[AdminUsers.mfaEnrolled],
        lastSignInAt = this[AdminUsers.lastSignInAt],
    )

    private companion object {
        val EMAIL = Regex("[a-z0-9._%+-]+@[a-z0-9.-]+\\.[a-z]{2,}")
    }
}

fun Route.adminsRoutes(admins: AdminsService) {
    get("/admins") { call.adminsPage(admins.team()) }

    post("/admins") {
        val form = call.receiveParameters()
        val role = AdminRole.entries.firstOrNull { it.db == form["role"] } ?: AdminRole.ADMIN
        call.rejections { admins.add(call.actor(), form["email"].orEmpty(), role) } ?: return@post
        call.sendTo("/admins")
    }

    post("/admins/{id}/role") {
        val id = call.uuidParam() ?: return@post call.notFound()
        val wanted = call.receiveParameters()["role"]
        val role = AdminRole.entries.firstOrNull { it.db == wanted } ?: return@post call.notFound()
        call.rejections { admins.setRole(call.actor(), id, role) } ?: return@post
        call.sendTo("/admins")
    }

    post("/admins/{id}/suspend") {
        val id = call.uuidParam() ?: return@post call.notFound()
        call.rejections { admins.setSuspended(call.actor(), id, suspended = true) } ?: return@post
        call.sendTo("/admins")
    }

    post("/admins/{id}/reactivate") {
        val id = call.uuidParam() ?: return@post call.notFound()
        call.rejections { admins.setSuspended(call.actor(), id, suspended = false) } ?: return@post
        call.sendTo("/admins")
    }

    post("/admins/{id}/reset-mfa") {
        val id = call.uuidParam() ?: return@post call.notFound()
        call.rejections { admins.resetMfa(call.actor(), id) } ?: return@post
        call.sendTo("/admins")
    }
}

private suspend fun ApplicationCall.adminsPage(team: List<TeamMember>) {
    val me = admin
    respondAdmin(Area.ADMINS, "Admins and roles") {
        div("ph") {
            div {
                div("pt") { +"Admins and roles" }
                p("pp") { +ADMINS_INTRO }
            }
        }
        div("row") {
            div("col f1") {
                div { id = "admins-result" }
                teamTable(team, me.adminId)
                if (team.count { it.role == AdminRole.SUPER_ADMIN && it.status == AdminStatus.ACTIVE } == 1) {
                    div("banner n") { span { +LAST_SUPER_ADMIN } }
                }
            }
            div("col") {
                addAdminForm()
                rolesPanel()
            }
        }
    }
}

private fun FlowContent.teamTable(team: List<TeamMember>, me: UUID) {
    div("pnl") {
        table("t") {
            thead { tr { listOf("Admin", "Role", "Two-step", "Last sign-in", "Status", "").forEach { th { +it } } } }
            tbody {
                team.forEach { member ->
                    tr {
                        td {
                            div("row ac gap8") {
                                span("av") { +member.email.take(2).uppercase() }
                                span {
                                    span("nm") { +member.email }
                                    if (member.id == me) span("sub") { +"you" }
                                }
                            }
                        }
                        td { roleSelect(member) }
                        td {
                            if (member.mfaEnrolled) span("bdg") { +"Authenticator" } else span("ter") { +"Not set up" }
                        }
                        td {
                            span("when") {
                                +(member.lastSignInAt?.withOffsetSameInstant(ZoneOffset.UTC)?.format(WHEN) ?: "—")
                            }
                        }
                        val active = member.status == AdminStatus.ACTIVE
                        td { span(if (active) "bdg" else "bdg mute") { +pretty(member.status) } }
                        td("r") {
                            div("row gap4") {
                                actionButton(
                                    member.id,
                                    if (active) "suspend" else "reactivate",
                                    if (active) "Suspend" else "Reactivate",
                                )
                                if (member.mfaEnrolled) actionButton(member.id, "reset-mfa", "Reset 2FA")
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun FlowContent.roleSelect(member: TeamMember) {
    form {
        attributes["hx-post"] = "/admins/${member.id}/role"
        attributes["hx-trigger"] = "change"
        attributes["hx-target"] = "#admins-result"
        select("in sm") {
            name = "role"
            attributes["aria-label"] = "Role of ${member.email}"
            AdminRole.entries.forEach { role ->
                option {
                    value = role.db
                    selected = role == member.role
                    +role.label
                }
            }
        }
    }
}

private fun FlowContent.actionButton(id: UUID, action: String, text: String) {
    button(classes = if (action == "suspend") "btn dng sm" else "btn ghost sm") {
        attributes["hx-post"] = "/admins/$id/$action"
        attributes["hx-target"] = "#admins-result"
        attributes["hx-confirm"] = "$text this admin?"
        +text
    }
}

private fun FlowContent.addAdminForm() {
    div("pnl") {
        div("pnl-h") { div("ht") { +"Add an admin" } }
        form(classes = "pnl-b g") {
            attributes["hx-post"] = "/admins"
            attributes["hx-target"] = "#admins-result"
            label("fld") {
                span("fl") { +"Work email" }
                input(InputType.email, name = "email", classes = "in") {
                    placeholder = "name@yeahbuddy.app"
                    required = true
                }
            }
            div("fld") {
                span("fl") { +"Role" }
                AdminRole.entries.forEach { role ->
                    label("row ac gap8") {
                        input(InputType.radio, name = "role") {
                            value = role.db
                            checked = role == AdminRole.ADMIN
                        }
                        +role.label
                    }
                }
            }
            div("row jb ac") {
                span("cap") { +"They sign in with this Google account and set up two-step first." }
                button(classes = "btn pri") { +"Add admin" }
            }
        }
    }
}

private fun FlowContent.rolesPanel() {
    div("pnl") {
        div("pnl-h") { div("ht") { +"Roles" } }
        table("t cmp") {
            thead { tr { listOf("Can do", "Super admin", "Admin").forEach { th { +it } } } }
            tbody {
                listOf(
                    Triple("Exercises, programs, publish", true, true),
                    Triple("Audit log (read-only)", true, true),
                    Triple("Admins and roles", true, false),
                ).forEach { (what, superAdmin, admin) ->
                    tr {
                        td { +what }
                        td { +if (superAdmin) "Yes" else "—" }
                        td { +if (admin) "Yes" else "—" }
                    }
                }
            }
        }
    }
}

private const val ADMINS_INTRO =
    "Named staff accounts only. Super admins can suspend anyone instantly; there must always be at least one."
private const val LAST_SUPER_ADMIN =
    "The only active super admin can't be demoted or suspended. Promote someone else first."
private val WHEN = DateTimeFormatter.ofPattern("d MMM, HH:mm")
