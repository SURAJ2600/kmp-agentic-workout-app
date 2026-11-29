// s-prog (programs grouped by split) and s-prog-ed (one variant's items + the program panel, siblings as tabs).
// The item table is a plain form: one row per exercise (course number, exercise, sets x reps, rest), a "remove" box,
// and empty rows to add more; the course number decides the order. No Coach note / Days per week / Copy from Gym yet.
package app.yeahbuddy.server.admin

import io.ktor.http.Parameters
import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.receiveParameters
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import kotlinx.html.FlowContent
import kotlinx.html.FormMethod
import kotlinx.html.InputType
import kotlinx.html.a
import kotlinx.html.b
import kotlinx.html.button
import kotlinx.html.div
import kotlinx.html.form
import kotlinx.html.id
import kotlinx.html.input
import kotlinx.html.label
import kotlinx.html.option
import kotlinx.html.p
import kotlinx.html.select
import kotlinx.html.small
import kotlinx.html.span
import kotlinx.html.table
import kotlinx.html.tbody
import kotlinx.html.td
import kotlinx.html.textArea
import kotlinx.html.th
import kotlinx.html.thead
import kotlinx.html.tr
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.time.OffsetDateTime
import java.util.UUID

fun Route.programRoutes(programs: ProgramService, exercises: ExerciseService) {
    get("/programs") { call.programListPage(programs) }

    post("/programs") {
        val form = call.receiveParameters()
        val id = call.rejections {
            programs.create(
                call.actor(),
                form["name"].orEmpty(),
                form["split"].orEmpty(),
                form["level"].orEmpty(),
                form["location_type"].orEmpty(),
            )
        } ?: return@post
        call.sendTo("/programs/$id")
    }

    get("/programs/{id}") {
        val id = call.uuidParam() ?: return@get call.notFound()
        val program = programs.get(id) ?: return@get call.notFound()
        call.programEditPage(program, exercises.publishedNames())
    }

    post("/programs/{id}") {
        val id = call.uuidParam() ?: return@post call.notFound()
        val form = call.receiveParameters()
        val expected = form["updated_at"]?.let { runCatching { OffsetDateTime.parse(it) }.getOrNull() }
        call.rejections { programs.save(call.actor(), id, programJson(form), programItems(form), expected) }
            ?: return@post
        call.sendTo("/programs/$id?saved=1")
    }

    post("/programs/{id}/variants") {
        val id = call.uuidParam() ?: return@post call.notFound()
        val location = call.receiveParameters()["location_type"].orEmpty()
        val created = call.rejections { programs.addVariant(call.actor(), id, location) } ?: return@post
        call.sendTo("/programs/$created")
    }
}

private suspend fun ApplicationCall.programListPage(programs: ProgramService) {
    val q = request.queryParameters
    val level = q["level"]?.takeIf { it in ProgramVocab.LEVELS }
    val status = q["status"]?.takeIf { it in Vocab.STATUSES }
    val families = programs.families(level, status)
    respondAdmin(Area.PROGRAMS, "Programs") {
        div("ph") {
            div {
                div("pt") { +"Programs" }
                p("pp") { +LIST_INTRO }
            }
            form(action = "/programs", method = FormMethod.get, classes = "pa") {
                filterSelect("level", "Level", ProgramVocab.LEVELS, level)
                filterSelect("status", "Status", Vocab.STATUSES, status)
                button(classes = "btn sm ghost") { +"Filter" }
            }
        }
        newProgramForm()
        ProgramVocab.SPLITS.forEach { split -> splitGroup(split, families.filter { it.split == split }) }
    }
}

private suspend fun ApplicationCall.programEditPage(program: ProgramEdit, choices: List<Pair<UUID, String>>) {
    val name = program.text("name")
    respondAdmin(Area.PROGRAMS, name, listOf("Content", "Programs", name)) {
        div("ph") {
            div {
                div("pt") { +name }
                p("pp") { +EDITOR_INTRO }
            }
            div("pa") { if (program.hasPending) span("bdg ink") { +"Unpublished changes" } }
        }
        request.queryParameters["saved"]?.let { flash("Saved.") }
        programEditor(program, choices)
    }
}

private const val LIST_INTRO =
    "Templates grouped by split, the way lifters browse them. Each has Gym, Home dumbbells and Bodyweight variants."
private const val EDITOR_INTRO =
    "Order the course, set sets × reps and rest per variant. Only published exercises can be added."

// ---- list ----

private fun FlowContent.filterSelect(name: String, title: String, values: List<String>, selected: String?) {
    select("in sm") {
        this.name = name
        attributes["aria-label"] = title
        option {
            value = ""
            +"$title: Any"
        }
        values.forEach { v ->
            option {
                value = v
                this.selected = v == selected
                +pretty(v)
            }
        }
    }
}

