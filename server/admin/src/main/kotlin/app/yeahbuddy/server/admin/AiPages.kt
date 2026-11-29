// s-ai "Models and kill switches" (/ai/models): routes per task, model prices, kill switches, spend guard. Every admin
// can look; only super admins see the forms (and the routes below refuse anyone else with 403 anyway). Forms post
// with htmx: a refusal (422 invalid, 409 stale) is swapped into the panel's result box, success reloads the page.
// Kill switches send the TARGET state (off=true|false), never "toggle", and ask to confirm first (hx-confirm).
package app.yeahbuddy.server.admin

import app.yeahbuddy.server.ai.AiTask
import app.yeahbuddy.server.ai.SwitchKeys
import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.receiveParameters
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import kotlinx.html.FlowContent
import kotlinx.html.InputType
import kotlinx.html.TBODY
import kotlinx.html.button
import kotlinx.html.details
import kotlinx.html.div
import kotlinx.html.form
import kotlinx.html.i
import kotlinx.html.id
import kotlinx.html.input
import kotlinx.html.label
import kotlinx.html.option
import kotlinx.html.p
import kotlinx.html.progress
import kotlinx.html.select
import kotlinx.html.span
import kotlinx.html.summary
import kotlinx.html.table
import kotlinx.html.tbody
import kotlinx.html.td
import kotlinx.html.th
import kotlinx.html.thead
import kotlinx.html.tr
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

fun Route.aiReadRoutes(ai: AiService, usage: AiUsageService) {
    get("/ai/models") {
        val q = call.request.queryParameters
        val message = when {
            q["refreshed"] != null -> "Updated ${q["refreshed"]?.toIntOrNull() ?: 0} prices from OpenRouter."
            q["saved"] != null -> "Saved. The next AI call uses it."
            else -> null
        }
        call.aiModelsPage(ai.overview(), call.admin.role == AdminRole.SUPER_ADMIN, message)
    }
    get("/ai/usage") { call.aiUsagePage(usage) }
}

fun Route.aiWriteRoutes(ai: AiService) {
    post("/ai/routes/{task}") {
        val task = AiTask.entries.firstOrNull { it.wire == call.parameters["task"] } ?: return@post call.notFound()
        val form = call.receiveParameters()
        call.rejections { ai.saveRoute(call.actor(), task, AiForms.route(form)) } ?: return@post
        call.sendTo("/ai/models?saved=1")
    }
    post("/ai/prices") {
        val form = call.receiveParameters()
        call.rejections { ai.savePrice(call.actor(), AiForms.price(form)) } ?: return@post
        call.sendTo("/ai/models?saved=1")
    }
    // Model ids contain "/", so the model travels in the form, not in the path.
    post("/ai/prices/delete") {
        val model = call.receiveParameters()["model"].orEmpty()
        call.rejections { ai.deletePrice(call.actor(), model) } ?: return@post
        call.sendTo("/ai/models?saved=1")
    }
    post("/ai/prices/refresh") {
        val count = call.rejections { ai.refreshFromFeed(call.actor()) } ?: return@post
        call.sendTo("/ai/models?refreshed=$count")
    }
    // {key...}: a model switch key has a "/" in it (model:google/gemini-3-flash).
    post("/ai/switches/{key...}") {
        val key = call.parameters.getAll("key").orEmpty().joinToString("/")
        val form = call.receiveParameters()
        call.rejections { ai.setSwitch(call.actor(), AiForms.switch(key, form)) } ?: return@post
        call.sendTo("/ai/models?saved=1")
    }
    post("/ai/spend") {
        val form = call.receiveParameters()
        call.rejections { ai.setSpend(call.actor(), AiForms.spend(form)) } ?: return@post
        call.sendTo("/ai/models?saved=1")
    }
}

private suspend fun ApplicationCall.aiModelsPage(overview: AiOverview, canEdit: Boolean, message: String?) {
    respondAdmin(Area.AI_MODELS, "Models and kill switches", listOf("AI", "Models and kill switches")) {
        div("ph") {
            div {
                div("pt") { +"Models and kill switches" }
                p("pp") { +MODELS_INTRO }
            }
            if (canEdit) div("pa") { refreshButton() }
        }
        flash(message)
        div("row aicols") {
            div("col f1") {
                routesPanel(overview, canEdit)
                pricesPanel(overview, canEdit)
            }
            div("col") {
                switchesPanel(overview, canEdit)
                spendPanel(overview.spend, canEdit)
            }
        }
    }
}

