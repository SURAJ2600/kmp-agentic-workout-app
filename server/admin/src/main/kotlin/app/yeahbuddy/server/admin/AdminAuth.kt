// Admin sign-in and the gate in front of every page.
//
// Sign-in (POST /session): the browser signs in with Google through the Firebase JS SDK and sends us the ID token.
// We accept it only if ALL of these hold, else 401/403 and a `sign_in.failed` audit row:
//   - the token verifies (signature, expiry, not revoked),
//   - this session was started with Google (`sign_in_provider` = google.com: no email/password, no guests),
//   - the email is verified,
//   - the user really signed in within the last 5 minutes (`auth_time`), so an old token from a stolen laptop or a
//     log can't open a new admin session,
//   - an ACTIVE admin_users row has that email (and, once bound, the same Firebase uid).
// Then a server-side session starts (AdminSessions.kt), still without the second step: only /mfa* opens until the
// TOTP code is checked (MfaPages.kt).
//
// The gate (`requireAdmin(role)`) runs before each protected route: a valid session cookie, the TOTP step done in
// this session, the CSRF checks for writes (Csrf.kt), then the role. Anything missing -> back to /login or /mfa.
package app.yeahbuddy.server.admin

import app.yeahbuddy.server.catalog.LocalDiskMediaStore
import app.yeahbuddy.server.catalog.MediaStore
import app.yeahbuddy.server.core.auth.IdTokenVerifier
import app.yeahbuddy.server.core.auth.InvalidIdTokenException
import app.yeahbuddy.server.core.auth.VerifiedUser
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.createRouteScopedPlugin
import io.ktor.server.auth.AuthenticationChecked
import io.ktor.server.plugins.origin
import io.ktor.server.request.header
import io.ktor.server.response.header
import io.ktor.server.response.respondRedirect
import io.ktor.server.routing.Route
import io.ktor.server.routing.RouteSelector
import io.ktor.server.routing.RouteSelectorEvaluation
import io.ktor.server.routing.RoutingResolveContext
import io.ktor.util.AttributeKey
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.update
import java.net.InetAddress
import java.time.Duration
import java.time.OffsetDateTime
import java.util.UUID

/** Everything the admin routes share. Built once in Application.kt (tests build it with fakes). */
class AdminContext(
    val db: AdminDb,
    val config: AdminConfig,
    val idTokens: IdTokenVerifier,
    val totp: TotpCipher = TotpCipher(config.totpKey),
    /** Exercise images: on disk locally (infra/local/media); a bucket in the cloud (M19). */
    val media: MediaStore = LocalDiskMediaStore(config.mediaDir),
    /** Model prices from OpenRouter (AI pages); tests pass one backed by Ktor's MockEngine. */
    val priceFeed: PriceFeed = OpenRouterPriceFeed(config.openrouterModelsUrl),
)

sealed interface SignInResult {
    data class Success(val cookie: String, val next: String) : SignInResult

    data class Rejected(val status: HttpStatusCode, val reason: String, val message: String) : SignInResult
}

class AdminSignIn(private val ctx: AdminContext) {

    suspend fun signIn(idToken: String, ip: String?, userAgent: String?): SignInResult {
        val user = try {
            ctx.idTokens.verify(idToken, checkRevoked = true)
        } catch (_: InvalidIdTokenException) {
            null
        }
        val email = user?.email?.lowercase()
        val now = ctx.db.now()
        val admin = email?.let { findAdmin(it) }
        val denied = if (user == null) INVALID_TOKEN else denial(user, email, admin, now)
        if (denied != null || admin == null) return reject(Actor(admin?.id, ip), email, denied ?: NOT_ADMIN)
        val cookie = ctx.db.adminAction(Actor(admin.id, ip), "sign_in.success", "admin_user", admin.id.toString()) {
            AdminUsers.update({ AdminUsers.id eq admin.id }) {
                it[firebaseUid] = user!!.uid
                it[lastSignInAt] = now
                it[updatedAt] = now
            }
            AdminSessionStore.deleteExpired(now) // housekeeping: sign-ins are rare, so this stays cheap
            AdminSessionStore.create(admin.id, ip, userAgent, now, ctx.config.sessionTtl.toHours())
        }
        return SignInResult.Success(cookie, if (admin.mfaEnrolled) "/mfa" else "/mfa/setup")
    }

    /** The first sign-in rule [user] breaks, or null when every rule holds. Order = most basic first. */
    private fun denial(user: VerifiedUser, email: String?, admin: AdminRow?, now: OffsetDateTime): Denial? {
        val authAge = user.authTime?.let { Duration.between(it, now.toInstant()) }
        return when {
            user.signInProvider != GOOGLE -> Denial(FORBIDDEN, "google_only", "Use your work Google account.")

            email == null || !user.emailVerified ->
                Denial(FORBIDDEN, "email_unverified", "Your Google email isn't verified.")

            authAge == null || authAge > MAX_AUTH_AGE || authAge < CLOCK_SKEW.negated() ->
                Denial(HttpStatusCode.Unauthorized, "stale_sign_in", "Please sign in with Google again.")

            admin == null -> NOT_ADMIN

            admin.status != AdminStatus.ACTIVE -> Denial(FORBIDDEN, "suspended", "This admin account is suspended.")

            admin.firebaseUid != null && admin.firebaseUid != user.uid ->
                Denial(FORBIDDEN, "account_mismatch", "Account mismatch.")

            else -> null
        }
    }

