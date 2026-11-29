// s-companion "Coach personas" (/companion): the persona presets ("coach styles") users pick from (name, prompt,
// the sample line the setup screen shows) and the chat limits. Every admin can look; only super admins get the
// forms, and the write routes refuse anyone else with 403 (Application.kt). A prompt change bumps the persona's
// version. Forms post with htmx: a refusal (422 invalid, 409 stale) is swapped into the result box, success reloads
// the page.
package app.yeahbuddy.server.admin

import io.ktor.server.application.ApplicationCall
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
import kotlinx.html.id
import kotlinx.html.input
import kotlinx.html.label
import kotlinx.html.p
import kotlinx.html.span
import kotlinx.html.table
import kotlinx.html.tbody
import kotlinx.html.td
import kotlinx.html.textArea
import kotlinx.html.th
import kotlinx.html.thead
import kotlinx.html.tr

fun Route.companionReadRoutes(service: CompanionService) {
    get("/companion") {
        val saved = call.request.queryParameters["saved"] != null
        call.companionPage(service.personas(), service.limits(), call.canEditCoach(), saved)
    }
    get("/companion/personas/{id}") {
        val persona = call.uuidParam()?.let { service.persona(it) } ?: return@get call.notFound()
        call.personaPage(persona, call.canEditCoach())
    }
}

fun Route.companionWriteRoutes(service: CompanionService) {
    post("/companion/personas/{id}") {
        val id = call.uuidParam() ?: return@post call.notFound()
        val form = call.receiveParameters()
        call.rejections { service.savePersona(call.actor(), id, CompanionForms.persona(form)) } ?: return@post
        call.sendTo("/companion?saved=1")
    }
    post("/companion/settings") {
        val form = call.receiveParameters()
        call.rejections { service.saveLimits(call.actor(), CompanionForms.limits(form)) } ?: return@post
        call.sendTo("/companion?saved=1")
    }
}

private fun ApplicationCall.canEditCoach() = admin.role == AdminRole.SUPER_ADMIN

private suspend fun ApplicationCall.companionPage(
    personas: List<PersonaView>,
    limits: ChatLimitsView,
    canEdit: Boolean,
    saved: Boolean,
) {
    respondAdmin(Area.COMPANION, "Coach personas", listOf("AI", "Coach personas")) {
        div("ph") {
            div {
                div("pt") { +"Coach personas" }
                p("pp") { +INTRO }
            }
        }
        flash(if (saved) "Saved. The next message uses it." else null)
        div("row aicols") {
            div("col f1") { personasPanel(personas) }
            div("col") { limitsPanel(limits, canEdit) }
        }
    }
}

private fun FlowContent.personasPanel(personas: List<PersonaView>) {
    div("pnl") {
        div("pnl-h") { div("ht") { +"Personas" } }
        table("t") {
            thead { tr { listOf("Persona", "Key", "Version", "State").forEach { th { +it } } } }
            tbody {
                personas.forEach { persona ->
                    tr {
                        td {
                            a("/companion/personas/${persona.id}", classes = "nm") { +persona.name }
                            span("sub") { +persona.description }
                        }
                        td { span("mono") { +persona.key } }
                        td { +"v${persona.version}" }
                        td {
                            span(if (persona.active) "bdg" else "bdg mute") {
                                +if (persona.active) "Active" else "Hidden"
                            }
                        }
                    }
                }
            }
        }
        div("pnl-f") { +"The prompt is added after the app's safety rules, which always win." }
    }
}

private fun FlowContent.limitsPanel(limits: ChatLimitsView, canEdit: Boolean) {
    div("pnl") {
        id = "limits"
        div("pnl-h") {
            div("ht") { +"Chat limits" }
            if (!canEdit) span("bdg mute") { +"Super admin to change" }
        }
        if (!canEdit) {
            div("pnl-b") {
                p { +"${limits.messagesPerMinute} messages a minute per user" }
                p { +"${limits.maxModelCalls} model calls per message" }
                p { +"${limits.historyMessages} earlier messages sent as context" }
            }
            return@div
        }
        form(classes = "pnl-b g") {
            attributes["hx-post"] = "/companion/settings"
            attributes["hx-target"] = "#limits-result"
            attributes["aria-label"] = "Chat limits"
            div { id = "limits-result" }
            input(InputType.hidden, name = "updated_at") { value = limits.updatedAt.toString() }
            numberField("messages_per_minute", "Messages per minute (1–60)", limits.messagesPerMinute)
            numberField("max_model_calls", "Model calls per message (1–6)", limits.maxModelCalls)
            numberField("history_messages", "History messages (0–50)", limits.historyMessages)
            reasonField()
            div("row jb ac") {
                span("cap") { +"Applies to the next message." }
                button(classes = "btn pri sm") { +"Save limits" }
            }
        }
    }
}

private suspend fun ApplicationCall.personaPage(persona: PersonaView, canEdit: Boolean) {
    respondAdmin(Area.COMPANION, persona.name, listOf("AI", "Coach personas", persona.name)) {
        div("ph") {
            div {
                div("pt") { +persona.name }
                p("pp") {
                    +"Key ${persona.key} · version ${persona.version}. "
                    +"Saving a new prompt makes version ${persona.version + 1}."
                }
            }
        }
        div("pnl") {
            form(classes = "pnl-b g") {
                attributes["aria-label"] = "Persona ${persona.name}"
                if (canEdit) {
                    attributes["hx-post"] = "/companion/personas/${persona.id}"
                    attributes["hx-target"] = "#persona-result"
                }
                div { id = "persona-result" }
                input(InputType.hidden, name = "updated_at") { value = persona.updatedAt.toString() }
                textField("name", "Name", persona.name, required = true)
                textField("description", "Description", persona.description, required = true)
                promptField(persona.systemPrompt, canEdit)
                textField("sample_line", "Sample line", persona.sampleLine, required = true)
                label("row ac gap8") {
                    input(InputType.checkBox, name = "active") { checked = persona.active }
                    +"Active (users can pick it)"
                }
                if (canEdit) {
                    reasonField()
                    div("row jb ac") {
                        a("/companion", classes = "btn sm") { +"Back" }
                        button(classes = "btn pri sm") { +"Save persona" }
                    }
                } else {
                    p("cap") { +"Only a super admin can change personas." }
                }
            }
        }
    }
}

private fun FlowContent.promptField(prompt: String, canEdit: Boolean) {
    label("fld") {
        span("fl") { +"Prompt (max ${CompanionForms.PROMPT_MAX} characters)" }
        textArea(rows = "8", classes = "in") {
            name = "system_prompt"
            attributes["maxlength"] = CompanionForms.PROMPT_MAX.toString()
            if (!canEdit) readonly = true
            +prompt
        }
    }
}

private fun FlowContent.numberField(name: String, title: String, current: Int) {
    label("fld") {
        span("fl") { +title }
        input(InputType.number, name = name, classes = "in sm") { value = current.toString() }
    }
}

private fun FlowContent.reasonField() {
    label("fld") {
        span("fl") { +"Reason (optional)" }
        input(InputType.text, name = "reason", classes = "in sm")
    }
}

private const val INTRO =
    "What users pick when they create their coach, and the chat limits. Changes apply to the next message."
