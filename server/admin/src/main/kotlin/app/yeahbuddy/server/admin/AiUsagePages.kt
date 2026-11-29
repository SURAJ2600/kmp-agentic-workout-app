// s-usage "AI usage" (/ai/usage), read-only for every admin: today's stats (UTC), filters (task, model, result, UTC
// date range) as a plain GET form, and the log newest first with "Load older" (keyset). The page says outright that
// prompt and reply text are never stored. Credits stay hidden until M08 charges them.
package app.yeahbuddy.server.admin

import app.yeahbuddy.server.ai.AiTask
import io.ktor.server.application.ApplicationCall
import kotlinx.html.FlowContent
import kotlinx.html.FormMethod
import kotlinx.html.InputType
import kotlinx.html.TBODY
import kotlinx.html.a
import kotlinx.html.button
import kotlinx.html.div
import kotlinx.html.form
import kotlinx.html.input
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
import java.math.BigDecimal
import java.math.RoundingMode
import java.net.URLEncoder
import java.text.NumberFormat
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID

internal suspend fun ApplicationCall.aiUsagePage(usage: AiUsageService) {
    val filter = usageFilter()
    val rows = usage.page(filter)
    val stats = usage.today()
    val models = usage.models()
    respondAdmin(Area.AI_USAGE, "AI usage") {
        div("ph") {
            div {
                div("pt") { +"AI usage" }
                p("pp") { +"Every AI call with tokens, cost and latency. Prompt and reply text are never stored here." }
            }
        }
        statsPanel(stats)
        usageFilters(filter, models)
        usageTable(rows, filter)
    }
}

private fun ApplicationCall.usageFilter(): UsageFilter {
    val q = request.queryParameters
    fun date(name: String) = q[name]?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
    val beforeAt = q["before_at"]?.let { runCatching { OffsetDateTime.parse(it) }.getOrNull() }
    val beforeId = q["before_id"]?.let { runCatching { UUID.fromString(it) }.getOrNull() }
    return UsageFilter(
        task = AiTask.entries.firstOrNull { it.wire == q["task"] },
        model = q["model"]?.takeIf(ModelIds::isValid),
        result = UsageResult.of(q["result"]),
        from = date("from"),
        to = date("to"),
        before = if (beforeAt != null && beforeId != null) UsageCursor(beforeAt, beforeId) else null,
    )
}

private fun FlowContent.statsPanel(stats: UsageStats) {
    div("pnl stats") {
        attributes["aria-label"] = "Today, UTC"
        stat("Calls today", count(stats.calls)) {
            +stats.callsByTask.entries.sortedByDescending { it.value }
                .joinToString(" · ") { "${pretty(it.key).lowercase()} ${count(it.value)}" }
                .ifEmpty { "UTC day" }
        }
        stat("Cost today", Usd.format(stats.costMicros, 2)) { +"incl. the OpenRouter fee" }
        stat("Latency p50 / p95", latency(stats)) { +"chat only" }
        stat("Fallback rate", fallbackRate(stats)) {
            +"${count(stats.fallbacks)} calls"
            stats.lastFallbackAt?.let { +" · last at ${it.withOffsetSameInstant(ZoneOffset.UTC).format(CLOCK)}" }
        }
    }
}

private fun FlowContent.stat(title: String, value: String, caption: FlowContent.() -> Unit) {
    div {
        div("kl") { +title }
        div("numS") { +value }
        span("cap") { caption() }
    }
}

private fun latency(stats: UsageStats): String {
    val p50 = stats.p50Ms ?: return "—"
    return "${seconds(p50)} / ${seconds(stats.p95Ms ?: p50)}"
}

private fun seconds(ms: Double): String =
    BigDecimal(ms).movePointLeft(MS_TO_S).setScale(1, RoundingMode.HALF_UP).toPlainString() + " s"