// ---- routes ----

private fun FlowContent.routesPanel(overview: AiOverview, canEdit: Boolean) {
    div("pnl") {
        id = "routes"
        div("pnl-h") {
            div("ht") { +"Routes per task" }
            span("bdg mute") { +"Super admin to change" }
        }
        table("t") {
            thead { tr { listOf("Task", "Primary model", "Fallback", "Max / call", "State").forEach { th { +it } } } }
            tbody { AiTask.entries.forEach { routeRow(it, overview.routes[it]) } }
        }
        if (canEdit) {
            div("pnl-b g redits") {
                div { id = "route-result" }
                AiTask.entries.forEach { routeEditor(it, overview.routes[it], overview.prices.map(PriceView::model)) }
            }
        }
        div("pnl-f") { +"Fallback retries once on error or timeout; both attempts are logged." }
    }
}

private fun TBODY.routeRow(task: AiTask, route: RouteView?) {
    tr {
        attributes["data-task"] = task.wire
        td {
            span("nm") { +task.label }
            span("sub") { +task.hint }
        }
        td("mw") { modelCell(route?.primary) }
        td("mw") { modelCell(route?.fallback) }
        td("r") { +(route?.let { Usd.format(it.maxCostMicros, COST_PLACES) } ?: "—") }
        td {
            when {
                route == null -> span("ter") { +"Not set" }
                else -> onOff(route.enabled)
            }
        }
    }
}

private fun FlowContent.modelCell(model: String?) {
    if (model == null) span("ter") { +"—" } else span("mono") { +model }
}

private fun FlowContent.onOff(on: Boolean) {
    div("row ac gap8") {
        span(if (on) "tg on" else "tg") {
            attributes["aria-hidden"] = "true"
            i {}
        }
        +if (on) "On" else "Off"
    }
}

private fun FlowContent.routeEditor(task: AiTask, route: RouteView?, models: List<String>) {
    details("redit") {
        summary { +"Edit · ${task.label}" }
        form(classes = "g") {
            attributes["hx-post"] = "/ai/routes/${task.wire}"
            attributes["hx-target"] = "#route-result"
            attributes["aria-label"] = "${task.label} route"
            input(InputType.hidden, name = "updated_at") { value = route?.updatedAt?.toString().orEmpty() }
            div("grid2") {
                modelSelect("primary_model", "Primary model", models, route?.primary, allowNone = false)
                modelSelect("fallback_model", "Fallback", models, route?.fallback, allowNone = true)
                field("max_output_tokens", "Max output tokens", route?.maxOutputTokens?.toString() ?: "1024")
                field("max_cost_usd", "Max $ per call", route?.let { Usd.plain(it.maxCostMicros, COST_PLACES) } ?: "")
            }
            label("row ac gap8") {
                input(InputType.checkBox, name = "enabled") { checked = route?.enabled ?: true }
                +"Enabled"
            }
            field("reason", "Reason (optional)", "")
            div("row jb ac") {
                span("cap") { +"Applies to the next call." }
                button(classes = "btn pri sm") { +"Save route" }
            }
        }
    }
}

private fun FlowContent.modelSelect(
    name: String,
    title: String,
    models: List<String>,
    current: String?,
    allowNone: Boolean,
) {
    label("fld") {
        span("fl") { +title }
        select("in sm mono") {
            this.name = name
            attributes["aria-label"] = title // else the option texts become part of its name
            if (allowNone || current == null) {
                option {
                    value = ""
                    selected = current == null
                    +if (allowNone) "None" else "Pick a model"
                }
            }
            models.forEach { model ->
                option {
                    value = model
                    selected = model == current
                    +model
                }
            }
        }
    }
}

private fun FlowContent.field(name: String, title: String, current: String, hint: String? = null) {
    label("fld") {
        span("fl") { +title }
        input(InputType.text, name = name, classes = "in sm") {
            value = current
            hint?.let { placeholder = it }
        }
    }
}

// ---- prices ----

