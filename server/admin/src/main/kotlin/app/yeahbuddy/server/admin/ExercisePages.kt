// s-ex (exercise list) and s-ex-ed (exercise editor). Server-rendered; htmx only for live search/filters (swaps the
// table), saving (messages swap in, success reloads the page) and the image panel. Rules live in ExerciseService.
package app.yeahbuddy.server.admin

import io.ktor.http.HttpStatusCode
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
import kotlinx.html.dataList
import kotlinx.html.div
import kotlinx.html.form
import kotlinx.html.id
import kotlinx.html.img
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
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.math.RoundingMode
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import java.util.UUID

fun Route.exerciseRoutes(exercises: ExerciseService, publish: PublishService) {
    get("/exercises") { call.exerciseListPage(exercises, publish) }
    get("/exercises/new") {
        val blank = ExerciseEdit(UUID(0, 0), "", "draft", 0, NEW_EXERCISE, emptyList(), false, OffsetDateTime.MIN)
        val choices = exercises.choices(null)
        call.respondAdmin(Area.EXERCISES, "New exercise", listOf("Content", "Exercises", "New")) {
            div("ph") { div { div("pt") { +"New exercise" } } }
            exerciseForm(blank, "/exercises", choices, isNew = true)
        }
    }
    post("/exercises") {
        val form = call.receiveParameters()
        val id = call.rejections { exercises.create(call.actor(), exerciseJson(form)) } ?: return@post
        call.sendTo("/exercises/$id?saved=1")
    }
    get("/exercises/{id}") {
        val id = call.uuidParam() ?: return@get call.notFound()
        val exercise = exercises.get(id) ?: return@get call.notFound()
        call.exerciseEditPage(exercise, exercises.choices(id), publish.summary())
    }
    post("/exercises/{id}") {
        val id = call.uuidParam() ?: return@post call.notFound()
        val form = call.receiveParameters()
        val expected = form["updated_at"]?.let { runCatching { OffsetDateTime.parse(it) }.getOrNull() }
        call.rejections { exercises.save(call.actor(), id, exerciseJson(form), expected) } ?: return@post
        if (form["publish"] == "1") {
            val note = "Save and publish: ${form["name"].orEmpty().take(NOTE_NAME)}"
            val result = call.rejections { publish.publish(call.actor(), note) } ?: return@post
            call.sendTo("/exercises/$id?published=${result.version}")
        } else {
            call.sendTo("/exercises/$id?saved=1")
        }
    }
}

/** What the editor's pickers offer: known equipment and categories, and the published exercises. */
class EditorChoices(
    val equipment: List<String>,
    val categories: List<String>,
    val alternatives: List<Pair<UUID, String>>,
)

private suspend fun ExerciseService.choices(self: UUID?): EditorChoices {
    val (equipment, categories) = distinctWords()
    return EditorChoices(equipment, categories, publishedNames().filter { it.first != self })
}

private suspend fun ApplicationCall.exerciseListPage(exercises: ExerciseService, publish: PublishService) {
    val q = request.queryParameters
    val filter = ExerciseListFilter(q["q"], q["status"], q["split"], q["equipment"], q["level"])
    val list = exercises.list(filter)
    val (equipment, _) = exercises.distinctWords()
    val summary = publish.summary()
    respondAdmin(Area.EXERCISES, "Exercises") {
        div("ph") {
            div {
                div("pt") { +"Exercises" }
                p("pp") { +"The library the app and the companion draw from. Only Published exercises reach users." }
            }
            div("pa") {
                publishButton(summary)
                a("/exercises/new", classes = "btn pri") { +"New exercise" }
            }
        }
        q["published"]?.let { flash("Catalog v$it is published. Apps fetch it on their next refresh.") }
        catalogBanner(summary)
        exerciseFilters(filter, list, equipment)
        exerciseTable(list)
    }
}

