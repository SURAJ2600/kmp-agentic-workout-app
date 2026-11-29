// Server-side sessions. The browser's cookie holds 32 random bytes; the table holds only their SHA-256, so a leaked
// table can't be replayed as cookies. A session ends after 8 h (absolute, never extended), on sign-out, or at once
// when the admin is suspended / their 2FA is reset (rows deleted). Each has its own CSRF secret (Csrf.kt).
// Every function runs inside the caller's transaction (AdminDb.read / adminAction).
package app.yeahbuddy.server.admin

import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.greater
import org.jetbrains.exposed.v1.core.less
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.update
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.OffsetDateTime
import java.util.Base64
import java.util.UUID

/** The signed-in admin behind a request, loaded fresh from the database on every call. */
data class AdminPrincipal(
    val adminId: UUID,
    val email: String,
    val role: AdminRole,
    val mfaEnrolled: Boolean,
    /** Null until the TOTP step passed in THIS session: then only /mfa* is reachable. */
    val mfaVerifiedAt: OffsetDateTime?,
    val sessionHash: ByteArray,
    val csrfToken: String,
) {
    val fullyAuthenticated: Boolean get() = mfaVerifiedAt != null

    override fun equals(other: Any?) = other is AdminPrincipal && other.sessionHash.contentEquals(sessionHash)

    override fun hashCode() = sessionHash.contentHashCode()
}

object AdminSessionStore {
    const val COOKIE = "__Host-yb_admin" // __Host-: Secure, path "/", no Domain, so no subdomain can set or read it
    private const val TOKEN_BYTES = 32
    private val random = SecureRandom()

    /** Starts a session for [adminId]; returns the cookie value (shown to nobody else, stored only as a hash). */
    fun create(adminId: UUID, ip: String?, userAgent: String?, now: OffsetDateTime, ttlHours: Long): String {
        val token = Base64.getUrlEncoder().withoutPadding().encodeToString(randomBytes())
        AdminSessions.insert {
            it[idHash] = hash(token)
            it[AdminSessions.adminId] = adminId
            it[csrfSecret] = randomBytes()
            it[expiresAt] = now.plusHours(ttlHours)
            it[AdminSessions.ip] = ip
            it[AdminSessions.userAgent] = userAgent?.take(MAX_USER_AGENT)
            it[createdAt] = now
            it[updatedAt] = now
        }
        return token
    }

    /** The session's admin, or null when the cookie is unknown, expired, or the admin is no longer active. */
    fun find(token: String, now: OffsetDateTime): AdminPrincipal? {
        val idHash = hash(token)
        return (AdminSessions innerJoin AdminUsers)
            .selectAll()
            .where {
                (AdminSessions.idHash eq idHash) and
                    (AdminSessions.expiresAt greater now) and
                    (AdminUsers.status eq AdminStatus.ACTIVE)
            }
            .firstOrNull()
            ?.let { row ->
                AdminPrincipal(
                    adminId = row[AdminUsers.id],
                    email = row[AdminUsers.email],
                    role = AdminRole.of(row[AdminUsers.role]),
                    mfaEnrolled = row[AdminUsers.mfaEnrolled],
                    mfaVerifiedAt = row[AdminSessions.mfaVerifiedAt],
                    sessionHash = idHash,
                    csrfToken = Csrf.token(row[AdminSessions.csrfSecret]),
                )
            }
    }

    fun markMfaVerified(sessionHash: ByteArray, now: OffsetDateTime) {
        AdminSessions.update({ AdminSessions.idHash eq sessionHash }) {
            it[mfaVerifiedAt] = now
            it[updatedAt] = now
        }
    }

    fun delete(sessionHash: ByteArray) {
        AdminSessions.deleteWhere { idHash eq sessionHash }
    }

    /** Ends every session of [adminId] (suspend, 2FA reset). */
    fun deleteAllFor(adminId: UUID) {
        AdminSessions.deleteWhere { AdminSessions.adminId eq adminId }
    }

    fun deleteExpired(now: OffsetDateTime) {
        AdminSessions.deleteWhere { expiresAt less now }
    }

    private fun randomBytes() = ByteArray(TOKEN_BYTES).also(random::nextBytes)

    private fun hash(token: String): ByteArray = MessageDigest.getInstance("SHA-256").digest(token.toByteArray())

    private const val MAX_USER_AGENT = 512
}