private fun FlowContent.refreshButton() {
    button(classes = "btn sm") {
        attributes["hx-post"] = "/ai/prices/refresh"
        attributes["hx-target"] = "#price-result"
        +"Refresh prices from OpenRouter"
    }
}

private fun FlowContent.pricesPanel(overview: AiOverview, canEdit: Boolean) {
    div("pnl") {
        id = "prices"
        div("pnl-h") {
            div("ht") { +"Model prices" }
            span("cap") { +"US dollars per million tokens" }
        }
        div { id = "price-result" }
        table("t cmp") {
            thead {
                tr {
                    listOf("Model", "Input $ / M", "Output $ / M", "Source", "Updated", "Used by").forEach {
                        th(classes = if (it.contains("$")) "r" else null) { +it }
                    }
                }
            }
            tbody { overview.prices.forEach { priceRow(it, overview.usedBy[it.model].orEmpty(), canEdit) } }
        }
        if (overview.prices.isEmpty()) div("empty") { p("ht4") { +"No prices yet. Add the models you route to." } }
        if (canEdit) priceForm()
    }
}

private fun TBODY.priceRow(price: PriceView, usedBy: List<String>, canEdit: Boolean) {
    tr {
        td("mw") { span("mono") { +price.model } }
        td("r") { +Usd.plain(price.inputMicrosPerMtok, 2) }
        td("r") { +Usd.plain(price.outputMicrosPerMtok, 2) }
        td { span("bdg mute") { +if (price.source == "manual") "Manual" else "OpenRouter" } }
        td { span("when") { +price.updatedAt.withOffsetSameInstant(ZoneOffset.UTC).format(WHEN) } }
        td("wrap") {
            if (usedBy.isNotEmpty()) {
                +usedBy.joinToString()
            } else if (!canEdit) {
                span("ter") { +"—" }
            } else {
                form {
                    attributes["hx-post"] = "/ai/prices/delete"
                    attributes["hx-target"] = "#price-result"
                    attributes["hx-confirm"] = "Delete the price of ${price.model}?"
                    input(InputType.hidden, name = "model") { value = price.model }
                    button(classes = "btn ghost sm") { +"Delete" }
                }
            }
        }
    }
}

private fun FlowContent.priceForm() {
    form(classes = "pnl-b g") {
        attributes["hx-post"] = "/ai/prices"
        attributes["hx-target"] = "#price-result"
        attributes["aria-label"] = "Add or change a price"
        div("grid3") {
            field("model", "Model id", "")
            field("input_usd", "Input $ / M tokens", "")
            field("output_usd", "Output $ / M tokens", "")
        }
        div("row jb ac") {
            span("cap") { +"Typed prices are marked Manual; Refresh only updates models already listed here." }
            button(classes = "btn pri sm") { +"Save price" }
        }
    }
}

// ---- kill switches ----

private fun FlowContent.switchesPanel(overview: AiOverview, canEdit: Boolean) {
    div("pnl") {
        id = "switches"
        div("pnl-h") {
            div("ht") { +"Kill switches" }
            span("bdg dark") { +"Super admin" }
        }
        div { id = "switch-result" }
        div { overview.switches.forEach { switchRow(it, overview, canEdit) } }
        div("pnl-f") { +"Each switch asks to confirm. Takes effect on the next AI call." }
    }
}

private fun FlowContent.switchRow(switch: SwitchView, overview: AiOverview, canEdit: Boolean) {
    val (title, hint) = switchText(switch.key, overview)
    div("swr") {
        attributes["data-key"] = switch.key
        span("f1") {
            span("nm") { +title }
            span("sub") { +(if (switch.off) "Off: ${switch.reason ?: "no reason given"}" else hint) }
        }
        onOff(!switch.off)
        when {
            !canEdit -> Unit

            switch.off -> switchForm(switch, title)

            // Turning off needs a reason: the box opens only when asked, so the list stays one line per switch.
            else -> details("swd") {
                summary("btn ghost sm") { +"Turn off…" }
                switchForm(switch, title)
            }
        }
    }
}

