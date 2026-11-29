// s-audit: the audit log, read-only for everyone (no row actions; the table itself refuses UPDATE/DELETE, V007).
// Filters: admin, area (entity type), free text (action or entity id), date range (UTC). Newest first, 50 per page,
// "Older" pages by id (keyset), so paging stays fast however big the log gets.
package app.yeahbuddy.server.admin

import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import kotlinx.html.FlowContent
import kotlinx.html.FormMethod
import kotlinx.html.InputType
import kotlinx.html.a
import kotlinx.html.button
import kotlinx.html.div
import kotlinx.html.form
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
import kotlinx.serialization.json.JsonObject
import org.jetbrains.exposed.v1.core.JoinType
import org.jetbrains.exposed.v1.core.Op
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.greaterEq
import org.jetbrains.exposed.v1.core.less
import org.jetbrains.exposed.v1.core.like
import org.jetbrains.exposed.v1.core.lowerCase
import org.jetbrains.exposed.v1.core.or
import org.jetbrains.exposed.v1.jdbc.select
import org.jetbrains.exposed.v1.jdbc.selectAll
import java.net.URLEncoder
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.UUID

data class AuditFilter(
    val adminId: UUID? = null,
    val area: String? = null,
    val text: String? = null,
    val from: LocalDate? = null,
    val to: LocalDate? = null,
    val before: Long? = null,
)

data class AuditRow(
    val id: Long,
    val at: OffsetDateTime,
    val admin: String?,
    val action: String,
    val entityType: String,
    val entityId: String?,
    val before: JsonObject?,
    val after: JsonObject?,
    val reason: String?,
)

class AuditService(private val ctx: AdminContext) {

    suspend fun page(filter: AuditFilter, size: Int = PAGE): List<AuditRow> = ctx.db.read {
        var op: Op<Boolean> = Op.TRUE
        filter.adminId?.let { op = op and (AuditLog.adminId eq it) }
        filter.area?.let { op = op and (AuditLog.entityType eq it) }
        filter.text?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }?.let { t ->
            val like = containsPattern(t)
            op = op and ((AuditLog.action like like) or (AuditLog.entityId.lowerCase() like like))
        }
        filter.from?.let { op = op and (AuditLog.createdAt greaterEq it.atStartOfDay().atOffset(ZoneOffset.UTC)) }
        filter.to?.let { op = op and (AuditLog.createdAt less it.plusDays(1).atStartOfDay().atOffset(ZoneOffset.UTC)) }
        filter.before?.let { op = op and (AuditLog.id less it) }
        AuditLog.join(AdminUsers, JoinType.LEFT, AuditLog.adminId, AdminUsers.id)
            .selectAll()
            .where { op }
            .orderBy(AuditLog.id to SortOrder.DESC)
            .limit(size)
            .map {
                AuditRow(
                    id = it[AuditLog.id],
                    at = it[AuditLog.createdAt],
                    admin = it.getOrNull(AdminUsers.email),
                    action = it[AuditLog.action],
                    entityType = it[AuditLog.entityType],
                    entityId = it[AuditLog.entityId],
                    before = it[AuditLog.before],
                    after = it[AuditLog.after],
                    reason = it[AuditLog.reason],
                )
            }
    }

    suspend fun admins(): List<Pair<UUID, String>> = ctx.db.read {
        AdminUsers.select(AdminUsers.id, AdminUsers.email).orderBy(AdminUsers.email to SortOrder.ASC)
            .map { it[AdminUsers.id] to it[AdminUsers.email] }
    }

    suspend fun areas(): List<String> = ctx.db.read {
        AuditLog.select(AuditLog.entityType).withDistinct().map { it[AuditLog.entityType] }.sorted()
    }

    companion object {
        const val PAGE = 50
    }
}

fun Route.auditRoutes(audit: AuditService) {
    get("/audit") {
        val q = call.request.queryParameters
        val filter = AuditFilter(
            adminId = q["admin"]?.let { runCatching { UUID.fromString(it) }.getOrNull() },
            area = q["area"]?.ifBlank { null },
            text = q["q"],
            from = q["from"]?.let { runCatching { LocalDate.parse(it) }.getOrNull() },
            to = q["to"]?.let { runCatching { LocalDate.parse(it) }.getOrNull() },
            before = q["before"]?.toLongOrNull(),
        )
        val rows = audit.page(filter)
        val admins = audit.admins()
        val areas = audit.areas()
        call.respondAdmin(Area.AUDIT, "Audit log") {
            div("ph") {
                div {
                    div("pt") { +"Audit log" }
                    p("pp") {
                        +(
                            "Every change, sign-in and failed sign-in, with who, when, before and after, and the " +
                                "reason. Read-only for everyone."
                            )
                    }
                }
                div("pa") { span("bdg mute") { +"Read-only" } }
            }
            auditFilters(filter, admins, areas)
            auditTable(rows, filter)
        }
    }
}

