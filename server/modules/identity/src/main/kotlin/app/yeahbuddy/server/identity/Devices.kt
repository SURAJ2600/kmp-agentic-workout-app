// Exposed DSL mapping of identity.devices (V003): one row per (user, app install). The install ID itself never
// reaches the database, only its SHA-256 hash.
package app.yeahbuddy.server.identity

import org.jetbrains.exposed.v1.core.Table
import org.jetbrains.exposed.v1.core.java.javaUUID
import org.jetbrains.exposed.v1.javatime.timestampWithTimeZone

object Devices : Table("identity.devices") {
    val id = javaUUID("id") // UUIDv7, generated in Kotlin
    val userId = text("user_id").references(Users.id)
    val installIdHash = text("install_id_hash")
    val platform = text("platform") // ios | android
    val model = text("model").nullable()
    val osVersion = text("os_version").nullable()
    val appVersion = text("app_version").nullable()
    val pushToken = text("push_token").nullable()
    val pushEnabled = bool("push_enabled")
    val lastSeenAt = timestampWithTimeZone("last_seen_at")
    val createdAt = timestampWithTimeZone("created_at")

    override val primaryKey = PrimaryKey(id)
}