    private data class AdminRow(val id: UUID, val status: String, val firebaseUid: String?, val mfaEnrolled: Boolean)

    private data class Denial(val status: HttpStatusCode, val reason: String, val message: String)

    private suspend fun findAdmin(email: String): AdminRow? = ctx.db.read {
        AdminUsers.selectAll().where { AdminUsers.email eq email }.firstOrNull()?.let {
            AdminRow(it[AdminUsers.id], it[AdminUsers.status], it[AdminUsers.firebaseUid], it[AdminUsers.mfaEnrolled])
        }
    }

    private suspend fun reject(actor: Actor, email: String?, denial: Denial): SignInResult.Rejected {
        ctx.db.adminAction(actor, "sign_in.failed", "admin_user", email) { entry ->
            entry.reason = denial.reason
            entry.after = buildJsonObject { put("reason", denial.reason) }
        }
        return SignInResult.Rejected(denial.status, denial.reason, denial.message)
    }

    private companion object {
        const val GOOGLE = "google.com"
        val FORBIDDEN = HttpStatusCode.Forbidden
        val INVALID_TOKEN = Denial(HttpStatusCode.Unauthorized, "invalid_token", "Sign-in failed. Try again.")
        val NOT_ADMIN = Denial(HttpStatusCode.Forbidden, "not_admin", "This account isn't a YeahBuddy admin.")
        val MAX_AUTH_AGE: Duration = Duration.ofMinutes(5)
        val CLOCK_SKEW: Duration = Duration.ofMinutes(1)
    }
}

// ---- The gate ----

private val PrincipalKey = AttributeKey<AdminPrincipal>("AdminPrincipal")

/** The admin making this request. Only inside requireAdmin / requireSession routes. */
val ApplicationCall.admin: AdminPrincipal get() = attributes[PrincipalKey]

/** The caller's IP if it is a plain IP literal (audit_log.ip is `inet`), else null. Never does a DNS lookup. */
val ApplicationCall.clientIp: String?
    get() = request.origin.remoteAddress.takeIf { IP_LITERAL.matches(it) }
        ?.let { runCatching { InetAddress.getByName(it).hostAddress }.getOrNull() }

private val IP_LITERAL = Regex("(\\d{1,3}(\\.\\d{1,3}){3})|([0-9a-fA-F]{0,4}(:[0-9a-fA-F]{0,4}){2,7})")

fun ApplicationCall.actor(): Actor = Actor(attributes.getOrNull(PrincipalKey)?.adminId, clientIp)

private class GateConfig {
    lateinit var ctx: AdminContext

    /** null = a session is enough (the /mfa pages); else the TOTP step must be done and the role must allow. */
    var role: AdminRole? = AdminRole.ADMIN
}

private val AdminGate = createRouteScopedPlugin("AdminGate", ::GateConfig) {
    val ctx = pluginConfig.ctx
    val required = pluginConfig.role
    on(AuthenticationChecked) { call ->
        val cookie = call.request.cookies[AdminSessionStore.COOKIE]
        val principal = cookie?.let { token -> ctx.db.read { AdminSessionStore.find(token, ctx.db.now()) } }
        when {
            principal == null -> call.sendTo("/login")

            required != null && !principal.fullyAuthenticated ->
                call.sendTo(if (principal.mfaEnrolled) "/mfa" else "/mfa/setup")

            Csrf.needsCheck(call) && !Csrf.requestOk(call, ctx.config.publicOrigin, principal.csrfToken) ->
                call.respondPage(HttpStatusCode.Forbidden, "Request blocked", "Reload the page and try again.")

            required != null && !principal.role.canAct(required) ->
                call.respondPage(HttpStatusCode.Forbidden, "Not allowed", "Your role can't open this page.")

            else -> call.attributes.put(PrincipalKey, principal)
        }
    }
}

/** Every route inside needs a full admin session (Google + TOTP) with at least [role]. */
fun Route.requireAdmin(ctx: AdminContext, role: AdminRole = AdminRole.ADMIN, build: Route.() -> Unit): Route =
    gated(ctx, role, build)

/** Every route inside needs a session, but not the TOTP step yet: only the /mfa pages. */
fun Route.requireSession(ctx: AdminContext, build: Route.() -> Unit): Route = gated(ctx, null, build)

private fun Route.gated(ctx: AdminContext, role: AdminRole?, build: Route.() -> Unit): Route =
    createChild(GateSelector(role)).apply {
        install(AdminGate) {
            this.ctx = ctx
            this.role = role
        }
        build()
    }

// Identity equality on purpose: every gated block is its own child route, so two blocks never merge their plugins.
private class GateSelector(private val role: AdminRole?) : RouteSelector() {
    override suspend fun evaluate(context: RoutingResolveContext, segmentIndex: Int) =
        RouteSelectorEvaluation.Transparent

    override fun toString() = "(admin ${role?.db ?: "session"})"
}

/** Navigate the browser to [path]: htmx follows HX-Redirect (a plain redirect would be swapped into the page). */
suspend fun ApplicationCall.sendTo(path: String) {
    if (request.header("HX-Request") != null) {
        response.header("HX-Redirect", path)
        respondPage(HttpStatusCode.OK, "Redirecting", "")
    } else {
        respondRedirect(path, permanent = false) // 302; with GET-only targets that's fine for every method
    }
}

internal val ApplicationCall.userAgent: String? get() = request.header(HttpHeaders.UserAgent)