private fun FlowContent.auditFilters(filter: AuditFilter, admins: List<Pair<UUID, String>>, areas: List<String>) {
    form(action = "/audit", method = FormMethod.get, classes = "fbar") {
        select("in sm") {
            name = "admin"
            attributes["aria-label"] = "Admin"
            option {
                value = ""
                +"Admin: Anyone"
            }
            admins.forEach { (id, email) ->
                option {
                    value = id.toString()
                    selected = id == filter.adminId
                    +email
                }
            }
        }
        select("in sm") {
            name = "area"
            attributes["aria-label"] = "Area"
            option {
                value = ""
                +"Area: Any"
            }
            areas.forEach { area ->
                option {
                    value = area
                    selected = area == filter.area
                    +pretty(area)
                }
            }
        }
        label("srch") {
            input(InputType.search, name = "q") {
                placeholder = "Search changes"
                attributes["aria-label"] = "Search changes"
                value = filter.text.orEmpty()
            }
        }
        input(InputType.date, name = "from", classes = "in sm") {
            attributes["aria-label"] = "From (UTC)"
            value = filter.from?.toString().orEmpty()
        }
        input(InputType.date, name = "to", classes = "in sm") {
            attributes["aria-label"] = "To (UTC)"
            value = filter.to?.toString().orEmpty()
        }
        button(classes = "btn sm") { +"Filter" }
    }
}

private fun FlowContent.auditTable(rows: List<AuditRow>, filter: AuditFilter) {
    div("pnl") {
        table("t cmp") {
            thead {
                tr {
                    listOf("Time UTC", "Admin", "Area", "What changed", "Before → after", "Reason").forEach {
                        th { +it }
                    }
                }
            }
            tbody {
                rows.forEach { row ->
                    tr(if (row.action == "sign_in.failed" && row.admin == null) "flag" else null) {
                        td { span("when") { +row.at.withOffsetSameInstant(ZoneOffset.UTC).format(TIME) } }
                        td { span("nm") { +(row.admin ?: "—") } }
                        td { +pretty(row.entityType) }
                        td("wrap") {
                            +row.action
                            row.entityId?.let { span("sub uid") { +it } }
                        }
                        td("wrap diff") { span("mono") { +diff(row.before, row.after) } }
                        td("wrap") { span("mut") { +(row.reason ?: "") } }
                    }
                }
            }
        }
        if (rows.isEmpty()) div("empty") { p("ht4") { +"No entries match" } }
        div("pager") {
            span("grow") { +"Entries can't be edited or deleted, including by super admins." }
            if (rows.size == AuditService.PAGE) {
                a(olderUrl(filter, rows.last().id), classes = "btn sm") { +"Older" }
            }
        }
    }
}

/** Changed keys as "key: before → after", values shortened, so long JSON stays readable. */
private fun diff(before: JsonObject?, after: JsonObject?): String {
    val keys = (before?.keys.orEmpty() + after?.keys.orEmpty()).distinct()
    return keys.joinToString("; ") { key ->
        val old = before?.get(key)?.toString()?.take(VALUE_MAX)
        val new = after?.get(key)?.toString()?.take(VALUE_MAX)
        if (old == null) "$key: $new" else "$key: $old → $new"
    }
}

private fun olderUrl(filter: AuditFilter, beforeId: Long): String {
    fun enc(value: String) = URLEncoder.encode(value, Charsets.UTF_8)
    val params = listOfNotNull(
        filter.adminId?.let { "admin=$it" },
        filter.area?.let { "area=${enc(it)}" },
        filter.text?.takeIf { it.isNotBlank() }?.let { "q=${enc(it)}" },
        filter.from?.let { "from=$it" },
        filter.to?.let { "to=$it" },
        "before=$beforeId",
    )
    return "/audit?" + params.joinToString("&")
}

private val TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
private const val VALUE_MAX = 120