private fun FlowContent.newProgramForm() {
    form(classes = "fbar") {
        attributes["hx-post"] = "/programs"
        attributes["hx-target"] = "#new-program-result"
        input(InputType.text, name = "name", classes = "in sm") {
            placeholder = "New program name"
            attributes["aria-label"] = "New program name"
            required = true
        }
        filterSelectRequired("split", "Split", ProgramVocab.SPLITS)
        filterSelectRequired("level", "Level", ProgramVocab.LEVELS)
        filterSelectRequired("location_type", "Variant", ProgramVocab.LOCATIONS)
        button(classes = "btn pri sm") { +"New program" }
        div { id = "new-program-result" }
    }
}

private fun FlowContent.filterSelectRequired(name: String, title: String, values: List<String>) {
    select("in sm") {
        this.name = name
        attributes["aria-label"] = title
        values.forEach { v ->
            option {
                value = v
                +pretty(v)
            }
        }
    }
}

private fun FlowContent.splitGroup(split: String, families: List<ProgramFamily>) {
    div("pnl s-$split") {
        div("band")
        div("pnl-h") {
            roundel(split, size = 28)
            div("ht") {
                span("sname") { +pretty(split) }
                small { +"${families.size} program${if (families.size == 1) "" else "s"}" }
            }
        }
        if (families.isEmpty()) {
            div("pnl-b") { span("cap") { +"No ${pretty(split).lowercase()} programs yet." } }
            return@div
        }
        table("t cmp") {
            thead { tr { listOf("Program", "Level", "Variants", "Exercises", "Status", "").forEach { th { +it } } } }
            tbody {
                families.forEach { family ->
                    val first = family.variants.first()
                    tr {
                        td { span("nm") { +family.name } }
                        td { +pretty(family.level) }
                        td {
                            div("row gap4") {
                                ProgramVocab.LOCATIONS.forEach { location ->
                                    val has = family.variants.any { it.location == location }
                                    span(if (has) "chip" else "chip out") { +locationLabel(location) }
                                }
                            }
                        }
                        td("num") { +family.variants.joinToString(" / ") { it.items.toString() } }
                        td { statusBadge(first.status) }
                        td("r") { a("/programs/${first.id}", classes = "btn ghost sm") { +"Edit" } }
                    }
                }
            }
        }
    }
}

fun locationLabel(location: String) = when (location) {
    "full_gym" -> "Gym"
    "home_dumbbells" -> "Home dumbbells"
    else -> "Bodyweight"
}

// ---- editor ----

private fun FlowContent.programEditor(program: ProgramEdit, choices: List<Pair<UUID, String>>) {
    val split = program.text("split")
    form(classes = "editor") {
        attributes["hx-post"] = "/programs/${program.id}"
        attributes["hx-target"] = "#save-result"
        input(InputType.hidden, name = "updated_at") { value = program.updatedAt.toString() }
        input(InputType.hidden, name = "location_type") { value = program.text("location_type") }
        div("pnl s-$split") {
            div("band")
            div("pnl-h") {
                div("tabs") {
                    program.siblings.forEach { variant ->
                        a("/programs/${variant.id}", classes = if (variant.id == program.id) "tab on" else "tab") {
                            +locationLabel(variant.location)
                            if (variant.hasPending) b { +"•" }
                        }
                    }
                }
            }
            itemsTable(program.items, choices)
            div("pnl-f") {
                span { +"Empty rows add exercises; tick Remove to drop one; the # decides the order." }
                span("mla") { +"${program.items.sumOf { it.sets }} working sets" }
            }
        }
        div("col") {
            div("pnl") {
                div("pnl-h") {
                    div("ht") { +"Program" }
                    statusBadge(program.status)
                }
                div("pnl-b g") {
                    textField("name", "Name", program.text("name"), required = true)
                    selectField("split", "Split", ProgramVocab.SPLITS, split)
                    selectField("level", "Level", ProgramVocab.LEVELS, program.text("level"))
                    label("fld") {
                        span("fl") { +"Description" }
                        textArea(rows = "3", classes = "in") {
                            name = "description"
                            +program.text("description")
                        }
                    }
                    programStatus(program)
                    div { id = "save-result" }
                    div("row ac gap8") {
                        a("/programs", classes = "btn ghost sm") { +"Back" }
                        span("f1")
                        button(classes = "btn pri") { +"Save" }
                    }
                }
            }
            variantButtons(program)
        }
    }
}

