// "Publish catalog vN · k changes": the review page and the button. Publish runs CatalogPublisher inside the admin's
// own transaction (publishInCurrentTransaction) so the `catalog.publish` audit row commits with the new version.
package app.yeahbuddy.server.admin

import app.yeahbuddy.server.catalog.CatalogPublisher
import app.yeahbuddy.server.catalog.CatalogVersions
import app.yeahbuddy.server.catalog.Exercises
import app.yeahbuddy.server.catalog.Programs
import app.yeahbuddy.server.catalog.PublishResult
import app.yeahbuddy.server.catalog.RowStatus
import io.ktor.server.request.receiveParameters
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import kotlinx.html.FlowContent
import kotlinx.html.InputType
import kotlinx.html.a
import kotlinx.html.button
import kotlinx.html.div
import kotlinx.html.form
import kotlinx.html.input
import kotlinx.html.label
import kotlinx.html.p
import kotlinx.html.span
import kotlinx.html.table
import kotlinx.html.tbody
import kotlinx.html.td
import kotlinx.html.th
import kotlinx.html.thead
import kotlinx.html.tr
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.jetbrains.exposed.v1.core.isNotNull
import org.jetbrains.exposed.v1.core.max
import org.jetbrains.exposed.v1.jdbc.JdbcTransaction
import org.jetbrains.exposed.v1.jdbc.select
import java.util.UUID

data class PendingChange(val kind: String, val id: UUID, val name: String, val status: String, val fields: Set<String>)

data class PublishSummary(val latestVersion: Long, val pending: List<PendingChange>) {
    val nextVersion: Long get() = latestVersion + 1
    val changes: Int get() = pending.size
}

class PublishService(private val ctx: AdminContext) {
    private val publisher = CatalogPublisher(ctx.db.exposed)

    suspend fun summary(): PublishSummary = ctx.db.read { PublishSummary(latestVersion(), pendingChanges()) }

    /** Publishes every waiting change as the next catalog version, audited in the same transaction. */
    suspend fun publish(actor: Actor, note: String?): PublishResult =
        ctx.db.adminAction(actor, "catalog.publish", "catalog") { entry ->
            val changes = pendingChanges()
            if (changes.isEmpty()) throw EditRejected(true, listOf("Nothing to publish."))
            val result = publisher.publishInCurrentTransaction(actor.adminId, note?.ifBlank { null }, ctx.db.now())
            entry.entityId = "v${result.version}"
            entry.reason = note?.ifBlank { null }
            entry.after = buildJsonObject {
                put("version", result.version)
                put("exercises", result.exercises)
                put("programs", result.programs)
            }
            result
        }

    private fun JdbcTransaction.latestVersion(): Long {
        val newest = CatalogVersions.version.max()
        return CatalogVersions.select(newest).single()[newest] ?: 0
    }

    /** What the next Publish ships: rows with pending edits (a draft only once marked Published/Hidden). */
    private fun pendingChanges(): List<PendingChange> {
        fun ships(status: String, pending: JsonObject) = status != RowStatus.DRAFT || pending.containsKey("status")
        val exercises = Exercises.select(Exercises.id, Exercises.name, Exercises.status, Exercises.pending)
            .where { Exercises.pending.isNotNull() }
            .filter { ships(it[Exercises.status], it[Exercises.pending]!!) }
            .map { row ->
                val pending = row[Exercises.pending]!!
                PendingChange(
                    "Exercise",
                    row[Exercises.id],
                    pending["name"]?.jsonPrimitive?.content ?: row[Exercises.name],
                    row[Exercises.status],
                    pending.keys,
                )
            }
        val programs = Programs.select(Programs.id, Programs.name, Programs.status, Programs.pending)
            .where { Programs.pending.isNotNull() }
            .filter { ships(it[Programs.status], it[Programs.pending]!!) }
            .map { row ->
                val pending = row[Programs.pending]!!
                PendingChange(
                    "Program",
                    row[Programs.id],
                    pending["name"]?.jsonPrimitive?.content ?: row[Programs.name],
                    row[Programs.status],
                    pending.keys,
                )
            }
        return (exercises + programs).sortedBy { it.name.lowercase() }
    }
}

fun Route.publishRoutes(publish: PublishService) {
    get("/publish") {
        val summary = publish.summary()
        call.respondAdmin(Area.EXERCISES, "Publish catalog", listOf("Content", "Publish")) {
            div("ph") {
                div {
                    div("pt") { +"Publish catalog v${summary.nextVersion}" }
                    p("pp") {
                        +(
                            "These changes reach every phone on its next refresh. Drafts that aren't marked " +
                                "Published stay drafts."
                            )
                    }
                }
            }
            changesTable(summary)
            if (summary.changes > 0) {
                form(classes = "pnl") {
                    attributes["hx-post"] = "/publish"
                    attributes["hx-target"] = "#publish-result"
                    div("pnl-b g") {
                        label("fld") {
                            span("fl") { +"Note" }
                            input(InputType.text, name = "note", classes = "in") {
                                placeholder = "What changed, for the audit log (optional)"
                            }
                        }
                        div { attributes["id"] = "publish-result" }
                        div("row ac gap8") {
                            a("/exercises", classes = "btn ghost sm") { +"Back" }
                            span("f1")
                            button(classes = "btn pri") {
                                attributes["id"] = "publish-now"
                                +"Publish catalog v${summary.nextVersion} · ${changes(summary.changes)}"
                            }
                        }
                    }
                }
            }
        }
    }

    post("/publish") {
        val note = call.receiveParameters()["note"]?.trim()?.take(NOTE_MAX)
        val result = call.rejections { publish.publish(call.actor(), note) } ?: return@post
        call.sendTo("/exercises?published=${result.version}")
    }
}

private fun FlowContent.changesTable(summary: PublishSummary) {
    div("pnl") {
        if (summary.pending.isEmpty()) {
            div("empty") {
                p("ht4") { +"Nothing to publish" }
                p { +"Every saved change is already live." }
            }
            return@div
        }
        table("t") {
            thead { tr { listOf("Type", "Name", "Status", "What changed").forEach { th { +it } } } }
            tbody {
                summary.pending.forEach { change ->
                    tr {
                        td { +change.kind }
                        td {
                            val path = if (change.kind == "Exercise") "exercises" else "programs"
                            a("/$path/${change.id}", classes = "nm") { +change.name }
                        }
                        td { statusBadge(change.status) }
                        td("wrap") {
                            span("mut") {
                                val fields = change.fields.joinToString { pretty(it) }
                                +if (change.status == RowStatus.DRAFT) "New" else fields
                            }
                        }
                    }
                }
            }
        }
    }
}

/** "1 change" / "3 changes". */
fun changes(count: Int) = "$count change${if (count == 1) "" else "s"}"

private const val NOTE_MAX = 300