private fun FlowContent.switchForm(switch: SwitchView, title: String) {
    form(classes = "swf") {
        attributes["hx-post"] = "/ai/switches/${switch.key}"
        attributes["hx-target"] = "#switch-result"
        attributes["aria-label"] = title
        attributes["hx-confirm"] = if (switch.off) "Turn $title back on?" else "Turn off $title? $PAUSED_NOTE"
        input(InputType.hidden, name = "off") { value = (!switch.off).toString() }
        if (!switch.off) {
            input(InputType.text, name = "reason", classes = "in sm") {
                placeholder = "Reason"
                attributes["aria-label"] = "Reason for turning off $title"
                maxLength = AiLimits.MAX_REASON.toString()
            }
        }
        button(classes = if (switch.off) "btn sm" else "btn dng sm") { +if (switch.off) "Turn on" else "Turn off" }
    }
}

private fun switchText(key: String, overview: AiOverview): Pair<String, String> {
    val task = AiTask.entries.firstOrNull { SwitchKeys.task(it) == key }
    return when {
        key == SwitchKeys.ALL -> "All AI" to "Every AI task, background jobs too"

        key == SwitchKeys.COMPANION -> "Whole companion" to "Users see “The companion is taking a short break”"

        task != null -> task.label to "${overview.callsToday[task.wire] ?: 0} calls today"

        else -> {
            val model = key.removePrefix(SwitchKeys.MODEL_PREFIX)
            "Model: $model" to "Its tasks use their fallback"
        }
    }
}

// ---- spend guard ----

private fun FlowContent.spendPanel(spend: SpendView, canEdit: Boolean) {
    div("pnl") {
        id = "spend"
        div("pnl-h") { div("ht") { +"Spend guard" } }
        div("pnl-b g") {
            val used = spend.spentMicros + spend.reservedMicros
            div("row ac gap12") {
                span("numS") { +Usd.format(spend.spentMicros, 2) }
                span("cap") {
                    +"of ${Usd.format(spend.softMicros, 2)} today · "
                    +(spend.hardMicros?.let { "chat stops at ${Usd.format(it, 2)}" } ?: "chat never stops")
                }
            }
            progress("meter") {
                max = spend.softMicros.toString()
                value = minOf(used, spend.softMicros).toString()
                attributes["aria-label"] = "Spent today against the soft limit"
            }
            div("cap") { +"Held for calls in progress: ${Usd.format(spend.reservedMicros, RESERVED_PLACES)} · UTC day" }
            div("cap") { +"Background tasks pause at the soft limit; the hard limit stops chat too." }
        }
        if (canEdit) spendForm(spend)
    }
}

private fun FlowContent.spendForm(spend: SpendView) {
    form(classes = "pnl-b g") {
        attributes["hx-post"] = "/ai/spend"
        attributes["hx-target"] = "#spend-result"
        attributes["aria-label"] = "Daily limits"
        div { id = "spend-result" }
        div("grid2") {
            field("soft_limit_usd", "Soft limit $ / day", Usd.plain(spend.softMicros, 2))
            val hard = spend.hardMicros?.let { Usd.plain(it, 2) }.orEmpty()
            field("hard_limit_usd", "Hard limit $ / day", hard, hint = "none: chat never stops")
        }
        field("reason", "Reason (optional)", "")
        div("row jb ac") {
            span("cap") { +"Takes effect on the next call." }
            button(classes = "btn sm") { +"Save limits" }
        }
    }
}

/** Route table / switch names (design s-ai). */
val AiTask.label: String
    get() = when (this) {
        AiTask.CHAT -> "Chat reply"
        AiTask.PHOTO -> "Gym photo analysis"
        AiTask.MEMORY_UPKEEP -> "Memory upkeep"
        AiTask.PROACTIVE -> "Proactive messages"
        AiTask.REPORT_SUMMARY -> "Report summary"
    }

private val AiTask.hint: String
    get() = when (this) {
        AiTask.CHAT -> "text and voice"
        AiTask.PHOTO -> "vision"
        AiTask.MEMORY_UPKEEP -> "nightly, background"
        AiTask.PROACTIVE -> "background"
        AiTask.REPORT_SUMMARY -> "weekly report"
    }

private const val MODELS_INTRO = "Every AI call goes through OpenRouter. Pick a primary and fallback model per task, " +
    "keep prices current, and switch anything off instantly."
private const val PAUSED_NOTE = "Users see “The companion is taking a short break”."
private const val COST_PLACES = 3
private const val RESERVED_PLACES = 4
private val WHEN = DateTimeFormatter.ofPattern("d MMM, HH:mm")
