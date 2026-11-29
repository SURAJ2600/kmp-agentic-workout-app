// s-auth step 2: the TOTP second step, checked on the server (Firebase's own MFA can't do TOTP in the emulator).
// First sign-in: /mfa/setup shows a QR code + the secret as text; the first correct code turns 2FA on.
// Later sign-ins: /mfa asks for the current code. Rules (MfaService): current step +-1, a step newer than the last
// one used (no replay, even from another session), 5 wrong codes -> locked for 15 minutes. Each check, right or
// wrong, writes an audit row in the same transaction as its effect.
package app.yeahbuddy.server.admin

import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import io.ktor.http.HttpStatusCode
import io.ktor.server.request.receiveParameters
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.route
import kotlinx.html.FlowContent
import kotlinx.html.InputType
import kotlinx.html.b
import kotlinx.html.button
import kotlinx.html.div
import kotlinx.html.form
import kotlinx.html.id
import kotlinx.html.input
import kotlinx.html.p
import kotlinx.html.unsafe
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.update
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter

sealed interface MfaResult {
    data object Ok : MfaResult

    data class Wrong(val attemptsLeft: Int) : MfaResult

    data class Locked(val until: OffsetDateTime) : MfaResult

    data object NotSetUp : MfaResult
}

class MfaService(private val ctx: AdminContext) {

    /**
     * The secret to show on the setup page; created (and stored encrypted) on first visit. Null once enrolled.
     * Several tabs opening setup at once must all get the SAME secret: the create runs under a row lock and re-checks.
     */
    suspend fun setupSecret(me: AdminPrincipal, ip: String?): ByteArray? {
        val row = ctx.db.read { AdminUsers.selectAll().where { AdminUsers.id eq me.adminId }.single() }
        if (row[AdminUsers.mfaEnrolled]) return null
        val stored = row[AdminUsers.totpSecretEnc]
        return if (stored != null) ctx.totp.decrypt(stored, me.adminId) else createSecret(me, ip)
    }

    private suspend fun createSecret(me: AdminPrincipal, ip: String?): ByteArray? = try {
        ctx.db.adminAction(Actor(me.adminId, ip), "mfa.secret_created", "admin_user", me.adminId.toString()) {
            val row = AdminUsers.selectAll().where { AdminUsers.id eq me.adminId }.forUpdate().single()
            if (row[AdminUsers.mfaEnrolled]) throw AlreadySetUp(null)
            row[AdminUsers.totpSecretEnc]?.let { throw AlreadySetUp(it) }
            val secret = Totp.newSecret()
            AdminUsers.update({ AdminUsers.id eq me.adminId }) {
                it[totpSecretEnc] = ctx.totp.encrypt(secret, me.adminId)
                it[totpLastStep] = null
                it[updatedAt] = ctx.db.now()
            }
            secret
        }
    } catch (e: AlreadySetUp) {
        // Another tab won the lock: nothing was written (the throw rolls back the audit row too); show its secret.
        e.stored?.let { ctx.totp.decrypt(it, me.adminId) }
    }

    /** [stored] = the other tab's encrypted secret; null when 2FA got enrolled meanwhile. */
    private class AlreadySetUp(val stored: ByteArray?) : RuntimeException(null, null, false, false)

    /** Checks [code] for [me]; on success marks this session's second step done (and turns 2FA on if new). */
    suspend fun verify(me: AdminPrincipal, code: String, ip: String?): MfaResult =
        ctx.db.adminAction(Actor(me.adminId, ip), "mfa.verified", "admin_user", me.adminId.toString()) { entry ->
            // Row lock: two codes submitted at once are checked one after the other (no double use, exact counts).
            val row = AdminUsers.selectAll().where { AdminUsers.id eq me.adminId }.forUpdate().single()
            val now = ctx.db.now()
            val lockedUntil = row[AdminUsers.mfaLockedUntil]
            val stored = row[AdminUsers.totpSecretEnc]
            fun failed(reason: String) {
                entry.action = "mfa.failed"
                entry.reason = reason
            }
            if (lockedUntil != null && lockedUntil.isAfter(now)) {
                failed("locked")
                return@adminAction MfaResult.Locked(lockedUntil)
            }
            if (stored == null) {
                failed("not_set_up")
                return@adminAction MfaResult.NotSetUp
            }
            val secret = ctx.totp.decrypt(stored, me.adminId)
            val step = Totp.match(secret, code, now.toInstant(), row[AdminUsers.totpLastStep])
            if (step == null) {
                val fails = row[AdminUsers.mfaFailedCount] + 1
                val lockNow = fails >= MAX_FAILS
                val until = now.plusMinutes(LOCK_MINUTES)
                AdminUsers.update({ AdminUsers.id eq me.adminId }) {
                    it[mfaFailedCount] = (if (lockNow) 0 else fails).toShort()
                    if (lockNow) it[mfaLockedUntil] = until
                    it[updatedAt] = now
                }
                failed(if (lockNow) "locked_now" else "wrong_code")
                return@adminAction if (lockNow) MfaResult.Locked(until) else MfaResult.Wrong(MAX_FAILS - fails)
            }
            AdminUsers.update({ AdminUsers.id eq me.adminId }) {
                it[totpLastStep] = step
                it[mfaFailedCount] = 0
                it[mfaLockedUntil] = null
                it[mfaEnrolled] = true
                it[updatedAt] = now
            }
            if (!row[AdminUsers.mfaEnrolled]) entry.action = "mfa.enrolled"
            AdminSessionStore.markMfaVerified(me.sessionHash, now)
            MfaResult.Ok
        }

