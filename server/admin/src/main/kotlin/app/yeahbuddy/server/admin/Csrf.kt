// CSRF (cross-site request forgery): another site making the admin's browser send a POST to us with the admin's
// cookie. Two independent checks on every request that changes something (anything but GET/HEAD/OPTIONS):
//   1. Origin: browsers always send it on POSTs and a page can't fake it; it must be exactly our own origin.
//   2. Token: the X-CSRF-Token header must equal HMAC(session's csrf secret). Every page puts it in
//      <body hx-headers>, so htmx sends it with every request; another site can't read our pages to learn it.
// (SameSite=Strict on the cookie is a third layer.)
package app.yeahbuddy.server.admin

import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.header
import io.ktor.server.request.httpMethod
import java.security.MessageDigest
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

object Csrf {
    const val HEADER = "X-CSRF-Token"
    private val safeMethods = setOf(HttpMethod.Get, HttpMethod.Head, HttpMethod.Options)

    fun token(sessionSecret: ByteArray): String {
        val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(sessionSecret, "HmacSHA256")) }
        return Base64.getUrlEncoder().withoutPadding().encodeToString(mac.doFinal("yb-admin-csrf".toByteArray()))
    }

    fun needsCheck(call: ApplicationCall): Boolean = call.request.httpMethod !in safeMethods

    /** Origin is exactly ours. Used alone before a session exists (POST /session). */
    fun originOk(call: ApplicationCall, publicOrigin: String): Boolean =
        call.request.header(HttpHeaders.Origin) == publicOrigin

    /** Origin AND the session's token, compared in constant time. */
    fun requestOk(call: ApplicationCall, publicOrigin: String, expectedToken: String): Boolean {
        val sent = call.request.header(HEADER) ?: return false
        return originOk(call, publicOrigin) && MessageDigest.isEqual(sent.toByteArray(), expectedToken.toByteArray())
    }
}