private suspend fun ApplicationCall.exerciseEditPage(
    exercise: ExerciseEdit,
    choices: EditorChoices,
    summary: PublishSummary,
) {
    val name = exercise.text("name")
    respondAdmin(Area.EXERCISES, name, listOf("Content", "Exercises", name)) {
        div("ph") {
            div {
                div("pt") { +name }
                p("pp") {
                    +if (exercise.isDraft) {
                        "A draft: only visible here until it is marked Published and the catalog is published."
                    } else {
                        "Saving keeps your changes waiting for catalog v${summary.nextVersion}; apps see them " +
                            "after Publish."
                    }
                }
            }
            div("pa") {
                span("cap") { +"Last saved ${exercise.updatedAt.format(WHEN)} UTC" }
                if (exercise.hasPending) span("bdg ink") { +"Unpublished changes" }
            }
        }
        request.queryParameters["saved"]?.let { flash("Saved.") }
        request.queryParameters["published"]?.let { flash("Saved and published catalog v$it.") }
        exerciseForm(exercise, "/exercises/${exercise.id}", choices, isNew = false)
    }
}

// ---- list ----

private fun FlowContent.catalogBanner(summary: PublishSummary) {
    div("banner n") {
        span {
            b {
                +if (summary.latestVersion ==
                    0L
                ) {
                    "Nothing published yet."
                } else {
                    "Catalog v${summary.latestVersion} is live."
                }
            }
            +(
                " ${summary.changes} change${if (summary.changes == 1) "" else "s"} waiting. Publishing makes " +
                    "v${summary.nextVersion} and apps fetch it on their next refresh."
                )
        }
        span("ba") { a("/publish", classes = "btn sm") { +"Review changes" } }
    }
}

fun FlowContent.publishButton(summary: PublishSummary) {
    a("/publish", classes = "btn sm") {
        id = "publish-catalog"
        +"Publish catalog v${summary.nextVersion} · ${summary.changes} change${if (summary.changes == 1) "" else "s"}"
    }
}

private fun FlowContent.exerciseFilters(filter: ExerciseListFilter, list: ExerciseList, equipment: List<String>) {
    val all = list.counts.values.sum()
    div("tabs") {
        (
            listOf<Pair<String?, String>>(null to "All") + Vocab.STATUSES.map {
                it to pretty(it)
            }
            ).forEach { (status, text) ->
            a(
                exerciseListUrl(filter.copy(status = status)),
                classes = if (filter.status ==
                    status
                ) {
                    "tab on"
                } else {
                    "tab"
                },
            ) {
                +text
                b { +(if (status == null) all else list.counts[status] ?: 0).toString() }
            }
        }
    }
    form(action = "/exercises", method = FormMethod.get, classes = "fbar") {
        attributes["hx-get"] = "/exercises"
        attributes["hx-target"] = "#exercise-table"
        attributes["hx-select"] = "#exercise-table"
        attributes["hx-select-oob"] = "#exercise-count" // the count below sits outside the swapped table
        attributes["hx-swap"] = "outerHTML"
        attributes["hx-push-url"] = "true"
        attributes["hx-trigger"] = "input changed delay:300ms from:input, change from:select"
        filter.status?.let { input(InputType.hidden, name = "status") { value = it } }
        label("srch") {
            input(InputType.search, name = "q") {
                placeholder = "Search exercises"
                attributes["aria-label"] = "Search exercises"
                value = filter.query.orEmpty()
            }
        }
        choice("split", "Split", Vocab.SPLITS, filter.split)
        choice("equipment", "Equipment", equipment, filter.equipment)
        choice("level", "Level", Vocab.LEVELS, filter.level)
        span("grow")
        span("cap") {
            id = "exercise-count"
            +"${list.rows.size} of ${list.total}"
        }
        button(classes = "btn sm ghost") { +"Filter" }
    }
}

