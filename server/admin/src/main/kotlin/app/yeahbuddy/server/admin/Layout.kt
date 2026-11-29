// The page shell every admin screen shares (design: docs/design/admin.html, the 232 px dark rail + top bar + page),
// built with kotlinx.html: every text and attribute value is escaped, so an exercise named "<script>" stays text.
// No inline <script> or style="" anywhere (CSP script-src/style-src 'self'); behaviour comes from htmx attributes.
package app.yeahbuddy.server.admin

import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.html.respondHtml
import io.ktor.server.response.respondText
import kotlinx.html.BODY
import kotlinx.html.FlowContent
import kotlinx.html.HEAD
import kotlinx.html.HTML
import kotlinx.html.a
import kotlinx.html.b
import kotlinx.html.body
import kotlinx.html.button
import kotlinx.html.div
import kotlinx.html.head
import kotlinx.html.header
import kotlinx.html.i
import kotlinx.html.lang
import kotlinx.html.link
import kotlinx.html.main
import kotlinx.html.meta
import kotlinx.html.nav
import kotlinx.html.p
import kotlinx.html.script
import kotlinx.html.span
import kotlinx.html.stream.createHTML
import kotlinx.html.title
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

// htmx settings: never eval strings from attributes, no injected <style> (CSP), no <script> from responses.
// 409 (stale edit), 422 (invalid input) and 429 (2FA locked) carry a message fragment, so htmx swaps them in too.
private const val HTMX_CONFIG =
    """{"allowEval":false,"includeIndicatorStyles":false,"allowScriptTags":false,"selfRequestsOnly":true,""" +
        """"responseHandling":[{"code":"204","swap":false},{"code":"[23]..","swap":true},""" +
        """{"code":"(409|422|429)","swap":true,"error":false},{"code":"...","swap":false,"error":true}]}"""

private fun HEAD.common(pageTitle: String) {
    meta(charset = "utf-8")
    meta(name = "viewport", content = "width=device-width, initial-scale=1")
    meta(name = "robots", content = "noindex, nofollow")
    meta(name = "htmx-config", content = HTMX_CONFIG)
    title("$pageTitle · YeahBuddy Admin")
    link(rel = "stylesheet", href = "/static/admin.css")
    script(src = "/static/htmx.min.js") { defer = true }
}

/** Sends every htmx request with the CSRF token (Csrf.kt). */
private fun BODY.csrf(principal: AdminPrincipal) {
    attributes["hx-headers"] = buildJsonObject { put(Csrf.HEADER, principal.csrfToken) }.toString()
}

/** A full admin page: rail + top bar + [content]. */
suspend fun ApplicationCall.respondAdmin(
    area: Area,
    title: String,
    crumbs: List<String> = listOf(area.group, area.label),
    status: HttpStatusCode = HttpStatusCode.OK,
    content: FlowContent.() -> Unit,
) {
    val me = admin
    respondHtml(status) {
        lang = "en"
        head { common(title) }
        body {
            csrf(me)
            div("shell") {
                rail(area, me)
                div("fmain") {
                    header("top") {
                        div("crumbs") {
                            crumbs.dropLast(1).forEach {
                                +it
                                span("sep") { +"/" }
                            }
                            b { +crumbs.last() }
                        }
                    }
                    main("page") { content() }
                }
            }
        }
    }
}

private fun FlowContent.rail(current: Area, me: AdminPrincipal) {
    nav("rail force-dark") {
        attributes["aria-label"] = "Admin areas"
        div("rail-brand") {
            b { +"YeahBuddy" }
            span { +"Admin" }
        }
        div("env") { +"Local · Auth emulator" }
        Area.entries.filter { it != Area.ADMINS || me.role == AdminRole.SUPER_ADMIN }
            .groupBy { it.group }
            .forEach { (group, areas) ->
                div("rgrp") {
                    div("rgl") { +group }
                    areas.forEach { area ->
                        a(area.path, classes = "ri") {
                            if (area == current) attributes["aria-current"] = "page"
                            span("ic") { +area.icon }
                            span { +area.label }
                        }
                    }
                }
            }
        div("rme") {
            span("av") { +me.email.take(2).uppercase() }
            span {
                b { +me.email }
                i { +me.role.label }
            }
            button(classes = "btn ghost sm") {
                attributes["hx-post"] = "/logout"
                +"Sign out"
            }
        }
    }
}

/** A page without the rail (sign-in, two-step, errors). [principal] adds the CSRF header for its forms. */
suspend fun ApplicationCall.respondBare(
    title: String,
    status: HttpStatusCode = HttpStatusCode.OK,
    principal: AdminPrincipal? = null,
    scripts: List<String> = emptyList(),
    content: FlowContent.() -> Unit,
) {
    respondHtml(status) { bare(title, principal, scripts, content) }
}

private fun HTML.bare(
    title: String,
    principal: AdminPrincipal?,
    scripts: List<String>,
    content: FlowContent.() -> Unit,
) {
    lang = "en"
    head {
        common(title)
        scripts.forEach { script(src = it) { defer = true } }
    }
    body {
        principal?.let { csrf(it) }
        div("auth-page") { div("acard") { content() } }
    }
}

/** A short message page (403, not found, ...). */
suspend fun ApplicationCall.respondPage(status: HttpStatusCode, title: String, message: String) =
    respondBare(title, status) {
        div("ht") { +title }
        if (message.isNotEmpty()) p { +message }
        a("/exercises", classes = "btn") { +"Back to the panel" }
    }

/** An htmx fragment (no <html>): swapped into the page by the element that asked for it. */
suspend fun ApplicationCall.respondFragment(status: HttpStatusCode = HttpStatusCode.OK, block: FlowContent.() -> Unit) =
    respondText(createHTML().div { block() }, ContentType.Text.Html, status)

// ---- Small shared pieces ----

/** The split roundel: tinted circle in the split's hue with its initial (the design's pictograms are SVG art). */
fun FlowContent.roundel(split: String?, size: Int = 32) {
    val key = split ?: "other"
    span("rd rd-$size s-$key") {
        attributes["role"] = "img"
        attributes["aria-label"] = pretty(key)
        span("ini") { +pretty(key).take(1) }
    }
}

fun FlowContent.statusBadge(status: String) {
    val cls = if (status == "published") "bdg" else "bdg mute"
    span(cls) { +pretty(status) }
}

fun FlowContent.flash(message: String?, error: Boolean = false) {
    if (message != null) div(if (error) "flash err" else "flash") { +message }
}

/** "full_body" -> "Full body". */
fun pretty(value: String): String = value.replace('_', ' ').replaceFirstChar { it.uppercase() }