private fun fallbackRate(stats: UsageStats): String {
    if (stats.firstAttempts == 0L) return "—"
    val percent = BigDecimal(stats.fallbacks * PERCENT)
        .divide(BigDecimal(stats.firstAttempts), 1, RoundingMode.HALF_UP)
    return "${percent.toPlainString()} %"
}

private fun FlowContent.usageFilters(filter: UsageFilter, models: List<String>) {
    form(action = "/ai/usage", method = FormMethod.get, classes = "fbar") {
        choice("task", "Task", filter.task?.wire, AiTask.entries.map { it.wire to pretty(it.wire) })
        choice("model", "Model", filter.model, models.map { it to it })
        choice("result", "Result", filter.result?.wire, UsageResult.entries.map { it.wire to it.label })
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

private fun FlowContent.choice(name: String, title: String, current: String?, options: List<Pair<String, String>>) {
    select("in sm") {
        this.name = name
        attributes["aria-label"] = title
        option {
            value = ""
            +"$title: Any"
        }
        options.forEach { (wire, text) ->
            option {
                value = wire
                selected = wire == current
                +text
            }
        }
    }
}

private fun FlowContent.usageTable(rows: List<UsageRow>, filter: UsageFilter) {
    div("pnl") {
        table("t cmp") {
            thead {
                tr {
                    listOf("Time UTC", "User", "Task", "Model").forEach { th { +it } }
                    listOf("In tokens", "Cached", "Out tokens", "Cost", "Latency ms").forEach {
                        th(classes = "r") { +it }
                    }
                    th { +"Result" }
                }
            }
            tbody { rows.forEach { usageRow(it) } }
        }
        if (rows.isEmpty()) {
            div("empty") {
                p("ht4") { +if (filter == UsageFilter()) "No AI calls yet" else "No calls match" }
                p { +"Each AI call adds one row per model attempt: numbers only, never the text." }
            }
        }
        div("pager") {
            span("grow") { +"Times are UTC. Rows can't be edited or deleted." }
            if (rows.size == AiUsageService.PAGE) a(olderUrl(filter, rows.last()), classes = "btn sm") { +"Load older" }
        }
    }
}

private fun TBODY.usageRow(row: UsageRow) {
    tr {
        td { span("when") { +row.at.withOffsetSameInstant(ZoneOffset.UTC).format(TIME) } }
        td { span("uid") { +maskUser(row.userId) } }
        td { +pretty(row.task) }
        td { span("mono") { +row.model } }
        td("r") { +count(row.inputTokens.toLong()) }
        td("r") { +cachedShare(row) }
        td("r") { +count(row.outputTokens.toLong()) }
        td("r") { +Usd.format(row.costMicros, COST_PLACES) }
        td("r") { +(row.latencyMs?.let { count(it.toLong()) } ?: "—") }
        td { resultBadge(row) }
    }
}

private fun FlowContent.resultBadge(row: UsageRow) {
    val label = resultLabel(row)
    val cls = when {
        label == "ok" -> "bdg"
        label.startsWith("error") -> "bdg err"
        else -> "bdg warn"
    }
    span(cls) { +label }
}

private fun olderUrl(filter: UsageFilter, last: UsageRow): String {
    fun enc(value: String) = URLEncoder.encode(value, Charsets.UTF_8)
    val params = listOfNotNull(
        filter.task?.let { "task=${it.wire}" },
        filter.model?.let { "model=${enc(it)}" },
        filter.result?.let { "result=${it.wire}" },
        filter.from?.let { "from=$it" },
        filter.to?.let { "to=$it" },
        "before_at=${enc(last.at.toString())}",
        "before_id=${last.id}",
    )
    return "/ai/usage?" + params.joinToString("&")
}

private fun count(value: Long): String = NumberFormat.getIntegerInstance(Locale.US).format(value)

private const val PERCENT = 100L
private const val MS_TO_S = 3
private const val COST_PLACES = 4
private val TIME = DateTimeFormatter.ofPattern("d MMM HH:mm:ss")
private val CLOCK = DateTimeFormatter.ofPattern("HH:mm")
