// s-companion data (M10 S10): the coach personas and chat limits (companion.persona_presets / settings, V012) and the
// reported-replies queue (companion.message_reports). Every admin reads; persona and limit edits are super admin only
// (Application.kt). Each write is ONE adminAction: the change + its audit row together, with a row lock and an
// updated_at check, so two admins saving at once get a 409 instead of a lost edit.
// Chat text is health data: app_admin has NO rights on chat_messages. The one way to read a reply is the
// SECURITY DEFINER function companion.reported_reply(report_id): the reported ASSISTANT reply of that report only,
// and every view writes an audit row (companion.report.view). The audit row never holds the reply text.
package app.yeahbuddy.server.admin

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.jetbrains.exposed.v1.core.JoinType
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.Table
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.java.UUIDColumnType
import org.jetbrains.exposed.v1.core.java.javaUUID
import org.jetbrains.exposed.v1.core.neq
import org.jetbrains.exposed.v1.core.statements.StatementType
import org.jetbrains.exposed.v1.javatime.timestampWithTimeZone
import org.jetbrains.exposed.v1.jdbc.JdbcTransaction
import org.jetbrains.exposed.v1.jdbc.select
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.update
import java.time.OffsetDateTime
import java.util.UUID

/** companion.persona_presets as the admin sees it (V012, V015 coach styles). */
object PersonaRows : Table("companion.persona_presets") {
    val id = javaUUID("id")
    val key = text("key")
    val name = text("name")
    val description = text("description")
    val systemPrompt = text("system_prompt")
    val sampleLine = text("sample_line") // the setup preview; sample_lines (M10) is no longer read
    val position = short("position") // the apps' list order
    val active = bool("active")
    val version = integer("version")
    val updatedBy = javaUUID("updated_by").nullable()
    val updatedAt = timestampWithTimeZone("updated_at")

    override val primaryKey = PrimaryKey(id)
}

/** companion.settings: one row (id = true). */
object CompanionSettingsRows : Table("companion.settings") {
    val id = bool("id")
    val messagesPerMinute = integer("messages_per_minute")
    val maxModelCalls = integer("max_model_calls")
    val historyMessages = integer("history_messages")
    val updatedBy = javaUUID("updated_by").nullable()
    val updatedAt = timestampWithTimeZone("updated_at")

    override val primaryKey = PrimaryKey(id)
}

/** companion.message_reports: app_admin may SELECT and change only the review columns. */
object ReportRows : Table("companion.message_reports") {
    val id = javaUUID("id")
    val userId = text("user_id")
    val reason = text("reason")
    val comment = text("comment").nullable()
    val reviewStatus = text("review_status")
    val reviewedBy = javaUUID("reviewed_by").nullable()
    val reviewedAt = timestampWithTimeZone("reviewed_at").nullable()
    val createdAt = timestampWithTimeZone("created_at")
    val updatedAt = timestampWithTimeZone("updated_at")

    override val primaryKey = PrimaryKey(id)
}

/** identity.users, only what the reports queue needs: a `deleting` account's reports are hidden (M17 C2). */
object ReporterStatus : Table("identity.users") {
    val id = text("id")
    val status = text("status")

    override val primaryKey = PrimaryKey(id)
}

data class PersonaView(
    val id: UUID,
    val key: String,
    val name: String,
    val description: String,
    val systemPrompt: String,
    val sampleLine: String,
    val active: Boolean,
    val version: Int,
    val updatedAt: OffsetDateTime,
)

data class ChatLimitsView(
    val messagesPerMinute: Int,
    val maxModelCalls: Int,
    val historyMessages: Int,
    val updatedAt: OffsetDateTime,
)

data class ReportView(
    val id: UUID,
    val userId: String,
    val reason: String,
    val comment: String?,
    val status: String,
    val createdAt: OffsetDateTime,
)

/** The reported assistant reply; [content] is the stored text (health data: shown, never logged or audited). */
data class ReportedReply(val content: String, val createdAt: OffsetDateTime, val personaVersion: Int?)

/** A view of one report: [reply] is null when the report is not about a coach reply (nothing may be shown). */
data class ReplyLookup(val report: ReportView, val reply: ReportedReply?)

