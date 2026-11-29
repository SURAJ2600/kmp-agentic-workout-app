// s-reports "Reported replies" (/companion/reports): the replies users flagged (reason + optional comment), newest
// first, open ones by default. Any admin works the queue: "View reply" shows the ONE reported coach reply (through
// companion.reported_reply, audited on every view; it is a POST so a link preview or prefetch can't trigger it), and
// "Reviewed" / "Actioned" close a report. The user's own message is never shown (plan M10 D24). Ids are masked.
package app.yeahbuddy.server.admin

import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.receiveParameters
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import kotlinx.html.FlowContent
import kotlinx.html.TBODY
import kotlinx.html.a
import kotlinx.html.button
import kotlinx.html.div
import kotlinx.html.id
import kotlinx.html.p
import kotlinx.html.span
import kotlinx.html.table
import kotlinx.html.tbody
import kotlinx.html.td
import kotlinx.html.th
import kotlinx.html.thead
import kotlinx.html.tr
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

fun Route.reportRoutes(service: CompanionService) {
    get("/companion/reports") {
        val status = call.request.queryParameters["status"]
        val filter = when (status) {
            ALL -> null
            in CompanionService.REVIEW_STATUSES -> status
            else -> OPEN
        }
        call.reportsPage(service.reports(filter), filter ?: ALL)
    }
    post("/companion/reports/{id}/reply") {
        val id = call.uuidParam() ?: return@post call.notFound()
        val lookup = service.viewReply(call.actor(), id) ?: return@post call.notFound()
        call.respondFragment { replyBox(lookup) }
    }
    post("/companion/reports/{id}/review") {
        val id = call.uuidParam() ?: return@post call.notFound()
        val status = call.receiveParameters()["status"]
        if (status !in REVIEWED) {
            return@post call.respondFragment(HttpStatusCode.UnprocessableEntity) {
                div("flash err") { +"Pick Reviewed or Actioned." }
            }
        }
        call.rejections { service.review(call.actor(), id, status!!) } ?: return@post
        call.sendTo("/companion/reports")
    }
}

private suspend fun ApplicationCall.reportsPage(reports: List<ReportView>, filter: String) {
    respondAdmin(Area.REPORTS, "Reported replies", listOf("AI", "Reported replies")) {
        div("ph") {
            div {
                div("pt") { +"Reported replies" }
                p("pp") { +"Coach replies users flagged. Viewing a reply is logged in the audit log." }
            }
        }
        div("fbar") {
            (listOf(OPEN) + REVIEWED + ALL).forEach { status ->
                a("/companion/reports?status=$status", classes = if (status == filter) "btn sm pri" else "btn sm") {
                    if (status == filter) attributes["aria-current"] = "page"
                    +pretty(status)
                }
            }
        }
        div("pnl") {
            table("t") {
                thead {
                    tr { listOf("Reported UTC", "User", "Reason", "Comment", "Status", "").forEach { th { +it } } }
                }
                tbody { reports.forEach { reportRow(it) } }
            }
            if (reports.isEmpty()) {
                div("empty") { p("ht4") { +if (filter == OPEN) "No open reports" else "No reports here" } }
            }
        }
    }
}

private fun TBODY.reportRow(report: ReportView) {
    tr {
        attributes["data-report"] = report.id.toString()
        td { span("when") { +report.createdAt.withOffsetSameInstant(ZoneOffset.UTC).format(TIME) } }
        td { span("uid") { +maskUser(report.userId) } }
        td { span("bdg warn") { +pretty(report.reason) } }
        td { +(report.comment ?: "—") }
        td { span(if (report.status == OPEN) "bdg err" else "bdg mute") { +pretty(report.status) } }
        td {
            div("row gap8") {
                button(classes = "btn sm") {
                    attributes["hx-post"] = "/companion/reports/${report.id}/reply"
                    attributes["hx-target"] = "#reply-${report.id}"
                    +"View reply"
                }
                REVIEWED.forEach { status ->
                    button(classes = "btn ghost sm") {
                        attributes["hx-post"] = "/companion/reports/${report.id}/review"
                        attributes["hx-vals"] = """{"status":"$status"}"""
                        attributes["hx-target"] = "#reply-${report.id}"
                        +pretty(status)
                    }
                }
            }
            div { id = "reply-${report.id}" }
        }
    }
}

private fun FlowContent.replyBox(lookup: ReplyLookup) {
    val reply = lookup.reply
    div("pnl-b") {
        attributes["data-testid"] = "reported-reply"
        if (reply == null) {
            p("cap") { +"This report is not about a coach reply, so there is nothing to show." }
            return@div
        }
        // Plain text, escaped by kotlinx.html: the reply can't add markup to the panel.
        reply.content.lines().forEach { p { +it } }
        p("cap") {
            +"Sent ${reply.createdAt.withOffsetSameInstant(ZoneOffset.UTC).format(TIME)} UTC"
            reply.personaVersion?.let { +" · persona version $it" }
        }
    }
}

private const val OPEN = "open"
private const val ALL = "all"
private val REVIEWED = listOf("reviewed", "actioned")
private val TIME = DateTimeFormatter.ofPattern("d MMM HH:mm")
