// Exposed DSL mapping of identity.users (V001__init.sql + V003__identity_accounts.sql).
// Exposed does not create tables here: Flyway owns the schema, this object only describes it for queries.
// Enum-like columns are plain strings (text + CHECK in SQL); the allowed values live in the migration.
package app.yeahbuddy.server.identity

import org.jetbrains.exposed.v1.core.Table
import org.jetbrains.exposed.v1.javatime.timestampWithTimeZone

object Users : Table("identity.users") {
    val id = text("id") // Firebase UID
    val email = text("email").nullable() // citext in Postgres; plain text is fine from Kotlin. Null for guests.
    val authProvider = text("auth_provider") // anonymous | apple | google | password
    val displayName = text("display_name").nullable()
    val country = char("country", COUNTRY_LENGTH).nullable() // ISO 3166-1 alpha-2
    val timezone = text("timezone") // IANA name
    val timezoneChangedAt = timestampWithTimeZone("timezone_changed_at").nullable()
    val units = text("units") // kg | lb
    val status = text("status") // active | blocked | deleting
    val blockedReason = text("blocked_reason").nullable()
    val deletionRequestedAt = timestampWithTimeZone("deletion_requested_at").nullable()
    val lastActiveAt = timestampWithTimeZone("last_active_at").nullable()
    val createdAt = timestampWithTimeZone("created_at")
    val updatedAt = timestampWithTimeZone("updated_at")

    override val primaryKey = PrimaryKey(id)

    private const val COUNTRY_LENGTH = 2
}