class CompanionService(private val ctx: AdminContext) {

    suspend fun personas(): List<PersonaView> = ctx.db.read {
        PersonaRows.selectAll().orderBy(PersonaRows.position to SortOrder.ASC).map { it.toPersona() }
    }

    suspend fun persona(id: UUID): PersonaView? = ctx.db.read {
        PersonaRows.selectAll().where { PersonaRows.id eq id }.singleOrNull()?.toPersona()
    }

    suspend fun limits(): ChatLimitsView = ctx.db.read { CompanionSettingsRows.selectAll().single().toLimits() }

    /** A prompt change bumps `version` (replies record the version they were written with). */
    suspend fun savePersona(actor: Actor, id: UUID, form: PersonaForm) =
        ctx.db.adminAction(actor, "companion.persona.update", "persona_preset", id.toString()) { entry ->
            val current = PersonaRows.selectAll().where { PersonaRows.id eq id }.forUpdate().singleOrNull()
                ?.toPersona() ?: throw EditRejected(true, listOf("That persona is gone. Reload."))
            fresh(current.updatedAt, form.expectedUpdatedAt)
            if (!form.active && current.active) requireAnotherActive(id)
            val version = if (form.systemPrompt != current.systemPrompt) current.version + 1 else current.version
            PersonaRows.update({ PersonaRows.id eq id }) {
                it[name] = form.name
                it[description] = form.description
                it[systemPrompt] = form.systemPrompt
                it[sampleLine] = form.sampleLine
                it[active] = form.active
                it[PersonaRows.version] = version
                it[updatedBy] = actor.adminId
                it[updatedAt] = ctx.db.nextStamp(current.updatedAt)
            }
            entry.before = current.toJson()
            entry.after = current.copy(
                name = form.name,
                description = form.description,
                systemPrompt = form.systemPrompt,
                sampleLine = form.sampleLine,
                active = form.active,
                version = version,
            ).toJson()
            entry.reason = form.reason
        }

    suspend fun saveLimits(actor: Actor, form: ChatLimitsForm) =
        ctx.db.adminAction(actor, "companion.settings.update", "companion_settings", "chat") { entry ->
            val current = CompanionSettingsRows.selectAll().forUpdate().single().toLimits()
            fresh(current.updatedAt, form.expectedUpdatedAt)
            CompanionSettingsRows.update({ CompanionSettingsRows.id eq true }) {
                it[messagesPerMinute] = form.messagesPerMinute
                it[maxModelCalls] = form.maxModelCalls
                it[historyMessages] = form.historyMessages
                it[updatedBy] = actor.adminId
                it[updatedAt] = ctx.db.nextStamp(current.updatedAt)
            }
            entry.before = current.toJson()
            entry.after =
                ChatLimitsView(form.messagesPerMinute, form.maxModelCalls, form.historyMessages, current.updatedAt)
                    .toJson()
            entry.reason = form.reason
        }

    /** Newest first; [status] null = every status. */
    suspend fun reports(status: String?, limit: Int = PAGE): List<ReportView> = ctx.db.read {
        visibleReports()
            .where { status?.let { s -> visible and (ReportRows.reviewStatus eq s) } ?: visible }
            .orderBy(ReportRows.createdAt to SortOrder.DESC, ReportRows.id to SortOrder.DESC)
            .limit(limit)
            .map { it.toReport() }
    }

    /** "View reply": null when there is no such report (nothing audited); otherwise one audit row per view. */
    suspend fun viewReply(actor: Actor, reportId: UUID): ReplyLookup? {
        val report = ctx.db.read { findReport(reportId) } ?: return null
        return ctx.db.adminAction(actor, "companion.report.view", "message_report", reportId.toString()) {
            ReplyLookup(report, reportedReply(reportId))
        }
    }