private fun FlowContent.choice(name: String, title: String, values: List<String>, selected: String?) {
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

private fun FlowContent.exerciseTable(list: ExerciseList) {
    div("pnl") {
        id = "exercise-table"
        if (list.rows.isEmpty()) {
            div("empty") {
                p("ht4") { +"No exercises match" }
                p { +"Change the search or filters, or create a new exercise." }
            }
            return@div
        }
        table("t ex") {
            thead {
                tr {
                    listOf("Exercise", "Split", "Muscles", "Equipment", "Level", "Status", "Featured", "Updated")
                        .forEach { th { +it } }
                }
            }
            tbody {
                list.rows.forEach { row ->
                    tr {
                        td {
                            div("row ac gap12") {
                                roundel(row.split)
                                thumbnail(row.thumbnail)
                                a("/exercises/${row.id}", classes = "nm") { +row.name }
                                if (row.hasPending) {
                                    span("bdg ink") { +if (row.status == "draft") "Ready to publish" else "Edited" }
                                }
                            }
                        }
                        td { span("s-${row.split ?: "other"} sname") { +pretty(row.split ?: "—") } }
                        td { span("mut") { +row.muscles.joinToString(" · ") { pretty(it) } } }
                        td { +pretty(row.equipment) }
                        td { +pretty(row.level) }
                        td { statusBadge(row.status) }
                        td { if (row.featured) span { +"★" } else span("ter") { +"—" } }
                        td { span("when") { +row.updatedAt.format(DAY) } }
                    }
                }
            }
        }
    }
}

private fun FlowContent.thumbnail(path: String?) {
    if (path == null) {
        span("thumb miss") {
            attributes["title"] = "No image"
            +"!"
        }
    } else {
        span("thumb has-img") { img(src = "/media/$path", alt = "") }
    }
}

private fun exerciseListUrl(filter: ExerciseListFilter): String {
    val params = listOfNotNull(
        filter.status?.let { "status=$it" },
        filter.query?.takeIf { it.isNotBlank() }?.let { "q=" + java.net.URLEncoder.encode(it, Charsets.UTF_8) },
        filter.split?.takeIf { it.isNotBlank() }?.let { "split=$it" },
        filter.equipment?.takeIf { it.isNotBlank() }?.let {
            "equipment=" +
                java.net.URLEncoder.encode(it, Charsets.UTF_8)
        },
        filter.level?.takeIf { it.isNotBlank() }?.let { "level=$it" },
    )
    return "/exercises" + if (params.isEmpty()) "" else "?" + params.joinToString("&")
}

// ---- editor ----

private fun FlowContent.exerciseForm(ex: ExerciseEdit, action: String, choices: EditorChoices, isNew: Boolean) {
    div("editor") {
        form(classes = "pnl") {
            id = "exercise-form"
            attributes["hx-post"] = action
            attributes["hx-target"] = "#save-result"
            div("band s-${ex.text("ppl_tag").ifEmpty { "other" }}")
            div("pnl-b g") {
                if (!isNew) {
                    input(InputType.hidden, name = "updated_at") {
                        id = "updated-at"
                        value = ex.updatedAt.toString()
                    }
                }
                exerciseFields(ex, choices)
                statusField(ex.text("status").ifEmpty { "draft" }, ex.isDraft, ex.text("featured") == "true")
                alternativesField(choices.alternatives, ex.texts("alternative_ids").toSet())
                div { id = "save-result" }
                formButtons(isNew)
            }
        }
        if (!isNew) div("col") { mediaPanel(ex) }
    }
}

private fun FlowContent.exerciseFields(ex: ExerciseEdit, choices: EditorChoices) {
    textField("name", "Name", ex.text("name"), required = true)
    div("grid2") {
        selectField("ppl_tag", "Split", Vocab.SPLITS, ex.text("ppl_tag"), allowEmpty = true)
        selectField("body_part", "Body part", Vocab.BODY_PARTS, ex.text("body_part"))
    }
    val muscles = ex.texts("primary_muscles").joinToString(", ")
    textField("primary_muscles", "Primary muscles", muscles, help = "Comma separated, e.g. chest, triceps")
    textField("secondary_muscles", "Secondary muscles", ex.texts("secondary_muscles").joinToString(", "))
    div("grid2") {
        textField("equipment", "Equipment", ex.text("equipment"), list = "equipment-words", required = true)
        textField("category", "Category", ex.text("category"), list = "category-words", required = true)
    }
    wordList("equipment-words", choices.equipment)
    wordList("category-words", choices.categories)
    div("grid2") {
        selectField("level", "Level", Vocab.LEVELS, ex.text("level"))
        textField("met", "MET", ex.text("met"), help = "For calories")
    }
    div("grid2") {
        selectField("force", "Force", Vocab.FORCES, ex.text("force"), allowEmpty = true)
        selectField("mechanic", "Mechanic", Vocab.MECHANICS, ex.text("mechanic"), allowEmpty = true)
    }
    textField("default_rest_seconds", "Default rest (seconds)", ex.text("default_rest_seconds"))
    label("fld") {
        span("fl") { +"Instructions" }
        textArea(rows = "6", classes = "in") {
            name = "instructions"
            +ex.texts("instructions").joinToString("\n")
        }
        span("help") { +"One step per line. Shown in the app as a numbered list." }
    }
    val risks = ex.texts("contraindications").joinToString(", ")
    val help = "Joints or muscles at risk, comma separated, e.g. lower_back, knee"
    textField("contraindications", "Contraindications and injury risks", risks, help = help)
}

private fun FlowContent.formButtons(isNew: Boolean) {
    div("row ac gap8") {
        a("/exercises", classes = "btn ghost sm") { +"Discard" }
        span("grow f1")
        button(classes = "btn") { +if (isNew) "Create draft" else "Save" }
        if (!isNew) {
            button(classes = "btn pri") {
                name = "publish"
                value = "1"
                +"Save and publish"
            }
        }
    }
}

private fun FlowContent.statusField(status: String, isDraft: Boolean, featured: Boolean) {
    div("fld") {
        span("fl") { +"Status" }
        Vocab.STATUSES.filter { isDraft || it != "draft" }.forEach { value ->
            label("row ac gap8") {
                input(InputType.radio, name = "status") {
                    this.value = value
                    checked = value == status
                }
                +pretty(value)
                span("ter") {
                    +when (value) {
                        "draft" -> " · visible only here"
                        "published" -> " · in the app and for the companion"
                        else -> " · kept in old logs, not offered"
                    }
                }
            }
        }
        label("row ac gap8") {
            input(InputType.checkBox, name = "featured") {
                value = "true"
                checked = featured
            }
            +"Featured on the Workouts tab"
        }
    }
}

private fun FlowContent.alternativesField(options: List<Pair<UUID, String>>, selected: Set<String>) {
    label("fld") {
        span("fl") {
            +"Alternatives"
            small("req") { +"offered on injury or missing equipment" }
        }
        select("in") {
            name = "alternative_ids"
            multiple = true
            attributes["size"] = "6"
            options.forEach { (id, name) ->
                option {
                    value = id.toString()
                    this.selected = id.toString() in selected
                    +name
                }
            }
        }
        span("help") { +"Published exercises only. Ctrl/Cmd-click to pick several." }
    }
}

// ---- shared form fields ----

private fun FlowContent.wordList(id: String, words: List<String>) {
    dataList {
        this.id = id
        words.forEach { option { value = it } }
    }
}

fun FlowContent.textField(
    name: String,
    title: String,
    value: String,
    help: String? = null,
    required: Boolean = false,
    list: String? = null,
) {
    label("fld") {
        span("fl") {
            +title
            if (required) small("req") { +"required" }
        }
        input(InputType.text, name = name, classes = "in") {
            this.value = value
            if (required) this.required = true
            list?.let { attributes["list"] = it }
        }
        help?.let { span("help") { +it } }
    }
}

fun FlowContent.selectField(
    name: String,
    title: String,
    values: List<String>,
    selected: String,
    allowEmpty: Boolean = false,
) {
    label("fld") {
        span("fl") { +title }
        select("in") {
            this.name = name
            if (allowEmpty) {
                option {
                    value = ""
                    +"—"
                }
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
}

// ---- form -> JSON (the same shapes columnsJson produces, so equal values compare equal) ----

private val WORD_BREAK = Regex("[\\s_]+")

internal fun exerciseJson(form: Parameters): JsonObject {
    fun text(key: String) = form[key]?.trim().orEmpty()
    fun word(key: String) = text(key).lowercase()
    fun optional(key: String): JsonElement = text(key).ifEmpty { null }?.let(::JsonPrimitive) ?: JsonNull

    // Comma-separated list, lower case, no duplicates; [separator] joins the words of one item: " " for muscles as
    // the dataset writes them ("middle back", so an unchanged field compares equal on save), "_" for risk codes (they
    // match the profile's injury areas, "lower_back").
    fun list(key: String, separator: String) = JsonArray(
        text(key).split(',').map { it.trim().lowercase().split(WORD_BREAK).joinToString(separator) }
            .filter { it.isNotEmpty() }.distinct().map(::JsonPrimitive),
    )
    val errors = mutableListOf<String>()
    val met = text("met").ifEmpty { null }?.let {
        it.toBigDecimalOrNull()?.setScale(1, RoundingMode.HALF_UP) ?: null.also { errors += "MET must be a number." }
    }
    val rest = text("default_rest_seconds").toIntOrNull() ?: (-1).also { errors += "Default rest must be a number." }
    if (errors.isNotEmpty()) throw EditRejected(false, errors)
    // A muscle is stored once: one typed as both primary and secondary stays primary.
    val primary = list("primary_muscles", " ")
    val secondary = JsonArray(list("secondary_muscles", " ") - primary.toSet())
    return JsonObject(
        mapOf(
            "name" to JsonPrimitive(text("name")),
            "body_part" to JsonPrimitive(word("body_part")),
            "ppl_tag" to optional("ppl_tag"),
            "primary_muscles" to primary,
            "secondary_muscles" to secondary,
            "equipment" to JsonPrimitive(word("equipment")),
            "level" to JsonPrimitive(word("level")),
            "category" to JsonPrimitive(word("category")),
            "force" to optional("force"),
            "mechanic" to optional("mechanic"),
            "met" to JsonPrimitive(met),
            "default_rest_seconds" to JsonPrimitive(rest),
            "instructions" to JsonArray(
                text("instructions").lines().map { it.trim().removePrefix("-").trim() }.filter { it.isNotEmpty() }
                    .map(::JsonPrimitive),
            ),
            "contraindications" to list("contraindications", "_"),
            "alternative_ids" to JsonArray(form.getAll("alternative_ids").orEmpty().distinct().map(::JsonPrimitive)),
            "featured" to JsonPrimitive(form["featured"] == "true"),
            ExerciseService.STATUS to JsonPrimitive(word("status").ifEmpty { "draft" }),
        ),
    )
}

private val NEW_EXERCISE = JsonObject(
    mapOf(
        "level" to JsonPrimitive("beginner"),
        "body_part" to JsonPrimitive("chest"),
        "default_rest_seconds" to JsonPrimitive(90),
        "status" to JsonPrimitive("draft"),
    ),
)

// ---- shared route helpers ----

/** Runs [block]; an [EditRejected] becomes a 422/409 message fragment (htmx swaps it in) and returns null. */
suspend fun <T> ApplicationCall.rejections(block: suspend () -> T): T? = try {
    block()
} catch (e: EditRejected) {
    respondFragment(if (e.conflict) HttpStatusCode.Conflict else HttpStatusCode.UnprocessableEntity) {
        div("flash err") {
            attributes["role"] = "alert"
            e.messages.forEach { p { +it } }
        }
    }
    null
}

fun ApplicationCall.uuidParam(name: String = "id"): UUID? =
    parameters[name]?.let { runCatching { UUID.fromString(it) }.getOrNull() }

suspend fun ApplicationCall.notFound() = respondPage(HttpStatusCode.NotFound, "Not found", "It may have been removed.")

private val WHEN = DateTimeFormatter.ofPattern("d MMM, HH:mm")
private val DAY = DateTimeFormatter.ofPattern("d MMM yyyy")
private const val NOTE_NAME = 80
