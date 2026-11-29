// Exposed mapping of the admin schema (V007__admin.sql): admin accounts, server-side sessions and the append-only
// audit log. Flyway owns the schema; these objects only describe it for queries (run as app_admin).
package app.yeahbuddy.server.admin

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.jetbrains.exposed.v1.core.ColumnType
import org.jetbrains.exposed.v1.core.Table
import org.jetbrains.exposed.v1.core.java.javaUUID
import org.jetbrains.exposed.v1.javatime.timestampWithTimeZone
import org.jetbrains.exposed.v1.json.jsonb

/** A LIKE pattern matching [text] anywhere: `%`, `_` and `\` in it are escaped, so they match themselves. */
internal fun containsPattern(text: String): String =
    "%" + text.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"

object AdminUsers : Table("admin.admin_users") {
    val id = javaUUID("id")
    val firebaseUid = text("firebase_uid").nullable() // bound on first sign-in
    val email = text("email") // citext; we also store and compare it lower-cased
    val role = text("role") // super_admin | admin
    val status = text("status") // active | suspended
    val mfaEnrolled = bool("mfa_enrolled")
    val totpSecretEnc = binary("totp_secret_enc").nullable() // AES-GCM(ADMIN_TOTP_KEY), see TotpCipher
    val totpLastStep = long("totp_last_step").nullable() // last accepted 30 s step: a code works once
    val mfaFailedCount = short("mfa_failed_count")
    val mfaLockedUntil = timestampWithTimeZone("mfa_locked_until").nullable()
    val invitedBy = javaUUID("invited_by").nullable()
    val lastSignInAt = timestampWithTimeZone("last_sign_in_at").nullable()
    val createdAt = timestampWithTimeZone("created_at")
    val updatedAt = timestampWithTimeZone("updated_at")

    override val primaryKey = PrimaryKey(id)
}

object AdminSessions : Table("admin.admin_sessions") {
    val idHash = binary("id_hash") // SHA-256 of the cookie value; the cookie itself is never stored
    val adminId = javaUUID("admin_id").references(AdminUsers.id)
    val csrfSecret = binary("csrf_secret")
    val mfaVerifiedAt = timestampWithTimeZone("mfa_verified_at").nullable()
    val expiresAt = timestampWithTimeZone("expires_at")
    val ip = registerColumn("ip", InetColumnType()).nullable()
    val userAgent = text("user_agent").nullable()
    val createdAt = timestampWithTimeZone("created_at")
    val updatedAt = timestampWithTimeZone("updated_at")

    override val primaryKey = PrimaryKey(idHash)
}

object AuditLog : Table("admin.audit_log") {
    val id = long("id") // GENERATED ALWAYS AS IDENTITY: never set by us
    val adminId = javaUUID("admin_id").nullable() // null = no known admin (failed sign-in, bootstrap)
    val action = text("action") // 'exercise.update', 'catalog.publish', 'sign_in.failed', ...
    val entityType = text("entity_type")
    val entityId = text("entity_id").nullable()
    val before = jsonb<JsonObject>("before", Json).nullable()
    val after = jsonb<JsonObject>("after", Json).nullable()
    val reason = text("reason").nullable()
    val ip = registerColumn("ip", InetColumnType()).nullable()
    val createdAt = timestampWithTimeZone("created_at")

    override val primaryKey = PrimaryKey(id)
}

/** Postgres `inet` as a string. The value is cast in SQL, so a malformed address fails the statement. */
class InetColumnType : ColumnType<String>() {
    override fun sqlType(): String = "inet"

    override fun valueFromDB(value: Any): String = value.toString()

    override fun parameterMarker(value: String?): String = if (value == null) "?" else "CAST(? AS inet)"
}

/** The rail's areas (only the ones that exist so far), in rail order. */
enum class Area(val label: String, val path: String, val icon: String, val group: String) {
    EXERCISES("Exercises", "/exercises", "E", "Content"),
    PROGRAMS("Programs", "/programs", "P", "Content"),
    AI_MODELS("Models & switches", "/ai/models", "M", "AI"),
    AI_USAGE("AI usage", "/ai/usage", "U", "AI"),
    COMPANION("Coach personas", "/companion", "C", "AI"),
    REPORTS("Reported replies", "/companion/reports", "R", "AI"),
    ADMINS("Admins & roles", "/admins", "A", "Team"),
    AUDIT("Audit log", "/audit", "L", "Team"),
}

/** `admin_users.role` values. A super admin can do everything an admin can, plus manage admins. */
enum class AdminRole(val db: String, val label: String) {
    ADMIN("admin", "Admin"),
    SUPER_ADMIN("super_admin", "Super admin"),
    ;

    fun canAct(required: AdminRole): Boolean = this == SUPER_ADMIN || required == ADMIN

    companion object {
        fun of(db: String): AdminRole = entries.first { it.db == db }
    }
}

object AdminStatus {
    const val ACTIVE = "active"
    const val SUSPENDED = "suspended"
}
