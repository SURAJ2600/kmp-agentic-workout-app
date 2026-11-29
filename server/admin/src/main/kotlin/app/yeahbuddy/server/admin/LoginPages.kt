// s-auth step 1: the sign-in card. /static/login.js opens the Google popup (Firebase JS SDK, pointed at the Auth
// emulator locally), sends the ID token to POST /session and follows `next` (/mfa or /mfa/setup).
// The Firebase settings go to the script as data-* attributes: no inline script (CSP).
package app.yeahbuddy.server.admin

import app.yeahbuddy.server.core.auth.IP_RATE_LIMIT
import app.yeahbuddy.server.core.http.respondError
import io.ktor.http.Cookie
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.plugins.ratelimit.rateLimit
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import kotlinx.html.button
import kotlinx.html.div
import kotlinx.html.id
import kotlinx.html.p
import kotlinx.html.span
import kotlinx.serialization.Serializable

@Serializable
data class SessionRequest(val idToken: String)

@Serializable
data class SessionResponse(val next: String)

fun Route.loginRoutes(ctx: AdminContext) {
    val signIn = AdminSignIn(ctx)

    get("/login") {
        val web = ctx.config.firebaseWeb
        call.respondBare("Sign in", scripts = listOf(FIREBASE_APP, FIREBASE_AUTH, "/static/login.js")) {
            div("hue-row") { listOf("push", "pull", "legs", "core", "cardio").forEach { roundel(it, size = 28) } }
            div("ht") { +"YeahBuddy Admin" }
            p { +"Staff only. Sign in with your work Google account; you'll confirm with a second step next." }
            button(classes = "gbtn") {
                id = "google-sign-in"
                attributes["data-api-key"] = web.apiKey
                attributes["data-auth-domain"] = web.authDomain
                attributes["data-project-id"] = web.projectId
                web.emulatorUrl?.let { attributes["data-emulator"] = it }
                +"Continue with Google"
            }
            p("help err") {
                id = "sign-in-error"
                attributes["role"] = "alert"
            }
            p("cap") { +"Every sign-in, and every failed one, is written to the audit log." }
            if (web.emulatorUrl !=
                null
            ) {
                span("cap") { +"Local: pick or create any Google account in the emulator popup." }
            }
        }
    }

    // Not behind the gate (there is no session yet), so the Origin check is the CSRF protection here. Public, and
    // every rejection is a permanent audit row, so attempts are rate limited per client IP (429 over the limit).
    rateLimit(IP_RATE_LIMIT) {
        post("/session") {
            if (!Csrf.originOk(call, ctx.config.publicOrigin)) {
                return@post call.respondError(HttpStatusCode.Forbidden, "permission_denied", "Request blocked")
            }
            val request = call.receive<SessionRequest>()
            when (val result = signIn.signIn(request.idToken, call.clientIp, call.userAgent)) {
                is SignInResult.Success -> {
                    call.setSessionCookie(result.cookie, ctx.config.sessionTtl.seconds)
                    call.respond(SessionResponse(result.next))
                }

                is SignInResult.Rejected -> call.respondError(result.status, errorCode(result.status), result.message)
            }
        }
    }

    requireSession(ctx) {
        post("/logout") {
            val me = call.admin
            ctx.db.adminAction(call.actor(), "sign_out", "admin_user", me.adminId.toString()) {
                AdminSessionStore.delete(me.sessionHash)
            }
            call.setSessionCookie("", 0)
            call.sendTo("/login")
        }
    }
}

private fun errorCode(status: HttpStatusCode) =
    if (status == HttpStatusCode.Unauthorized) "unauthenticated" else "permission_denied"

/** HttpOnly (no script reads it), Secure + __Host- prefix, SameSite=Strict (never sent from another site). */
fun ApplicationCall.setSessionCookie(value: String, maxAgeSeconds: Long) {
    response.cookies.append(
        Cookie(
            name = AdminSessionStore.COOKIE,
            value = value, // base64url: the default cookie encoding leaves it as is
            maxAge = maxAgeSeconds.toInt(),
            path = "/",
            secure = true,
            httpOnly = true,
            extensions = mapOf("SameSite" to "Strict"),
        ),
    )
}

private const val FIREBASE_APP = "/static/firebase-app-compat.js"
private const val FIREBASE_AUTH = "/static/firebase-auth-compat.js"