    companion object {
        const val MAX_FAILS = 5
        const val LOCK_MINUTES = 15L
    }
}

fun Route.mfaRoutes(ctx: AdminContext) {
    val mfa = MfaService(ctx)
    requireSession(ctx) {
        route("/mfa") {
            get {
                val me = call.admin
                if (!me.mfaEnrolled) return@get call.sendTo("/mfa/setup")
                if (me.fullyAuthenticated) return@get call.sendTo(HOME)
                call.respondBare("Two-step verification", principal = me) {
                    div("ht") { +"Enter your 6-digit code" }
                    p {
                        +"Open your authenticator app for "
                        b { +me.email }
                        +"."
                    }
                    codeForm("/mfa", "Verify and continue")
                    p("cap") { +"Lost your device? Ask a super admin to reset your second step." }
                }
            }
            post { call.checkCode(mfa) }

            get("/setup") {
                val me = call.admin
                val secret = mfa.setupSecret(me, call.clientIp) ?: return@get call.sendTo("/mfa")
                val uri = Totp.provisioningUri(secret, me.email, ISSUER)
                call.respondBare("Set up two-step verification", principal = me) {
                    div("ht") { +"Set up two-step verification" }
                    p { +"Scan this code with an authenticator app (Google Authenticator, 1Password, ...)." }
                    div("qr") {
                        attributes["role"] = "img"
                        attributes["aria-label"] = "QR code for your authenticator app"
                        unsafe { +qrSvg(uri) } // our own markup: numbers only, no user input
                    }
                    p("cap") { +"Can't scan? Type this key instead:" }
                    p("secret") {
                        id = "totp-secret"
                        +Base32.grouped(secret)
                    }
                    codeForm("/mfa/setup", "Turn on and continue")
                }
            }
            post("/setup") { call.checkCode(mfa) }
        }
    }
}

private suspend fun io.ktor.server.application.ApplicationCall.checkCode(mfa: MfaService) {
    val code = receiveParameters()["code"].orEmpty()
    when (val result = mfa.verify(admin, code, clientIp)) {
        MfaResult.Ok -> sendTo(HOME)

        MfaResult.NotSetUp -> sendTo("/mfa/setup")

        is MfaResult.Wrong -> respondFragment(HttpStatusCode.UnprocessableEntity) {
            flash("That code didn't work. ${result.attemptsLeft} tries left before a 15-minute lock.", error = true)
        }

        is MfaResult.Locked -> respondFragment(HttpStatusCode.TooManyRequests) {
            flash("Too many wrong codes. Try again after ${result.until.format(TIME)} UTC.", error = true)
        }
    }
}

private fun FlowContent.codeForm(action: String, label: String) {
    form(classes = "g") {
        attributes["hx-post"] = action
        attributes["hx-target"] = "#mfa-result"
        input(InputType.text, name = "code", classes = "in otp-in") {
            attributes["inputmode"] = "numeric"
            attributes["autocomplete"] = "one-time-code"
            attributes["pattern"] = "[0-9]{6}"
            attributes["maxlength"] = "6"
            attributes["aria-label"] = "6-digit code"
            required = true
            autoFocus = true
        }
        div { id = "mfa-result" }
        button(classes = "btn pri") { +label }
    }
}

/** The otpauth:// URI as an SVG QR code: one path of 1x1 squares (ZXing does the encoding). */
private fun qrSvg(content: String): String {
    val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, 0, 0, mapOf(EncodeHintType.MARGIN to 0))
    val path = buildString {
        for (y in 0 until matrix.height) for (x in 0 until matrix.width) if (matrix[x, y]) append("M$x ${y}h1v1h-1z")
    }
    return """<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 ${matrix.width} ${matrix.height}" """ +
        """shape-rendering="crispEdges"><path fill="#0D1726" d="$path"/></svg>"""
}

const val HOME = "/exercises"
private const val ISSUER = "YeahBuddy Admin"
private val TIME = DateTimeFormatter.ofPattern("HH:mm")