private fun FlowContent.programStatus(program: ProgramEdit) {
    div("fld") {
        span("fl") { +"Status" }
        Vocab.STATUSES.filter { program.isDraft || it != "draft" }.forEach { value ->
            label("row ac gap8") {
                input(InputType.radio, name = "status") {
                    this.value = value
                    checked = value == program.text("status")
                }
                +pretty(value)
            }
        }
    }
}

private fun FlowContent.variantButtons(program: ProgramEdit) {
    val missing = ProgramVocab.LOCATIONS.filter { location -> program.siblings.none { it.location == location } }
    if (missing.isEmpty()) return
    div("pnl") {
        div("pnl-h") { div("ht") { +"Variants" } }
        div("pnl-b row gap8") {
            missing.forEach { location ->
                button(classes = "btn sm") {
                    attributes["hx-post"] = "/programs/${program.id}/variants"
                    attributes["hx-vals"] = """{"location_type":"$location"}"""
                    attributes["hx-target"] = "#save-result"
                    type = kotlinx.html.ButtonType.button
                    +"Add ${locationLabel(location)}"
                }
            }
        }
    }
}

private fun FlowContent.itemsTable(items: List<ProgramItem>, choices: List<Pair<UUID, String>>) {
    table("t") {
        thead { tr { listOf("#", "Exercise", "Sets", "Reps", "Rest (s)", "Remove").forEach { th { +it } } } }
        tbody {
            (items + List(EMPTY_ROWS) { null }).forEachIndexed { index, item ->
                tr {
                    td {
                        input(InputType.number, name = "items[$index].order", classes = "in sm num") {
                            value = "${index + 1}"
                        }
                    }
                    td {
                        select("in sm") {
                            name = "items[$index].exercise"
                            attributes["aria-label"] = "Exercise ${index + 1}"
                            option {
                                value = ""
                                +"—"
                            }
                            choices.forEach { (id, name) ->
                                option {
                                    value = id.toString()
                                    selected = id == item?.exerciseId
                                    +name
                                }
                            }
                        }
                    }
                    td { numberInput("items[$index].sets", item?.sets, "Sets") }
                    td {
                        div("row ac gap8") {
                            numberInput("items[$index].rep_min", item?.repMin, "Rep min")
                            span("ter") { +"–" }
                            numberInput("items[$index].rep_max", item?.repMax, "Rep max")
                        }
                    }
                    td { numberInput("items[$index].rest", item?.restSeconds, "Rest seconds") }
                    td {
                        if (item != null) {
                            input(InputType.checkBox, name = "items[$index].remove") {
                                value = "1"
                                attributes["aria-label"] = "Remove"
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun FlowContent.numberInput(name: String, value: Int?, title: String) {
    input(InputType.number, name = name, classes = "in sm num") {
        this.value = value?.toString().orEmpty()
        attributes["aria-label"] = title
    }
}

// ---- form -> model ----

private fun programJson(form: Parameters) = JsonObject(
    mapOf(
        "name" to JsonPrimitive(form["name"]?.trim().orEmpty()),
        "split" to JsonPrimitive(form["split"].orEmpty()),
        "level" to JsonPrimitive(form["level"].orEmpty()),
        "location_type" to JsonPrimitive(form["location_type"].orEmpty()),
        "description" to (form["description"]?.trim()?.ifEmpty { null }?.let(::JsonPrimitive) ?: JsonNull),
        ProgramService.STATUS to JsonPrimitive(form["status"] ?: "draft"),
    ),
)

/** Rows with an exercise and without "remove", ordered by their # (ties keep the table order). */
internal fun programItems(form: Parameters): List<ProgramItem> {
    val indexes = form.names()
        .mapNotNull { ITEM_FIELD.matchEntire(it)?.groupValues?.get(1)?.toInt() }
        .distinct().sorted()
    val errors = mutableListOf<String>()
    val rows = indexes.mapNotNull { i ->
        fun field(name: String) = form["items[$i].$name"]?.trim().orEmpty()
        val exercise = field("exercise").ifEmpty { null } ?: return@mapNotNull null
        if (field("remove") == "1") return@mapNotNull null
        val item = runCatching {
            ProgramItem(
                UUID.fromString(exercise),
                field("sets").toInt(),
                field("rep_min").toInt(),
                field("rep_max").toInt(),
                field("rest").toIntOrNull(),
            )
        }.getOrNull()
        if (item == null) errors += "Row ${i + 1}: exercise, sets and reps are required."
        val order = field("order").toIntOrNull() ?: (i + 1)
        item?.let { (order to i) to it }
    }
    if (errors.isNotEmpty()) throw EditRejected(false, errors)
    return rows.sortedWith(compareBy({ it.first.first }, { it.first.second })).map { it.second }
}

private const val EMPTY_ROWS = 3
private val ITEM_FIELD = Regex("items\\[(\\d+)]\\..+")