    /** Marks a report reviewed or actioned (any admin: the moderation queue's job). */
    suspend fun review(actor: Actor, reportId: UUID, status: String) =
        ctx.db.adminAction(actor, "companion.report.review", "message_report", reportId.toString()) { entry ->
            val current = ReportRows.selectAll().where { ReportRows.id eq reportId }.forUpdate().singleOrNull()
                ?.toReport() ?: throw EditRejected(true, listOf("That report is gone. Reload."))
            val now = ctx.db.now()
            ReportRows.update({ ReportRows.id eq reportId }) {
                it[reviewStatus] = status
                it[reviewedBy] = actor.adminId
                it[reviewedAt] = now
                it[updatedAt] = now
            }
            entry.before = buildJsonObject { put("review_status", current.status) }
            entry.after = buildJsonObject { put("review_status", status) }
        }

    private fun JdbcTransaction.findReport(id: UUID) =
        visibleReports().where { visible and (ReportRows.id eq id) }.singleOrNull()?.toReport()

    /** Reports joined to their user; filter with [visible] (a deleting user's data is hidden from every read). */
    private fun visibleReports() =
        ReportRows.join(ReporterStatus, JoinType.INNER, ReportRows.userId, ReporterStatus.id).select(ReportRows.columns)

    /** The ONLY read of chat text in the admin service (see the file comment). */
    private fun JdbcTransaction.reportedReply(reportId: UUID): ReportedReply? =
        exec(REPORTED_REPLY, listOf(UUIDColumnType() to reportId), StatementType.SELECT) { rs ->
            if (!rs.next()) {
                null
            } else {
                ReportedReply(
                    content = rs.getString("content"),
                    createdAt = rs.getObject("created_at", OffsetDateTime::class.java),
                    personaVersion = rs.getObject("persona_version") as Int?,
                )
            }
        }

    private fun JdbcTransaction.requireAnotherActive(id: UUID) {
        val others = PersonaRows.selectAll().where { (PersonaRows.active eq true) and (PersonaRows.id neq id) }.count()
        if (others == 0L) throw EditRejected(false, listOf("Keep at least one persona active: new users pick one."))
    }

    private fun fresh(actual: OffsetDateTime, expected: OffsetDateTime?) {
        if (expected == null || expected.toInstant() != actual.toInstant()) {
            throw EditRejected(true, listOf("Someone saved this after you opened the page. Reload to see it."))
        }
    }

    companion object {
        const val PAGE = 50
        val REVIEW_STATUSES = listOf("open", "reviewed", "actioned")

        private val visible get() = ReporterStatus.status neq "deleting"

        private const val REPORTED_REPLY =
            "SELECT content, created_at, persona_version FROM companion.reported_reply(?)"

        private fun ResultRow.toPersona() = PersonaView(
            id = this[PersonaRows.id],
            key = this[PersonaRows.key],
            name = this[PersonaRows.name],
            description = this[PersonaRows.description],
            systemPrompt = this[PersonaRows.systemPrompt],
            sampleLine = this[PersonaRows.sampleLine],
            active = this[PersonaRows.active],
            version = this[PersonaRows.version],
            updatedAt = this[PersonaRows.updatedAt],
        )

        private fun ResultRow.toLimits() = ChatLimitsView(
            messagesPerMinute = this[CompanionSettingsRows.messagesPerMinute],
            maxModelCalls = this[CompanionSettingsRows.maxModelCalls],
            historyMessages = this[CompanionSettingsRows.historyMessages],
            updatedAt = this[CompanionSettingsRows.updatedAt],
        )

        private fun ResultRow.toReport() = ReportView(
            id = this[ReportRows.id],
            userId = this[ReportRows.userId],
            reason = this[ReportRows.reason],
            comment = this[ReportRows.comment],
            status = this[ReportRows.reviewStatus],
            createdAt = this[ReportRows.createdAt],
        )

        private fun PersonaView.toJson(): JsonObject = buildJsonObject {
            put("name", name)
            put("description", description)
            put("system_prompt", systemPrompt)
            put("sample_line", sampleLine)
            put("active", active)
            put("version", version)
        }

        private fun ChatLimitsView.toJson(): JsonObject = buildJsonObject {
            put("messages_per_minute", messagesPerMinute)
            put("max_model_calls", maxModelCalls)
            put("history_messages", historyMessages)
        }
    }
}
